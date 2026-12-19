package dev.onyxium.proxy.backend;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoop;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.socket.ChannelInputShutdownEvent;
import io.netty.channel.socket.ChannelOutputShutdownEvent;
import io.netty.handler.codec.quic.QuicChannel;
import io.netty.handler.codec.quic.QuicClientCodecBuilder;
import io.netty.handler.codec.quic.QuicSslContext;
import io.netty.handler.codec.quic.QuicSslContextBuilder;
import io.netty.handler.codec.quic.QuicStreamChannel;
import io.netty.handler.codec.quic.QuicStreamType;
import io.netty.handler.flow.FlowControlHandler;
import io.netty.handler.ssl.util.InsecureTrustManagerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.onyxium.forwarding.ForwardedIdentity;
import dev.onyxium.forwarding.ForwardingToken;
import dev.onyxium.proxy.api.ProxyServer;
import dev.onyxium.proxy.api.backend.BackendServer;
import dev.onyxium.proxy.api.backend.BackendSwitchResult;
import dev.onyxium.proxy.api.event.BackendDisconnectEvent;
import dev.onyxium.proxy.api.event.BackendDisconnectEvent.Cause;
import dev.onyxium.proxy.api.event.BackendKickEvent;
import dev.onyxium.proxy.api.event.BackendPreConnectEvent;
import dev.onyxium.proxy.api.message.FormattedMessage;
import dev.onyxium.proxy.api.network.NetworkMetrics;
import dev.onyxium.proxy.api.ui.CustomHud;
import dev.onyxium.proxy.io.QuicTransportParameters;
import dev.onyxium.proxy.io.UdpTransport;
import dev.onyxium.proxy.io.connection.DisconnectErrorCode;
import dev.onyxium.proxy.io.connection.HytaleProtocolConnection;
import dev.onyxium.proxy.io.packet.ClientType;
import dev.onyxium.proxy.io.packet.Packet;
import dev.onyxium.proxy.io.packet.PacketDecoder;
import dev.onyxium.proxy.io.packet.PacketEncoder;
import dev.onyxium.proxy.io.packet.PacketFrame;
import dev.onyxium.proxy.io.packet.UnknownPacket;
import dev.onyxium.proxy.io.packet.auth.AuthGrant;
import dev.onyxium.proxy.io.packet.auth.Connect;
import dev.onyxium.proxy.io.packet.connection.Ping;
import dev.onyxium.proxy.io.packet.connection.Pong;
import dev.onyxium.proxy.io.packet.connection.ServerDisconnect;
import dev.onyxium.proxy.io.packet.handler.AuthenticatedPacketHandler;
import dev.onyxium.proxy.io.packet.handler.ForwardingPacketHandler;
import dev.onyxium.proxy.io.packet.handler.GenericPacketHandler;
import dev.onyxium.proxy.io.packet.player.ClientReady;
import dev.onyxium.proxy.io.packet.player.CustomHudPacket;
import dev.onyxium.proxy.player.ProxyPlayer;
import dev.onyxium.proxy.player.ProxyPlayer.SwitchRequest;
import dev.onyxium.proxy.util.SelfSignedCertificate;

/// The client, its active backend and any replacement share one event loop.
/// Only the active backend can forward traffic to the client.
public final class BackendConnector implements AutoCloseable {

	private static final Logger LOGGER = LoggerFactory.getLogger(BackendConnector.class);

	private static final String TRANSITION_HUD = "Onyxium.Transition";

	private static final int VISIBLE_HUD_COMPONENTS = 230;

	// UpdateVisibleHudComponents with a present, empty array.
	private static final Packet HIDE_HUD = SwitchSetup.frame(VISIBLE_HUD_COMPONENTS, (byte) 1, (byte) 0);

	private final UdpTransport transport;

	private final List<String> initialServers;

	private final PluginAssets pluginAssets;

	private final AssetWorkers workers = new AssetWorkers();

	private record Manifest(UnknownPacket backend, CompletableFuture<UnknownPacket> login) {
	}

	// Removed backends can release their manifest once the last session leaves.
	private final Map<BackendServer, Manifest> manifests = Collections.synchronizedMap(new WeakHashMap<>());

	private final Map<InetSocketAddress, CompletableFuture<Boolean>> probes = new ConcurrentHashMap<>();

	private final ForwardingToken tokens;

	private final QuicSslContext ssl;

	private final String clientFingerprint;

	public BackendConnector(List<String> servers, ForwardingToken tokens, List<Path> pluginJars, UdpTransport transport)
			throws GeneralSecurityException {
		this.transport = Objects.requireNonNull(transport);
		this.pluginAssets = new PluginAssets(pluginJars);
		this.tokens = Objects.requireNonNull(tokens);
		if (servers.isEmpty())
			throw new IllegalArgumentException("At least one initial backend is required");
		this.initialServers = List.copyOf(servers);
		var certificate = SelfSignedCertificate.generate("Onyxium Forwarding");
		clientFingerprint = ForwardingToken.fingerprint(certificate.certificate());
		ssl = QuicSslContextBuilder.forClient()
			.keyManager(certificate.privateKey(), null, certificate.certificate())
			.trustManager(InsecureTrustManagerFactory.INSTANCE)
			.applicationProtocols("hytale/3")
			.earlyData(false)
			.build();
	}

	public NetworkMetrics.AssetQueue assetQueue() {
		return workers.metrics();
	}

	@Override
	public void close() {
		workers.close();
	}

	private ChannelFuture bindTransport(EventLoop loop) {
		var codec = new QuicClientCodecBuilder().sslContext(ssl)
			// Leave time to recover a silent upstream before the client times out.
			.maxIdleTimeout(10, TimeUnit.SECONDS)
			.initialMaxData(QuicTransportParameters.CONNECTION_BUFFER_SIZE)
			.initialMaxStreamDataBidirectionalLocal(QuicTransportParameters.STREAM_BUFFER_SIZE)
			.initialMaxStreamDataBidirectionalRemote(QuicTransportParameters.STREAM_BUFFER_SIZE)
			.initialMaxStreamDataUnidirectional(QuicTransportParameters.STREAM_BUFFER_SIZE)
			.initialMaxStreamsBidirectional(8)
			.initialMaxStreamsUnidirectional(8)
			.build();
		return transport.bootstrap().group(loop).handler(codec).bind(0);
	}

	/// Concurrent queries for one address share a short-lived transport. Closing
	/// the UDP channel also stops a handshake still pending at the deadline.
	public CompletionStage<Boolean> checkAvailability(BackendServer server, EventLoop loop) {
		var address = server.address();
		var probe = probes.computeIfAbsent(address,
				target -> CompletableFuture.supplyAsync(() -> probe(target, loop), Thread::startVirtualThread));
		probe.whenComplete((_, _) -> probes.remove(address, probe));
		return probe.minimalCompletionStage();
	}

	private boolean probe(InetSocketAddress address, EventLoop loop) {
		Channel socket = null;
		try {
			var bound = bindTransport(loop);
			socket = bound.channel();
			if (!bound.awaitUninterruptibly().isSuccess())
				return false;
			var handshake = QuicChannel.newBootstrap(socket)
				.handler(new ChannelInboundHandlerAdapter())
				.streamHandler(new ChannelInboundHandlerAdapter())
				.remoteAddress(address)
				.connect();
			if (!handshake.awaitUninterruptibly(3, TimeUnit.SECONDS) || !handshake.isSuccess())
				return false;
			handshake.getNow().close().awaitUninterruptibly();
			return true;
		}
		catch (RuntimeException failure) {
			LOGGER.debug("Backend probe failed for {}", address, failure);
			return false;
		}
		finally {
			if (socket != null)
				socket.close();
		}
	}

	public void connect(ProxyPlayer player, ProxyServer proxy) {
		if (!(player.connection() instanceof HytaleProtocolConnection connection)) {
			throw new IllegalArgumentException("Backend forwarding requires a QUIC connection");
		}
		if (!connection.eventLoop().inEventLoop())
			throw new IllegalStateException("Not on connection event loop");
		new Route(player, connection, proxy).start();
	}

	private final class Route {

		final ProxyPlayer player;

		final HytaleProtocolConnection client;

		final ProxyServer proxy;

		final ArrayDeque<String> candidates = new ArrayDeque<>();

		final Set<InetSocketAddress> attempted = new HashSet<>();

		ServerDisconnect loss;

		Future<?> recoveryTimeout;

		Session current;

		Session pending;

		WorldStreams worlds;

		UnknownPacket viewRadius;

		// Even a switch with no asset changes has to wait for the chunk acknowledgement.
		List<UnknownPacket> pendingUpdates;

		Route(ProxyPlayer player, HytaleProtocolConnection client, ProxyServer proxy) {
			this.player = player;
			this.client = client;
			this.proxy = proxy;
		}

		/// Resolve names on each attempt so recovery skips removed servers.
		Session nextCandidate() {
			while (!candidates.isEmpty()) {
				var server = proxy.backends().get(candidates.removeFirst());
				if (server != null && (loss == null || attempted.add(server.address())))
					return new Session(this, server);
			}
			return null;
		}

		void start() {
			if (player.clientType() == ClientType.EDITOR) {
				current = new Session(this, player.currentBackend().orElseThrow());
			}
			else {
				candidates.addAll(initialServers);
				var preferred = player.initialBackend();
				if (preferred != null) {
					candidates.remove(preferred);
					candidates.addFirst(preferred);
				}
				current = nextCandidate();
				if (current == null) {
					client.disconnect(FormattedMessage.text("No login backend is available."),
							DisconnectErrorCode.NO_ERROR);
					return;
				}
				player.onSwitchRequest(this::switchTo);
				player.onCommandRefresh(() -> current.syncCommands());
			}
			client.onClose(() -> {
				stopRecovery();
				player.onSwitchRequest(null);
				player.onCommandRefresh(null);
				current.close();
				if (pending != null)
					pending.close();
			});
			client.auxiliaryStreams(stream -> current.clientStream(stream));
			current.connect();
		}

		/// Keep the failed session's asset snapshot until handoff. An already approved
		/// switch can finish normally, otherwise use each fallback address at most once.
		void recover(FormattedMessage reason, boolean crash) {
			loss = new ServerDisconnect(reason, crash);
			attempted.add(current.server.address());
			candidates.addAll(initialServers);
			client.readEnabled(true);
			recoveryTimeout = client.eventLoop().schedule(this::recoveryFailed, 15, TimeUnit.SECONDS);
			if (pending != null) {
				attempted.add(pending.server.address());
				pending.scheduleTimeout();
			}
			else
				tryFallback();
		}

		void tryFallback() {
			pending = nextCandidate();
			if (pending == null) {
				recoveryFailed();
				return;
			}
			pending.recoveredFrom = current.server;
			LOGGER.info("Recovering {} from {} to {}", player, current.server.name(), pending.server.name());
			pending.connect();
		}

		void recoveryFailed() {
			var failure = loss;
			stopRecovery();
			client.disconnect(failure.reason(),
					failure.crash() ? DisconnectErrorCode.CRASH : DisconnectErrorCode.NO_ERROR);
		}

		void stopRecovery() {
			if (recoveryTimeout != null)
				recoveryTimeout.cancel(false);
			recoveryTimeout = null;
			loss = null;
			attempted.clear();
			candidates.clear();
		}

		void switchTo(BackendServer target, SwitchRequest request) {
			if (pending != null || current.switchRequest != null || current.recoveredFrom != null) {
				request.complete(BackendSwitchResult.IN_PROGRESS);
				return;
			}
			if (!current.playing) {
				request.complete(BackendSwitchResult.NOT_READY);
				return;
			}
			if (target.address().equals(current.server.address())) {
				request.complete(BackendSwitchResult.ALREADY_CONNECTED);
				return;
			}
			pending = new Session(this, target);
			pending.switchRequest = request;
			pending.connect();
		}

		void forward(Packet packet) {
			// Discard input from the old world while finding a replacement.
			if (current.closed)
				return;
			if (packet instanceof PacketFrame frame) {
				if (frame.id() == CommandTreeCodec.REQUEST && current.commands != null) {
					var request = current.commands.request(frame.payload());
					if (request != null) {
						current.suggest(request);
						return;
					}
				}
				if (current.awaitingAssetRequest && frame.id() == CommonAssets.REQUEST) {
					current.awaitingAssetRequest = false;
					current.prepareRequest(frame.snapshot());
					return;
				}
				if (frame.id() == SwitchSetup.VIEW_RADIUS && frame.payloadSize() == Integer.BYTES)
					viewRadius = frame.snapshot();
			}
			// Wait for the client to acknowledge JoinWorld. Both ClearChunks
			// and live block updates can discard the terrain, so defer them together.
			if (pendingUpdates != null) {
				if (!(packet instanceof ClientReady ready) || !ready.chunks())
					return;
				// Include time spent draining asset updates to a slow client.
				current.scheduleTimeout(120, "Timed out waiting for gameplay to resume.");
				if (worlds != null)
					worlds.reset();
				var updates = pendingUpdates;
				current.writeAssets(updates, () -> {
					// Keep chunks gated until the definitions have been sent.
					pendingUpdates = null;
					if (updates.stream().anyMatch(BackendAssets::affectsTerrain))
						current.awaitTerrainTick();
					else
						current.releaseServerStreams();
					forwardGameplay(ready);
				});
				return;
			}
			forwardGameplay(packet);
		}

		void forwardGameplay(Packet packet) {
			if (packet instanceof Pong pong && pong.type() == Pong.TICK && current.terrainPing != null
					&& pong.pingId() == current.terrainPing.pingId())
				current.releaseServerStreams();
			if (!current.playing && packet instanceof ClientReady ready && ready.gameplay()) {
				current.timeout.cancel(false);
				current.playing = true;
				current.clearTransitionHud();
				player.backendReady(current.server);
				if (current.recoveredFrom != null) {
					player.sendMessage("Lost connection to " + current.recoveredFrom.name() + ". Moved to "
							+ current.server.name() + ".");
					current.recoveredFrom = null;
				}
				current.completeSwitch(BackendSwitchResult.CONNECTED);
				LOGGER.info("{} ready on {}", player, current.server.name());
			}
			current.send(packet);
		}

		void bindWorldStream(QuicStreamChannel stream) {
			if (worlds == null)
				worlds = new WorldStreams(client.channel(), message -> current.fail(message));
			worlds.bind(stream);
		}

		/// No client state is changed until the destination sends JoinWorld.
		void handoff(Packet join, List<UnknownPacket> updates) {
			stopRecovery();
			var previous = current;
			pendingUpdates = updates;
			current = pending;
			pending = null;
			previous.close(Cause.SWITCHED, null);
			current.showTransitionHud(previous.hudVisibility);
			client.write(join);
			current.activate();
		}

	}

	private final class Session {

		private final Route route;

		private final ProxyPlayer player;

		private final HytaleProtocolConnection client;

		private SwitchSetup setup;

		private UnknownPacket backendCommands;

		private CommandTreeCodec commands;

		private final ArrayDeque<Supplier<UnknownPacket>> suggestions = new ArrayDeque<>();

		private boolean mergingCommands;

		private boolean refreshRequested;

		private boolean awaitingAssetRequest;

		private boolean preparingAssets;

		private record AssetBatch(Iterator<UnknownPacket> packets, Runnable complete) {
		}

		private AssetBatch batch;

		private boolean drainScheduled;

		private CustomHud transitionHud;

		private UnknownPacket hudVisibility;

		private final BackendAssets assets = new BackendAssets();

		private boolean playing;

		// Follows the destination from pending through handoff until gameplay or close.
		private SwitchRequest switchRequest;

		private BackendServer recoveredFrom;

		private final BackendServer server;

		private Future<?> timeout;

		private Future<?> terrainTimeout;

		private Ping terrainPing;

		private Thread listener;

		private final List<QuicStreamChannel> pendingServerStreams = new ArrayList<>();

		private final List<QuicStreamChannel> pendingClientStreams = new ArrayList<>();

		private Channel datagram;

		private QuicChannel backend;

		private QuicStreamChannel game;

		private String token;

		private boolean ready;

		private boolean closed;

		Session(Route route, BackendServer server) {
			this.route = route;
			this.player = route.player;
			this.client = route.client;
			this.server = server;
		}

		/// During recovery leave time for another candidate if this one stalls.
		/// The route's deadline still covers all attempts, including asset setup.
		void scheduleTimeout() {
			var connecting = setup == null;
			var seconds = connecting ? 15 : 30;
			if (route.loss != null && !route.candidates.isEmpty())
				seconds = connecting ? 4 : 8;
			scheduleTimeout(seconds, connecting ? "Backend connection timed out." : "Backend setup timed out.");
		}

		void scheduleTimeout(int seconds, String message) {
			if (timeout != null)
				timeout.cancel(false);
			timeout = client.eventLoop().schedule(() -> fail(message), seconds, TimeUnit.SECONDS);
		}

		void connect() {
			scheduleTimeout();
			// Editors follow an already approved game session on the same backend.
			if (player.clientType() == ClientType.EDITOR) {
				openTransport();
				return;
			}
			// A command can be awaiting this switch on the client's plugin thread.
			var previous = route.pending == this ? route.current.server : null;
			CompletableFuture
				.supplyAsync(() -> player.checkBackend(server, previous, recoveredFrom != null),
						task -> listener = Thread.startVirtualThread(task))
				.whenCompleteAsync(this::checked, client.eventLoop());
		}

		void checked(BackendPreConnectEvent event, Throwable failure) {
			listener = null;
			if (closed || !client.active())
				return;
			if (failure != null) {
				LOGGER.warn("Backend pre-connect listener failed for {} on {}", player, server.name(), failure);
				fail("Could not check backend access.");
				return;
			}
			if (event.isCancelled()) {
				reject(event.getCancelledMessage(), BackendSwitchResult.CANCELLED);
				return;
			}
			if (!server.equals(route.proxy.backends().get(server.name()))) {
				reject(FormattedMessage.text("Backend was removed."), BackendSwitchResult.UNKNOWN_BACKEND);
				return;
			}
			if (route.pending == this)
				transitionHud = event.transitionHud();
			if (switchRequest != null)
				switchRequest.connecting();
			openTransport();
		}

		/// Cover the world before JoinWorld. Keep the previous visibility settings
		/// as a fallback if the destination sends none of its own.
		void showTransitionHud(UnknownPacket previousVisibility) {
			if (transitionHud == null)
				return;
			if (hudVisibility == null)
				hudVisibility = previousVisibility;
			client.write(HIDE_HUD);
			client.write(CustomHudPacket.show(TRANSITION_HUD, transitionHud));
		}

		void clearTransitionHud() {
			if (transitionHud == null)
				return;
			client.write(CustomHudPacket.remove(TRANSITION_HUD));
			if (hudVisibility != null)
				client.write(hudVisibility);
			transitionHud = null;
		}

		/// Keep plugin resources out of backend comparisons. Concurrent logins share
		/// the same computation until the server sends a different manifest.
		boolean advertiseAssets(UnknownPacket frame) {
			var login = setup == null && player.clientType() == ClientType.GAME && !pluginAssets.isEmpty();
			var manifest = manifests.compute(server, (_, cached) -> {
				if (cached == null || !frame.sameContent(cached.backend()))
					cached = new Manifest(frame, null);
				if (login && (cached.login() == null || cached.login().isCompletedExceptionally()))
					return new Manifest(cached.backend(), workers.submit(() -> pluginAssets.advertise(frame)));
				return cached;
			});
			assets.common.settings(manifest.backend());
			if (login) {
				awaitingAssetRequest = true;
				prepareAssets(manifest.login(), client::write);
			}
			return login;
		}

		void prepareRequest(UnknownPacket request) {
			prepareAssets(workers.submit(() -> pluginAssets.prepare(request)),
					response -> writeAssets(response.local(), () -> send(response.upstream())));
		}

		/// Hold both game streams until the replacement packet is queued. A late
		/// result belongs only to this session, even if the player has moved on.
		<T> void prepareAssets(CompletableFuture<T> work, Consumer<T> deliver) {
			preparingAssets = true;
			updateReads();
			work.whenCompleteAsync((value, failure) -> {
				if (closed || !client.active() || route.current != this)
					return;
				if (failure == null) {
					try {
						deliver.accept(value);
						preparingAssets = false;
						updateReads();
						return;
					}
					catch (RuntimeException exception) {
						failure = exception;
					}
				}
				LOGGER.debug("Could not prepare login assets for {}", server.name(), failure);
				fail("Could not prepare login assets.");
			}, client.eventLoop());
		}

		/// Only one transfer can be active. Pause decoded input on both sides so
		/// later frames cannot overtake a partially written batch.
		void writeAssets(List<UnknownPacket> packets, Runnable complete) {
			if (packets.isEmpty()) {
				complete.run();
				return;
			}
			batch = new AssetBatch(packets.iterator(), complete);
			updateReads();
			drainAssets();
		}

		void drainAssets() {
			// Yield between bursts of small frames, even on a fast connection.
			for (var sent = 0; batch != null && client.gameStreamWritable(); sent++) {
				if (!batch.packets().hasNext()) {
					var complete = batch.complete();
					batch = null;
					complete.run();
					updateReads();
					return;
				}
				if (sent == 64) {
					scheduleDrain();
					return;
				}
				client.write(batch.packets().next());
			}
		}

		/// Netty can signal writability from inside a write. Resume after it returns.
		void scheduleDrain() {
			if (drainScheduled)
				return;
			drainScheduled = true;
			client.eventLoop().execute(() -> {
				drainScheduled = false;
				drainAssets();
			});
		}

		void clientWritabilityChanged() {
			if (batch != null && client.gameStreamWritable())
				scheduleDrain();
			else
				updateReads();
		}

		void updateReads() {
			if (closed || !ready)
				return;
			game.config().setAutoRead(!preparingAssets && batch == null && client.gameStreamWritable());
			// Restoring reads can deliver buffered packets immediately.
			if (!closed)
				client.readEnabled(!preparingAssets && batch == null && game.isWritable());
		}

		void openTransport() {
			bindTransport(client.channel().eventLoop()).addListener(bound -> {
				if (!bound.isSuccess()) {
					fail("Could not open backend transport.");
					return;
				}
				datagram = ((ChannelFuture) bound).channel();
				if (closed || !client.active()) {
					close();
					return;
				}
				QuicChannel.newBootstrap(datagram).handler(new ChannelInboundHandlerAdapter() {
					@Override
					public void channelInactive(ChannelHandlerContext context) {
						fail("Backend disconnected.");
						context.fireChannelInactive();
					}

					@Override
					public void exceptionCaught(ChannelHandlerContext context, Throwable cause) {
						fail("Backend transport failed.");
					}
				}).streamHandler(new ChannelInitializer<QuicStreamChannel>() {
					@Override
					protected void initChannel(QuicStreamChannel stream) {
						serverStream(stream);
					}
				}).remoteAddress(server.address()).connect().addListener(connected -> {
					if (!connected.isSuccess()) {
						fail("Could not connect to backend.");
						return;
					}
					backend = (QuicChannel) connected.getNow();
					if (closed || !client.active()) {
						close();
						return;
					}
					backend.createStream(QuicStreamType.BIDIRECTIONAL, new ChannelInitializer<QuicStreamChannel>() {
						@Override
						protected void initChannel(QuicStreamChannel stream) {
							var decoder = new PacketDecoder();
							stream.pipeline()
								.addLast(decoder, new FlowControlHandler(), new PacketEncoder(), new BackendPackets());
						}
					}).addListener(created -> {
						if (!created.isSuccess()) {
							fail("Could not open backend game stream.");
							return;
						}
						game = (QuicStreamChannel) created.getNow();
						if (closed || !client.active()) {
							close();
							return;
						}
						try {
							sendConnect();
						}
						catch (Exception exception) {
							fail("Could not forward player identity.");
						}
					});
				});
			});
		}

		void sendConnect() throws Exception {
			var unsigned = new Connect(player.protocolVersion().crc(), player.protocolVersion().buildNumber(),
					player.clientVersion(), player.clientType(), player.language(), null,
					route.pending == this ? null : player.referralData(),
					route.pending == this ? null : player.referralSource());
			var payload = Unpooled.buffer();
			try {
				unsigned.serialize(payload);
				var bytes = new byte[payload.readableBytes()];
				payload.readBytes(bytes);
				var serverCertificate = (X509Certificate) backend.sslEngine().getSession().getPeerCertificates()[0];
				token = tokens.sign(
						new ForwardedIdentity(player.uuid(), player.username(), player.profile().skin(),
								(InetSocketAddress) player.remoteAddress()),
						clientFingerprint, ForwardingToken.fingerprint(serverCertificate), bytes, Instant.now());
			}
			finally {
				payload.release();
			}
			game.writeAndFlush(new Connect(unsigned.protocolCrc(), unsigned.protocolBuildNumber(),
					unsigned.clientVersion(), unsigned.clientType(), unsigned.language(), token,
					unsigned.referralData(), unsigned.referralSource()))
				.addListener(result -> {
					if (!result.isSuccess())
						fail("Failed to send backend handshake.");
				});
		}

		void send(Packet packet) {
			PacketEncoder.writeAndFlush(game, packet).addListener(result -> {
				if (!result.isSuccess())
					fail("Backend write failed.");
			});
		}

		void setupReply(Packet packet, Throwable failure) {
			if (closed || !client.active())
				return;
			if (failure != null) {
				LOGGER.debug("Could not prepare assets for {}", server.name(), failure);
				fail("Could not prepare the destination's assets.");
				return;
			}
			send(packet);
		}

		// Serialize requests so a slow provider cannot overwrite a newer prefix.
		private void suggest(Supplier<UnknownPacket> request) {
			if (suggestions.size() >= 32) {
				return;
			}
			suggestions.add(request);
			if (suggestions.size() == 1) {
				suggestNext();
			}
		}

		private void suggestNext() {
			var tree = commands;
			CompletableFuture.supplyAsync(suggestions.element(), Thread::startVirtualThread)
				.whenCompleteAsync((response, failure) -> suggested(tree, response, failure), client.eventLoop());
		}

		private void suggested(CommandTreeCodec tree, UnknownPacket response, Throwable failure) {
			if (closed || route.current != this || !client.active()) {
				return;
			}
			suggestions.remove();
			if (failure != null) {
				LOGGER.warn("Could not suggest command arguments for {}", player, failure);
			}
			else if (tree == commands && !mergingCommands) {
				client.write(response);
			}
			if (!suggestions.isEmpty()) {
				suggestNext();
			}
		}

		private void syncCommands() {
			if (!ready || backendCommands == null || closed) {
				return;
			}
			if (mergingCommands) {
				refreshRequested = true;
				return;
			}
			var packet = backendCommands;
			mergingCommands = true;
			CompletableFuture
				.supplyAsync(() -> CommandTreeCodec.merge(packet, route.proxy, player), Thread::startVirtualThread)
				.whenCompleteAsync(this::commandsMerged, client.eventLoop());
		}

		private void commandsMerged(CommandTreeCodec merged, Throwable failure) {
			mergingCommands = false;
			if (closed || route.current != this || !client.active()) {
				return;
			}
			if (refreshRequested) {
				refreshRequested = false;
				syncCommands();
				return;
			}
			if (failure != null) {
				LOGGER.warn("Could not merge commands from {}", server.name(), failure);
			}
			while (suggestions.size() > 1) {
				suggestions.removeLast();
			}
			commands = merged;
			client.write(failure == null ? merged.packet() : backendCommands);
		}

		void activate() {
			if (route.pendingUpdates == null)
				timeout.cancel(false);
			else
				scheduleTimeout(30, "Timed out waiting for the world transition.");
			ready = true;
			route.candidates.clear();
			player.currentBackend(server);
			syncCommands();
			client.onWritabilityChanged(this::clientWritabilityChanged);
			updateReads();
			if (route.pendingUpdates == null)
				releaseServerStreams();
			pendingClientStreams.forEach(stream -> bridge(stream, backend));
			pendingClientStreams.clear();
			LOGGER.info("Connected {} to backend {}", player, server);
		}

		void clientStream(QuicStreamChannel stream) {
			stream.config().setAutoRead(false);
			if (closed || stream.type() != QuicStreamType.BIDIRECTIONAL || pendingClientStreams.size() >= 4) {
				stream.close();
			}
			else if (ready) {
				bridge(stream, backend);
			}
			else {
				pendingClientStreams.add(stream);
			}
		}

		void serverStream(QuicStreamChannel stream) {
			stream.config().setAutoRead(false);
			if (closed || pendingServerStreams.size() >= 8) {
				stream.close();
			}
			else if (ready && route.pendingUpdates == null && terrainTimeout == null) {
				forwardStream(stream);
			}
			else {
				pendingServerStreams.add(stream);
			}
		}

		/// Chunk packets can overtake block definitions on the independent game stream.
		/// Let the backend join the player and send its regular pings. The first tick
		/// reply after the updates puts a client game tick between them and terrain.
		void awaitTerrainTick() {
			// A backend without normal ping traffic must not leave the client faded out.
			terrainTimeout = client.eventLoop().schedule(() -> {
				LOGGER.warn("No client tick after terrain updates for {} on {}", player, server.name());
				releaseServerStreams();
			}, 10, TimeUnit.SECONDS);
		}

		void releaseServerStreams() {
			if (terrainTimeout != null) {
				terrainTimeout.cancel(false);
				terrainTimeout = null;
				terrainPing = null;
			}
			pendingServerStreams.forEach(this::forwardStream);
			pendingServerStreams.clear();
		}

		void forwardStream(QuicStreamChannel stream) {
			if (stream.type() == QuicStreamType.UNIDIRECTIONAL)
				route.bindWorldStream(stream);
			else
				bridge(stream, client.channel());
		}

		void bridge(QuicStreamChannel source, QuicChannel destination) {
			destination.createStream(source.type(), new ChannelInitializer<QuicStreamChannel>() {
				@Override
				protected void initChannel(QuicStreamChannel target) {
					target.config().setAutoRead(false);
				}
			}).addListener(result -> {
				if (!result.isSuccess()) {
					fail("Could not forward backend stream.");
					return;
				}
				var target = (QuicStreamChannel) result.getNow();
				if (closed || !source.isActive()) {
					target.close();
					return;
				}
				source.pipeline().addLast(new StreamRelay(target, () -> fail("Forwarded stream failed.")));
				target.pipeline().addLast(new StreamRelay(source, () -> fail("Forwarded stream failed.")));
				source.config().setAutoRead(target.isWritable());
				if (source.type() == QuicStreamType.BIDIRECTIONAL)
					target.config().setAutoRead(source.isWritable());
			});
		}

		void completeSwitch(BackendSwitchResult result) {
			completeSwitch(result, null);
		}

		void completeSwitch(BackendSwitchResult result, FormattedMessage reason) {
			if (switchRequest != null) {
				var request = switchRequest;
				switchRequest = null;
				request.complete(result, reason);
			}
		}

		void fail(String message) {
			if (closed)
				return;
			LOGGER.debug("Backend connection to {} for {}: {}", server.name(), player, message);
			reject(FormattedMessage.text(message), BackendSwitchResult.FAILED);
		}

		void reject(FormattedMessage reason, BackendSwitchResult result) {
			if (route.pending == this) {
				route.pending = null;
				completeSwitch(client.active() ? result : BackendSwitchResult.DISCONNECTED, reason);
				close();
				if (route.loss != null && client.active())
					route.tryFallback();
				return;
			}
			var next = !ready && client.active() ? route.nextCandidate() : null;
			if (next != null) {
				route.current = next;
				next.pendingClientStreams.addAll(pendingClientStreams);
				pendingClientStreams.clear();
				close();
				client.setPacketHandler(new AuthenticatedPacketHandler(client));
				next.connect();
				return;
			}
			disconnected(Cause.CONNECTION_LOST, reason);
		}

		void disconnected(Cause cause, FormattedMessage reason) {
			close(cause, reason);
			// Before gameplay the client's active asset set is unknown. Never redirect
			// an explicit kick or start a new connection during proxy shutdown.
			if (playing && cause != Cause.KICKED && client.active() && route.proxy.networkManager().running()) {
				route.recover(reason, cause == Cause.CRASH);
				return;
			}
			client.disconnect(reason, cause == Cause.CRASH ? DisconnectErrorCode.CRASH : DisconnectErrorCode.NO_ERROR);
		}

		void close() {
			close(Cause.LEFT_PROXY, null);
		}

		// A pending bind can finish after the player leaves. Close any new socket
		// on subsequent calls, but only notify plugins once.
		void close(Cause cause, FormattedMessage reason) {
			boolean firstClose = !closed;
			closed = true;
			batch = null;
			if (firstClose && ready && player.clientType() == ClientType.GAME) {
				clearTransitionHud();
				if (route.current == this)
					player.currentBackend(null);
				var event = new BackendDisconnectEvent(player, server, cause, reason);
				if (cause == Cause.KICKED)
					player.notifyPlugins(new BackendKickEvent(player, server, reason), event);
				else
					player.notifyPlugins(event);
			}
			completeSwitch(client.active() ? BackendSwitchResult.FAILED : BackendSwitchResult.DISCONNECTED);
			if (listener != null)
				listener.interrupt();
			if (terrainTimeout != null)
				terrainTimeout.cancel(false);
			if (timeout != null)
				timeout.cancel(false);
			if (backend != null)
				backend.close();
			if (datagram != null) {
				// A kick can arrive mid-batch. Let epoll finish reading before
				// closing the socket so the next read doesn't fail.
				var socket = datagram;
				datagram = null;
				socket.eventLoop().execute(socket::close);
			}
			pendingClientStreams.forEach(Channel::close);
			pendingServerStreams.forEach(Channel::close);
			pendingClientStreams.clear();
			pendingServerStreams.clear();
		}

		private final class BackendPackets extends SimpleChannelInboundHandler<Packet> {

			@Override
			protected void channelRead0(ChannelHandlerContext context, Packet packet) {
				if (closed || !client.active())
					return;
				if (packet instanceof ServerDisconnect(FormattedMessage reason, boolean crash)) {
					var message = Objects.requireNonNullElse(reason, FormattedMessage.text("Backend disconnected."));
					// Only the message distinguishes /stop from a kick.
					var cause = crash ? Cause.CRASH
							: "server.general.disconnect.stoppingServer".equals(message.messageId()) ? Cause.SHUTDOWN
									: Cause.KICKED;
					if (!ready && cause == Cause.KICKED && player.clientType() == ClientType.GAME)
						player.notifyPlugins(new BackendKickEvent(player, server, message));
					if (route.pending == Session.this) {
						reject(message, BackendSwitchResult.FAILED);
						return;
					}
					disconnected(cause, message);
					return;
				}
				if ((ready || setup != null) && packet instanceof PacketFrame frame) {
					if (frame.id() == CommandTreeCodec.ID && player.clientType() == ClientType.GAME) {
						backendCommands = frame.snapshot();
						syncCommands();
						return;
					}
					// Each update replaces the entire set of visible components.
					if (frame.id() == VISIBLE_HUD_COMPONENTS) {
						hudVisibility = frame.snapshot();
						if (transitionHud != null)
							return;
					}
					if (frame.id() == CommonAssets.WORLD_SETTINGS && advertiseAssets(frame.snapshot()))
						return;
					assets.record(frame, setup != null);
				}
				if (setup != null) {
					var join = setup.accept(packet, route.viewRadius, transitionHud == null);
					if (join != null && !closed) {
						var updates = setup.updates();
						setup = null;
						route.handoff(join, updates);
					}
					return;
				}
				if (!ready) {
					if (!(packet instanceof AuthGrant grant) || token == null
							|| !tokens.verifyAcknowledgement(token, grant.authorizationGrant())) {
						fail("Backend did not accept Onyxium forwarding.");
						return;
					}
					context.pipeline().get(PacketDecoder.class).authenticated();
					if (route.pending == Session.this) {
						setup = new SwitchSetup(route.current.assets, assets, client.eventLoop(), workers,
								Session.this::setupReply);
						scheduleTimeout();
						return;
					}
					if (player.clientType() == ClientType.EDITOR) {
						// Editors bypass game commands and world switches.
						client.setPacketHandler(new GenericPacketHandler(client) {
							@Override
							protected void handle(Packet packet) {
								send(packet);
							}
						});
					}
					else {
						client.setPacketHandler(new ForwardingPacketHandler(player, route.proxy, route::forward));
					}
					activate();
					return;
				}
				if (packet.id() == 0 || packet.id() >= 11 && packet.id() <= 17) {
					fail("Unexpected backend authentication packet.");
					return;
				}
				if (terrainTimeout != null && terrainPing == null && packet instanceof Ping ping)
					terrainPing = ping;
				client.write(packet);
			}

			@Override
			public void channelWritabilityChanged(ChannelHandlerContext context) {
				updateReads();
				context.fireChannelWritabilityChanged();
			}

			@Override
			public void userEventTriggered(ChannelHandlerContext context, Object event) {
				if (event instanceof ChannelInputShutdownEvent || event instanceof ChannelOutputShutdownEvent) {
					fail("Backend game stream closed.");
				}
				context.fireUserEventTriggered(event);
			}

			@Override
			public void channelInactive(ChannelHandlerContext context) {
				fail("Backend game stream closed.");
			}

			@Override
			public void exceptionCaught(ChannelHandlerContext context, Throwable cause) {
				LOGGER.debug("Backend packet error on {}", server.name(), cause);
				fail("Invalid backend packet.");
			}

		}

	}

}

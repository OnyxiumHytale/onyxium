package dev.onyxium.proxy.io;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.StandardSocketOptions;
import java.nio.channels.DatagramChannel;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoop;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.group.ChannelGroup;
import io.netty.channel.group.DefaultChannelGroup;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.nio.NioChannelOption;
import io.netty.channel.socket.nio.NioDatagramChannel;
import io.netty.handler.codec.quic.InsecureQuicTokenHandler;
import io.netty.handler.codec.quic.QuicCodecDispatcher;
import io.netty.handler.codec.quic.QuicCongestionControlAlgorithm;
import io.netty.handler.codec.quic.QuicConnectionIdGenerator;
import io.netty.handler.codec.quic.QuicServerCodecBuilder;
import io.netty.handler.codec.quic.QuicSslContext;
import io.netty.handler.codec.quic.QuicSslContextBuilder;
import io.netty.handler.ssl.ClientAuth;
import io.netty.handler.ssl.util.InsecureTrustManagerFactory;
import io.netty.util.concurrent.ImmediateEventExecutor;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.onyxium.forwarding.ForwardingToken;
import dev.onyxium.proxy.api.ProxyServer;
import dev.onyxium.proxy.api.backend.BackendServer;
import dev.onyxium.proxy.api.network.NetworkInfo;
import dev.onyxium.proxy.api.network.NetworkManager;
import dev.onyxium.proxy.api.network.NetworkMetrics;
import dev.onyxium.proxy.auth.AuthConfiguration;
import dev.onyxium.proxy.auth.AuthenticationService;
import dev.onyxium.proxy.auth.HytaleAuthenticationService;
import dev.onyxium.proxy.backend.BackendConnector;
import dev.onyxium.proxy.config.ProxyConfiguration;
import dev.onyxium.proxy.io.connection.QuicConnectionInitializer;
import dev.onyxium.proxy.io.connection.QuicStreamInitializer;
import dev.onyxium.proxy.io.packet.ProtocolVersion;
import dev.onyxium.proxy.io.packet.handler.LoginContext;
import dev.onyxium.proxy.lifecycle.LifecycleException;
import dev.onyxium.proxy.player.PlayerRegistry;
import dev.onyxium.proxy.player.ProxyPlayer;
import dev.onyxium.proxy.plugin.PluginManager;
import dev.onyxium.proxy.util.SelfSignedCertificate;

@ApiStatus.Internal
public final class NettyNetworkManager implements NetworkManager {

	private static final Logger LOGGER = LoggerFactory.getLogger(NettyNetworkManager.class);

	private final NetworkInfo networkInfo;

	private final int configuredLoops;

	private final PlayerRegistry players = new PlayerRegistry();

	private final AuthenticationService providedAuthentication;

	private final AuthConfiguration authenticationConfiguration;

	private volatile Map<String, BackendServer> backends;

	private final List<String> initialBackends;

	private final ForwardingToken tokens;

	private final String password;

	private final Consumer<ProxyPlayer> onAuthenticated;

	private AuthenticationService authentication;

	private BackendConnector backendConnector;

	private volatile EventLoopGroup eventLoopGroup;

	private final Object shutdownLock = new Object();

	private final List<Channel> listeners = new ArrayList<>();

	private volatile InetSocketAddress boundAddress;

	private volatile List<EventLoopMonitor> monitors = List.of();

	private ChannelGroup connections;

	private volatile boolean running;

	public NettyNetworkManager(ProxyConfiguration configuration, AuthConfiguration authenticationConfiguration) {
		networkInfo = NetworkInfo.of(configuration.bindAddress());
		configuredLoops = configuration.listener.eventLoops;
		this.authenticationConfiguration = Objects.requireNonNull(authenticationConfiguration,
				"authenticationConfiguration");
		backends = configuration.backendServers();
		initialBackends = List.copyOf(configuration.initialServers);
		tokens = new ForwardingToken(configuration.forwarding.secret);
		password = configuration.password();
		providedAuthentication = null;
		onAuthenticated = null;
	}

	public NettyNetworkManager(InetSocketAddress bindAddress, AuthenticationService authentication, String password,
			Consumer<ProxyPlayer> onAuthenticated) {
		this(bindAddress, 0, authentication, password, onAuthenticated);
	}

	public NettyNetworkManager(InetSocketAddress bindAddress, int eventLoops, AuthenticationService authentication,
			String password, Consumer<ProxyPlayer> onAuthenticated) {
		this.networkInfo = NetworkInfo.of(Objects.requireNonNull(bindAddress, "bindAddress"));
		this.configuredLoops = eventLoops;
		this.providedAuthentication = Objects.requireNonNull(authentication, "authentication");
		this.authenticationConfiguration = null;
		this.backends = Map.of();
		this.initialBackends = List.of();
		this.tokens = null;
		this.password = password;
		this.onAuthenticated = Objects.requireNonNull(onAuthenticated, "onAuthenticated");
	}

	public Map<String, BackendServer> backends() {
		return backends;
	}

	/// Publish immutable snapshots so login and switch lookups never block on registry
	/// writes.
	public synchronized boolean registerBackend(BackendServer backend) {
		var updated = new LinkedHashMap<>(backends);
		if (updated.putIfAbsent(backend.name(), backend) != null)
			return false;
		backends = Collections.unmodifiableMap(updated);
		return true;
	}

	public synchronized boolean unregisterBackend(BackendServer backend) {
		var updated = new LinkedHashMap<>(backends);
		if (!updated.remove(backend.name(), backend))
			return false;
		backends = Collections.unmodifiableMap(updated);
		return true;
	}

	/// Check before taking the lifecycle lock. Shutdown holds it while waiting
	/// for the network loops to terminate, even after running() becomes false.
	public static void requireOffEventLoop(ProxyServer proxy) {
		if (!(proxy.networkManager() instanceof NettyNetworkManager network))
			return;
		var group = network.eventLoopGroup;
		if (group == null)
			return;
		for (var loop : group) {
			if (loop.inEventLoop())
				throw new IllegalStateException(
						"Proxy and plugin lifecycle changes cannot run on a network event loop");
		}
	}

	public PlayerRegistry players() {
		return players;
	}

	public InetSocketAddress boundAddress() {
		return Objects.requireNonNullElse(boundAddress, networkInfo.bindAddress());
	}

	@Override
	@NotNull
	public NetworkInfo networkInfo() {
		return this.networkInfo;
	}

	@Override
	public boolean running() {
		return this.running;
	}

	@Override
	public Optional<NetworkMetrics> metrics() {
		if (!running)
			return Optional.empty();
		var assets = backendConnector == null ? new NetworkMetrics.AssetQueue(0, 0, 0) : backendConnector.assetQueue();
		return Optional.of(EventLoopMonitor.snapshot(monitors, connections, assets));
	}

	public CompletionStage<Boolean> isBackendAvailable(String name) {
		var backend = backends.get(Objects.requireNonNull(name, "name"));
		if (!running || backend == null || backendConnector == null)
			return CompletableFuture.completedStage(false);
		var group = eventLoopGroup;
		if (group == null)
			return CompletableFuture.completedStage(false);
		return backendConnector.checkAvailability(backend, group.next());
	}

	public void start(ProxyServer proxy) throws LifecycleException {
		Objects.requireNonNull(proxy, "proxy");
		if (this.running) {
			throw new LifecycleException("Listener is already running on " + this.networkInfo.bindAddress());
		}

		if (providedAuthentication == null && !authenticationConfiguration.configured()) {
			throw new LifecycleException("Complete Hytale device login before starting the proxy");
		}

		try {
			this.authentication = providedAuthentication != null ? providedAuthentication
					: new HytaleAuthenticationService(authenticationConfiguration);
			var count = listenerCount();
			this.eventLoopGroup = new MultiThreadIoEventLoopGroup(count, NioIoHandler.newFactory());
			this.connections = new DefaultChannelGroup(ImmediateEventExecutor.INSTANCE, true);
			if (onAuthenticated == null)
				backendConnector = new BackendConnector(initialBackends, tokens,
						PluginManager.pluginJars(proxy.pluginService()));
			bindListeners(proxy, count);
			monitors = listeners.stream().map(EventLoopMonitor::new).toList();

			// Accept connections only once every socket and codec is ready.
			running = true;
			listeners.forEach(listener -> listener.config().setAutoRead(true));
			LOGGER.info("Listening on {} with {} {} (ALPN: {})", boundAddress, count,
					count == 1 ? "event loop" : "event loops", String.join(", ", networkInfo.applicationProtocols()));
		}
		catch (Exception | Error failure) {
			try {
				closeResources();
			}
			catch (RuntimeException cleanup) {
				failure.addSuppressed(cleanup);
			}
			if (failure instanceof InterruptedException)
				Thread.currentThread().interrupt();
			if (failure instanceof Error error)
				throw error;
			throw new LifecycleException("Failed to start the listener on " + networkInfo.bindAddress(), failure);
		}
	}

	/// Serialise concurrent stops separately from backend registration. A network
	/// callback may still update the registry while we wait for its loop to exit.
	public void stop() {
		synchronized (shutdownLock) {
			if (running)
				closeResources();
		}
	}

	/// Also handles a bind failure or interruption partway through startup.
	private void closeResources() {
		running = false;
		// QUIC close packets need their parent sockets until they have been flushed.
		if (connections != null)
			connections.close().awaitUninterruptibly();
		for (var listener : listeners)
			listener.close().awaitUninterruptibly();
		listeners.clear();
		monitors = List.of();
		boundAddress = null;
		if (backendConnector != null)
			backendConnector.close();
		if (eventLoopGroup != null) {
			eventLoopGroup.shutdownGracefully().syncUninterruptibly();
			eventLoopGroup = null;
		}
		if (authentication != null) {
			authentication.close();
			authentication = null;
		}
	}

	private int listenerCount() {
		if (configuredLoops < 0 || configuredLoops > ProxyConfiguration.Listener.MAX_EVENT_LOOPS)
			throw new IllegalArgumentException("Invalid listener event loop count: " + configuredLoops);
		var count = configuredLoops == 0 ? Math.min(4, Runtime.getRuntime().availableProcessors()) : configuredLoops;
		if (count == 1)
			return 1;
		// Check the actual NIO provider before allocating extra threads.
		try (var socket = DatagramChannel.open()) {
			socket.setOption(StandardSocketOptions.SO_REUSEPORT, true);
			return count;
		}
		catch (UnsupportedOperationException | IOException unavailable) {
			LOGGER.warn("UDP port sharing is unavailable. Using one event loop.");
			return 1;
		}
	}

	/// Each QUIC connection inherits its UDP socket's event loop. The dispatcher
	/// routes established connections back to their codec if the source port changes.
	private void bindListeners(ProxyServer proxy, int count) throws GeneralSecurityException, InterruptedException {
		var codec = serverCodec(proxy);
		var bootstrap = new Bootstrap().channel(NioDatagramChannel.class).option(ChannelOption.AUTO_READ, false);
		if (count == 1) {
			bootstrap.option(ChannelOption.SO_REUSEADDR, true).handler(codec.build());
		}
		else {
			bootstrap.option(NioChannelOption.of(StandardSocketOptions.SO_REUSEPORT), true);
			bootstrap.handler(new QuicCodecDispatcher() {
				@Override
				protected void initChannel(Channel channel, int length, QuicConnectionIdGenerator generator) {
					channel.pipeline()
						.addLast(codec.clone()
							.localConnectionIdLength(length)
							.connectionIdAddressGenerator(generator)
							.build());
				}
			});
		}

		var address = networkInfo.bindAddress();
		for (var loop : eventLoopGroup) {
			var binding = bootstrap.clone((EventLoop) loop).bind(address);
			listeners.add(binding.channel());
			var listener = binding.sync().channel();
			// When binding to port zero the first socket selects the port for the rest.
			address = (InetSocketAddress) listener.localAddress();
		}
		boundAddress = address;
	}

	private QuicServerCodecBuilder serverCodec(ProxyServer proxy) throws GeneralSecurityException {
		return new QuicServerCodecBuilder().sslContext(createSslContext())
			.tokenHandler(InsecureQuicTokenHandler.INSTANCE)
			.congestionControlAlgorithm(QuicCongestionControlAlgorithm.BBR)
			.activeMigration(false)
			.discoverPmtu(true)
			.maxIdleTimeout(QuicTransportParameters.IDLE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
			.initialMaxData(QuicTransportParameters.CONNECTION_BUFFER_SIZE)
			.initialMaxStreamDataBidirectionalLocal(QuicTransportParameters.STREAM_BUFFER_SIZE)
			.initialMaxStreamDataBidirectionalRemote(QuicTransportParameters.STREAM_BUFFER_SIZE)
			.initialMaxStreamDataUnidirectional(QuicTransportParameters.STREAM_BUFFER_SIZE)
			.initialMaxStreamsBidirectional(QuicTransportParameters.MAX_CONCURRENT_BIDIRECTIONAL_STREAMS)
			.initialMaxStreamsUnidirectional(QuicTransportParameters.MAX_CONCURRENT_UNIDIRECTIONAL_STREAMS)
			.handler(new QuicConnectionInitializer(
					new LoginContext(proxy, authentication, players, ProtocolVersion.CURRENT, password,
							onAuthenticated == null ? player -> backendConnector.connect(player, proxy)
									: onAuthenticated),
					connections))
			.streamHandler(new QuicStreamInitializer());
	}

	private QuicSslContext createSslContext() throws GeneralSecurityException {
		var certificate = SelfSignedCertificate.generate(SelfSignedCertificate.DEFAULT_COMMON_NAME);

		return QuicSslContextBuilder.forServer(certificate.privateKey(), null, certificate.certificate())
			.applicationProtocols(this.networkInfo.applicationProtocols().toArray(String[]::new))
			.earlyData(false)
			.clientAuth(ClientAuth.REQUIRE)
			.trustManager(InsecureTrustManagerFactory.INSTANCE)
			.build();
	}

}

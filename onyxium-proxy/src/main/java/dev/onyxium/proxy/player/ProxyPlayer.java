package dev.onyxium.proxy.player;

import module java.base;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.onyxium.proxy.api.ProxyServer;
import dev.onyxium.proxy.api.backend.BackendServer;
import dev.onyxium.proxy.api.backend.BackendSwitchResult;
import dev.onyxium.proxy.api.event.BackendConnectedEvent;
import dev.onyxium.proxy.api.event.BackendPreConnectEvent;
import dev.onyxium.proxy.api.message.FormattedMessage;
import dev.onyxium.proxy.api.player.Player;
import dev.onyxium.proxy.auth.AuthenticatedProfile;
import dev.onyxium.proxy.io.connection.DisconnectErrorCode;
import dev.onyxium.proxy.io.connection.ProtocolConnection;
import dev.onyxium.proxy.io.packet.ClientType;
import dev.onyxium.proxy.io.packet.HostAddress;
import dev.onyxium.proxy.io.packet.ProtocolVersion;
import dev.onyxium.proxy.io.packet.auth.Connect;
import dev.onyxium.proxy.io.packet.chat.ServerMessage;

/// Created only after mutual authentication and the optional password challenge succeed.
public final class ProxyPlayer implements Player {

	private static final Logger LOGGER = LoggerFactory.getLogger(ProxyPlayer.class);

	private final ProxyServer proxy;

	private volatile BackendServer currentBackend;

	private BackendServer lastPlayed;

	private final Set<ProxyPlayer> editors = new HashSet<>();

	private BiConsumer<BackendServer, SwitchRequest> switchRequest;

	private final ProtocolConnection connection;

	private final AuthenticatedProfile profile;

	private final ProtocolVersion protocolVersion;

	private final ClientType clientType;

	private final String clientVersion;

	private final String language;

	private final byte[] referralData;

	private final HostAddress referralSource;

	public ProxyPlayer(ProtocolConnection connection, AuthenticatedProfile profile, Connect connect, ProxyServer proxy) {
		this.proxy = Objects.requireNonNull(proxy, "proxy");
		this.connection = connection;
		this.profile = profile;
		protocolVersion = new ProtocolVersion(connect.protocolCrc(), connect.protocolBuildNumber());
		clientType = connect.clientType();
		clientVersion = connect.clientVersion();
		language = connect.language();
		referralData = connect.referralData() == null ? null : connect.referralData().clone();
		referralSource = connect.referralSource();
	}

	@Override
	public @NotNull UUID uuid() {
		return profile.uniqueId();
	}

	@Override
	public @NotNull String username() {
		return profile.username();
	}

	@Override
	public @NotNull SocketAddress remoteAddress() {
		return connection.remoteAddress();
	}

	@Override
	public Optional<BackendServer> currentBackend() {
		return active() ? Optional.ofNullable(currentBackend) : Optional.empty();
	}

	/// Editors belong to the backend where they opened. Never send edits to a new world.
	public void currentBackend(BackendServer backend) {
		for (var editor : editors)
			editor.disconnect(FormattedMessage.text("Your game left this backend."));
		editors.clear();
		currentBackend = backend;
	}

	/// Called on the destination's virtual thread while the current route stays active.
	public BackendPreConnectEvent checkBackend(BackendServer backend) {
		var event = new BackendPreConnectEvent(this, currentBackend, backend);
		proxy.eventBus().postEvent(event);
		return event;
	}

	/// Capture both destinations on the event loop before notifying plugins.
	public void backendReady(BackendServer backend) {
		var event = new BackendConnectedEvent(this, lastPlayed, backend);
		lastPlayed = backend;
		Thread.startVirtualThread(() -> {
			try {
				proxy.eventBus().postEvent(event);
			}
			catch (RuntimeException exception) {
				LOGGER.warn("Backend connection listener failed for {}", this, exception);
			}
		});
	}

	/// Both connections share the proxy listener's event loop. Pin the editor to
	/// the authenticated player's destination without taking another player slot.
	public boolean attachEditor(ProxyPlayer editor) {
		if (!active() || currentBackend == null)
			return false;
		editor.currentBackend = currentBackend;
		editors.add(editor);
		editor.connection.onClose(() -> editors.remove(editor));
		return true;
	}

	@Override
	public CompletionStage<BackendSwitchResult> switchBackend(@NotNull String name) {
		var result = new CompletableFuture<BackendSwitchResult>();
		switchBackend(name, new SwitchRequest(() -> {}, (status, _) -> result.complete(status)));
		// Plugin continuations must never block the shared QUIC event loop.
		return result.thenApplyAsync(Function.identity(), Thread::startVirtualThread);
	}

	/// Only the command needs progress and the formatted reason for rejection.
	/// These callbacks can run on the connection loop and must not block.
	public record SwitchRequest(Runnable connecting, BiConsumer<BackendSwitchResult, FormattedMessage> finished) {
		public void complete(BackendSwitchResult result) {
			finished.accept(result, null);
		}
	}

	public void switchBackend(String name, SwitchRequest request) {
		var target = proxy.backends().get(Objects.requireNonNull(name, "name"));
		if (target == null) {
			request.complete(BackendSwitchResult.UNKNOWN_BACKEND);
			return;
		}

		try {
			connection.eventLoop().execute(() -> {
				if (!active())
					request.complete(BackendSwitchResult.DISCONNECTED);
				else if (switchRequest == null)
					request.complete(BackendSwitchResult.NOT_READY);
				else
					switchRequest.accept(target, request);
			});
		}
		catch (RejectedExecutionException ignored) {
			request.complete(BackendSwitchResult.DISCONNECTED);
		}
	}

	public void onSwitchRequest(BiConsumer<BackendServer, SwitchRequest> handler) {
		switchRequest = handler;
	}

	@Override
	public boolean active() {
		return connection.active();
	}

	/// Checks the current proxy provider. Backend permissions are separate.
	@Override
	public boolean hasPermission(String permission) {
		return proxy.permissionService().hasPermission(uuid(), permission);
	}

	@Override
	public void disconnect(@NotNull FormattedMessage reason) {
		Objects.requireNonNull(reason, "Reason cannot be null");
		connection.eventLoop().execute(() -> connection.disconnect(reason, DisconnectErrorCode.NO_ERROR));
	}

	@Override
	public void sendMessage(@NotNull FormattedMessage message) {
		Objects.requireNonNull(message, "Message cannot be null");
		connection.eventLoop().execute(() -> connection.write(new ServerMessage(message)));
	}

	public ProtocolConnection connection() {
		return connection;
	}

	public AuthenticatedProfile profile() {
		return profile;
	}

	public ProtocolVersion protocolVersion() {
		return protocolVersion;
	}

	public ClientType clientType() {
		return clientType;
	}

	public String clientVersion() {
		return clientVersion;
	}

	public String language() {
		return language;
	}

	public byte[] referralData() {
		return referralData == null ? null : referralData.clone();
	}

	public HostAddress referralSource() {
		return referralSource;
	}

	@Override
	public String toString() {
		return "ProxyPlayer[uuid=" + uuid() + ", username=" + username() + "]";
	}

}

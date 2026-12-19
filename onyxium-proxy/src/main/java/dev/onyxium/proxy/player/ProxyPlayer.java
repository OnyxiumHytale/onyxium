package dev.onyxium.proxy.player;

import module java.base;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.onyxium.eventbus.Event;
import dev.onyxium.proxy.api.ProxyServer;
import dev.onyxium.proxy.api.backend.BackendServer;
import dev.onyxium.proxy.api.backend.BackendSwitchResult;
import dev.onyxium.proxy.api.event.BackendConnectedEvent;
import dev.onyxium.proxy.api.event.BackendPreConnectEvent;
import dev.onyxium.proxy.api.message.FormattedMessage;
import dev.onyxium.proxy.api.player.Player;
import dev.onyxium.proxy.api.ui.CustomHud;
import dev.onyxium.proxy.auth.AuthenticatedProfile;
import dev.onyxium.proxy.io.connection.DisconnectErrorCode;
import dev.onyxium.proxy.io.connection.ProtocolConnection;
import dev.onyxium.proxy.io.packet.ClientType;
import dev.onyxium.proxy.io.packet.HostAddress;
import dev.onyxium.proxy.io.packet.ProtocolVersion;
import dev.onyxium.proxy.io.packet.auth.Connect;
import dev.onyxium.proxy.io.packet.chat.ServerMessage;
import dev.onyxium.proxy.io.packet.player.CustomHudPacket;

/// Created only after mutual authentication and the optional password challenge succeed.
public final class ProxyPlayer implements Player {

	private static final Logger LOGGER = LoggerFactory.getLogger(ProxyPlayer.class);

	private final ProxyServer proxy;

	private volatile BackendServer currentBackend;

	private volatile long backendSession;

	private String initialBackend;

	private BackendServer lastPlayed;

	private CompletableFuture<Void> notifications = CompletableFuture.completedFuture(null);

	private final Set<ProxyPlayer> editors = new HashSet<>();

	private final Map<String, Integer> hudOrders = new HashMap<>();

	private BiConsumer<BackendServer, SwitchRequest> switchRequest;

    private Runnable commandRefresh;

    public void onCommandRefresh(@Nullable Runnable handler) {
        commandRefresh = handler;
    }

    @Override
    public void refreshCommands() {
        connection.eventLoop().execute(() -> {
            if (commandRefresh != null) {
                commandRefresh.run();
            }
        });
    }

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

	public void initialBackend(@Nullable String name) {
		initialBackend = name;
	}

	public @Nullable String initialBackend() {
		return initialBackend;
	}

	/// Only the game's event loop changes the backend and its set of editors.
	public void currentBackend(@Nullable BackendServer backend) {
		backendSession++;
		currentBackend = backend;
		if (editors.isEmpty())
			return;
		var reason = FormattedMessage.text("Your game left this backend.");
		for (var editor : editors) {
			try {
				editor.disconnect(reason);
			}
			catch (RejectedExecutionException ignored) {
				// The editor's event loop has already stopped.
			}
		}
		editors.clear();
	}

	/// Detect even a round trip to the same destination.
	public long backendSession() {
		return backendSession;
	}

	/// The previous destination is captured before dispatch, even if its transport closes.
	public BackendPreConnectEvent checkBackend(BackendServer backend, BackendServer previous, boolean recovery) {
		var event = new BackendPreConnectEvent(this, previous, backend, recovery);
		proxy.eventBus().postEvent(event);
		return event;
	}

	/// Capture both destinations on the event loop before notifying plugins.
	public void backendReady(BackendServer backend) {
		var event = new BackendConnectedEvent(this, lastPlayed, backend);
		lastPlayed = backend;
		notifyPlugins(event);
	}

	/// Queue from the connection's event loop. A quick disconnect must never
	/// overtake its join, even if a listener is still working on the join.
	public void notifyPlugins(Event... events) {
		notifications = notifications.thenRunAsync(() -> {
			for (var event : events)
				proxy.eventBus().postEvent(event);
		}, Thread::startVirtualThread).exceptionally(failure -> {
			LOGGER.warn("Notification failed for {}", this, failure);
			return null;
		});
	}

	/// Register on the game's loop and resume authentication on the editor's loop.
	/// Both run inline when the two connections share a listener.
	public void attachEditor(ProxyPlayer editor, Consumer<Boolean> complete) {
		editor.connection.onClose(() -> onEventLoop(() -> editors.remove(editor)));
		if (!onEventLoop(() -> registerEditor(editor, complete)))
			complete.accept(false);
	}

	private void registerEditor(ProxyPlayer editor, Consumer<Boolean> complete) {
		var backend = active() ? currentBackend : null;
		var session = backendSession;
		if (backend != null && editor.active())
			editors.add(editor);

		if (!editor.onEventLoop(() -> {
			// The game may have switched while the editor was waiting to resume.
			if (backend == null || session != backendSession || !active() || !editor.active()) {
				complete.accept(false);
				return;
			}
			editor.currentBackend = backend;
			complete.accept(true);
		}))
			editors.remove(editor);
	}

	private boolean onEventLoop(Runnable task) {
		var loop = connection.eventLoop();
		if (loop.inEventLoop()) {
			task.run();
			return true;
		}
		try {
			loop.execute(task);
			return true;
		}
		catch (RejectedExecutionException ignored) {
			return false;
		}
	}

	@Override
	public void switchBackend(@NotNull String name, @Nullable Runnable onConnecting,
			@NotNull BiConsumer<BackendSwitchResult, @Nullable FormattedMessage> onComplete) {
		var target = proxy.backends().get(Objects.requireNonNull(name, "name"));
		var request = new SwitchRequest(onConnecting, Objects.requireNonNull(onComplete, "onComplete"));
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

	/// Serialize callbacks for one request without running plugin code on the QUIC loop.
	public static final class SwitchRequest {

		private final Runnable onConnecting;

		private final BiConsumer<BackendSwitchResult, FormattedMessage> onComplete;

		private CompletableFuture<Void> progress = CompletableFuture.completedFuture(null);

		private SwitchRequest(Runnable onConnecting, BiConsumer<BackendSwitchResult, FormattedMessage> onComplete) {
			this.onConnecting = onConnecting;
			this.onComplete = onComplete;
		}

		public void connecting() {
			if (onConnecting != null)
				progress = CompletableFuture.runAsync(onConnecting, Thread::startVirtualThread);
		}

		public void complete(BackendSwitchResult result) {
			complete(result, null);
		}

		public void complete(BackendSwitchResult result, FormattedMessage reason) {
			progress.handleAsync((_, failure) -> {
				if (failure != null)
					LOGGER.warn("Backend switch progress callback failed", failure);
				onComplete.accept(result, reason);
				return null;
			}, Thread::startVirtualThread).exceptionally(failure -> {
				LOGGER.warn("Backend switch completion callback failed", failure);
				return null;
			});
		}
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

	@Override
	public void showHud(@NotNull String id, @NotNull CustomHud hud) {
		var key = hudKey(id);
		Objects.requireNonNull(hud, "hud");
		connection.eventLoop().execute(() -> {
			if (active() && lastPlayed != null) {
				hudOrders.put(key, hud.zOrder());
				connection.write(CustomHudPacket.show(key, hud));
			}
		});
	}

	@Override
	public void updateHud(@NotNull String id, @NotNull String selector, @NotNull Object value) {
		var key = hudKey(id);
		var property = new CustomHud.Property(selector, value);
		connection.eventLoop().execute(() -> {
			var order = hudOrders.get(key);
			if (active() && order != null)
				connection.write(CustomHudPacket.update(key, order, property));
		});
	}

	@Override
	public void removeHud(@NotNull String id) {
		var key = hudKey(id);
		connection.eventLoop().execute(() -> {
			if (active() && hudOrders.remove(key) != null)
				connection.write(CustomHudPacket.remove(key));
		});
	}

	private static String hudKey(String id) {
		if (id.isBlank() || id.length() > 128)
			throw new IllegalArgumentException("Expected a HUD ID of 1 to 128 characters");
		return "Onyxium.Plugin." + id;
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

package dev.onyxium.proxy.api;

import module java.base;

import dev.onyxium.eventbus.EventBus;
import dev.onyxium.proxy.api.backend.BackendServer;
import dev.onyxium.proxy.api.command.CommandDispatcher;
import dev.onyxium.proxy.api.command.ConsoleSource;
import dev.onyxium.proxy.api.network.NetworkManager;
import dev.onyxium.proxy.api.permission.PermissionService;
import dev.onyxium.proxy.api.player.Player;
import dev.onyxium.proxy.api.plugin.PluginService;
import dev.onyxium.proxy.api.service.ServiceRegistry;

/// Access to the proxy and its shared services.
///
/// ## Threading
///
/// Each connection has a network event loop. Plugin callbacks can run concurrently,
/// even for the same player. Protect mutable state shared by multiple callbacks.
///
/// * Incoming chat and commands run in order on virtual threads per player.
///   A slow command delays that player's next command while gameplay continues.
/// * Login and backend access checks run on virtual threads. The connection
///   waits for the decision. Change cancellable events inside the listener.
///   A later change or a change from another thread throws [IllegalStateException].
/// * Join, backend connection, kick and disconnect notifications run in session
///   order on a separate chain. A command or access check can overlap them.
///   Use the backend on the event when recording where a player has been.
/// * Calling the event bus or command dispatcher directly runs handlers on your
///   thread. Tasks submitted to a plugin scheduler run independently.
public interface ProxyServer {

	/// The network listener and its current status.
	NetworkManager networkManager();

	/// Each dispatch uses a snapshot of the listeners for that event type.
	/// Removing a listener does not interrupt a dispatch already in progress.
	EventBus eventBus();

	/// The shared command dispatcher. Plugin lifecycle callbacks supply the owner
	/// automatically. At other times use the plugin registration helpers.
	/// Direct dispatch runs on the calling thread. The proxy runs incoming player
	/// commands on virtual threads, in order per player.
	CommandDispatcher commandDispatcher();

	/// Returns the instance of [dev.onyxium.proxy.api.command.CommandSource] responsible for console command handling.
	ConsoleSource console();

	/// Shared plugin management API. Use it to look up loaded plugins or request
	/// activation changes with dependency checks instead of invoking plugin callbacks directly.
	PluginService pluginService();

	/// Typed services provided by plugins running on this proxy.
	ServiceRegistry services();

	/// Checks player permissions through the active plugin provider.
	PermissionService permissionService();

	/// Stops the proxy and waits for network, authentication, and plugin cleanup.
	/// Concurrent callers wait for the same cleanup to finish.
	/// Throws [IllegalStateException] on a network event loop or during a plugin lifecycle callback.
	void shutdown();

	/// Read-only snapshot of configured and runtime destinations, in registration order.
	Map<String, BackendServer> backends();

	/// Makes a backend available for routing until removal or restart. Returns false
	/// if the name is taken. Registration does not change the login fallback order.
	boolean registerBackend(BackendServer backend);

	/// Stops new connections without disconnecting existing players or editing YAML.
	/// Returns false if the name is absent or points to a different address.
	boolean unregisterBackend(BackendServer backend);

	/// Checks whether a registered backend accepts a Hytale QUIC handshake within
	/// three seconds. No player identity is sent. A reachable backend can still
	/// reject forwarding or individual players. Returns false while the proxy is stopped.
	CompletionStage<Boolean> isBackendAvailable(String name);

	/// Players currently routed to this exact destination, excluding asset editors.
	default List<Player> players(BackendServer backend) {
		Objects.requireNonNull(backend, "backend");
		return players().stream().filter(player -> backend.equals(player.currentBackend().orElse(null))).toList();
	}

	/// Counts players using the same handoff boundary as [Player#currentBackend()].
	default int playerCount(BackendServer backend) {
		return players(backend).size();
	}

	/// Returns an unmodifiable snapshot of the registered players.
	///
	/// @return the players registered when the snapshot was taken
	Collection<Player> players();

	/// Looks up a registered player by UUID.
	///
	/// @param uniqueId the player's UUID
	/// @return the player, or an empty optional if none is registered
	Optional<Player> player(UUID uniqueId);

	/// Looks up a registered player by their username. Avoid searching by name if you have the player's uuid.
	///
	/// @param username the player's username
	/// @return the player, or an empty optional if none is registered
	Optional<Player> player(String username);

}

package dev.onyxium.proxy.api.player;

import module java.base;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import dev.onyxium.proxy.api.backend.BackendServer;
import dev.onyxium.proxy.api.backend.BackendSwitchResponse;
import dev.onyxium.proxy.api.backend.BackendSwitchResult;
import dev.onyxium.proxy.api.command.CommandSource;
import dev.onyxium.proxy.api.message.FormattedMessage;
import dev.onyxium.proxy.api.ui.CustomHud;

/// An authenticated player's identity and connection to the proxy.
///
/// You can use this handle from any thread. Messages, HUD changes, disconnects
/// and switch requests are queued on the connection's event loop. Returning
/// from a call does not mean the client has received it. For a switch, use
/// the completion result to decide when to send further updates.
public interface Player extends CommandSource {

	/// The account UUID verified during authentication.
	UUID uuid();

	/// The username verified during authentication.
	String username();

	/// The remote address of the client connected to the proxy.
	SocketAddress remoteAddress();

	/// The backend that acknowledged forwarding. Empty during login and after disconnect.
	Optional<BackendServer> currentBackend();

    /// Queues a refresh of in-game command suggestions after a permission or command change.
    /// Has no effect when the client has no active command tree.
    default void refreshCommands() {
    }

	/// Requests a seamless switch by configured backend name. Safe from any thread.
	/// The caller controls all chat feedback, including failures and cancellations.
	/// Overlapping requests are rejected without queuing them.
	///
	/// The current backend changes at handoff, before the client finishes loading.
	/// The returned stage reports [BackendSwitchResult#CONNECTED] only once the
	/// client confirms gameplay. Cancelling a dependent future does not stop the switch.
	///
	/// @see dev.onyxium.proxy.api.event.BackendPreConnectEvent
	/// @see dev.onyxium.proxy.api.event.BackendConnectedEvent
	default CompletionStage<BackendSwitchResponse> switchBackend(@NotNull String name) {
		var result = new CompletableFuture<BackendSwitchResponse>();
		switchBackend(name, null, (status, reason) -> result.complete(new BackendSwitchResponse(status, reason)));
		return result.minimalCompletionStage();
	}

	/// Requests the same silent switch with callbacks for caller-controlled feedback.
	/// Callbacks run on virtual threads. Completion waits for the progress callback
	/// to return, so never wait for the switch inside that callback. Event listeners
	/// can still be processing the previous or new backend when completion runs.
	///
	/// @param name the configured backend name
	/// @param onConnecting runs only after approval, when the connection starts.
	///                     Pass `null` to skip progress notifications.
	/// @param onComplete receives the final result once, even for rejected requests.
	///                   The reason is the plugin's message for cancellation, a failure
	///                   detail when available, or `null` otherwise.
	void switchBackend(@NotNull String name, @Nullable Runnable onConnecting,
			@NotNull BiConsumer<BackendSwitchResult, @Nullable FormattedMessage> onComplete);

	/// Resolves the destination by name so forwarding always uses the configured address.
	default CompletionStage<BackendSwitchResponse> switchBackend(@NotNull BackendServer backend) {
		return switchBackend(backend.name());
	}

	/// Whether the client connection is still open.
	boolean active();

	/// Schedules disconnection with a formatted reason. Safe to call from any thread.
	void disconnect(@NotNull FormattedMessage reason);

	/// Schedules disconnection with a plain-text reason. Safe to call from any thread.
	default void disconnect(@NotNull String reason) {
		disconnect(FormattedMessage.text(reason));
	}

	/// Sends a message with Hytale formatting intact. Safe to call from any thread.
	@Override
	void sendMessage(@NotNull FormattedMessage message);

	/// Shows a HUD for this player, replacing any layer with the same ID.
	/// Plugins share the player's layer IDs, so prefix yours with your plugin name.
	/// Use [BackendConnectedEvent][dev.onyxium.proxy.api.event.BackendConnectedEvent]
	/// to show a HUD on join. Calls before the first gameplay acknowledgement are ignored.
	///
	/// HUD operations run on the connection's event loop and can be called from any thread.
	/// For a loading screen that clears itself, use
	/// [setTransitionHud][dev.onyxium.proxy.api.event.BackendPreConnectEvent#setTransitionHud].
	///
	/// @param id a non-blank layer ID of up to 128 characters, such as `example.status`
	/// @param hud the layout, drawing order and initial property values
	void showHud(@NotNull String id, @NotNull CustomHud hud);

	/// Changes one property without reloading the layout or changing its drawing order.
	/// For example, `player.updateHud("example.status", "#Status.Text", "Ready")`.
	/// Uses the same selectors and value types as [CustomHud#set].
	/// If the layer is absent, the update is ignored.
	void updateHud(@NotNull String id, @NotNull String selector, @NotNull Object value);

	/// Removes the layer created by [#showHud]. Does nothing if the layer is absent.
	void removeHud(@NotNull String id);

}

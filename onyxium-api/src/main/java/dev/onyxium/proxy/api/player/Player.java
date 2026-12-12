package dev.onyxium.proxy.api.player;

import module java.base;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import dev.onyxium.proxy.api.backend.BackendServer;
import dev.onyxium.proxy.api.backend.BackendSwitchResponse;
import dev.onyxium.proxy.api.backend.BackendSwitchResult;
import dev.onyxium.proxy.api.command.CommandSource;
import dev.onyxium.proxy.api.message.FormattedMessage;

/// An authenticated player's identity and connection to the proxy.
public interface Player extends CommandSource {

	/// Returns the player's verified UUID.
	///
	/// @return the authenticated account's UUID
	UUID uuid();

	/// Returns the player's verified username.
	///
	/// @return the username established during authentication
	String username();

	/// Returns the client's remote socket address.
	///
	/// @return the address of the client's connection to the proxy
	SocketAddress remoteAddress();

	/// The backend that acknowledged forwarding. Empty during login and after disconnect.
	Optional<BackendServer> currentBackend();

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
	/// Callbacks run in order on virtual threads without blocking the connection.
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

	/// Returns whether the client's connection is currently active.
	///
	/// @return `true` if the connection is active
	boolean active();

	/// Schedules disconnection with a formatted reason. Safe to call from any thread.
	///
	/// @param reason the message to display to the player
	void disconnect(@NotNull FormattedMessage reason);

	/// Schedules disconnection with a plain-text reason. Safe to call from any thread.
	///
	/// @param reason the message to display to the player
	default void disconnect(@NotNull String reason) {
		disconnect(FormattedMessage.text(reason));
	}

	/// Schedules message delivery with Hytale formatting intact. Safe to call from any thread.
	///
	/// @param message the message to send to the player
	@Override
	void sendMessage(@NotNull FormattedMessage message);

}

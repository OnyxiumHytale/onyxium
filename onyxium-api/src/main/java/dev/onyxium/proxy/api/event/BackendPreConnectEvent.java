package dev.onyxium.proxy.api.event;

import java.util.Objects;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import dev.onyxium.eventbus.CancellableEvent;
import dev.onyxium.proxy.api.backend.BackendServer;
import dev.onyxium.proxy.api.message.FormattedMessage;
import dev.onyxium.proxy.api.player.Player;

/// Fired before opening a game connection to a backend. Listeners run on a virtual
/// thread and must decide before returning. The current world stays playable while
/// a switch is being checked.
///
/// Cancelling a switch keeps the player on their previous backend. The built-in
/// server command displays the cancellation reason. API requests are silent.
/// During login the proxy tries the next configured backend, firing a new event
/// for each attempt. If none remain, it disconnects the player with the reason.
public final class BackendPreConnectEvent implements CancellableEvent {

	private final Player player;

	private final BackendServer previousBackend;

	private final BackendServer backend;

	private boolean cancelled;

	private FormattedMessage cancelledMessage = FormattedMessage.text("Connection blocked");

	public BackendPreConnectEvent(@NotNull Player player, @Nullable BackendServer previousBackend,
			@NotNull BackendServer backend) {
		this.player = Objects.requireNonNull(player, "player");
		this.previousBackend = previousBackend;
		this.backend = Objects.requireNonNull(backend, "backend");
	}

	public @NotNull Player player() {
		return player;
	}

	/// The active backend for a switch, or `null` for every login attempt.
	public @Nullable BackendServer previousBackend() {
		return previousBackend;
	}

	/// The configured destination awaiting approval.
	public @NotNull BackendServer backend() {
		return backend;
	}

	@Override
	public boolean isCancelled() {
		return cancelled;
	}

	@Override
	public void setCancelled(boolean cancelled) {
		this.cancelled = cancelled;
	}

	public @NotNull FormattedMessage getCancelledMessage() {
		return cancelledMessage;
	}

	/// Sets the reason displayed if the event is cancelled.
	public void setFormattedMessage(@NotNull FormattedMessage cancelledMessage) {
		this.cancelledMessage = Objects.requireNonNull(cancelledMessage, "cancelledMessage");
	}

}

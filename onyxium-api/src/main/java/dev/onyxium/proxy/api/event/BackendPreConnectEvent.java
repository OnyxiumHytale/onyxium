package dev.onyxium.proxy.api.event;

import java.util.Objects;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import dev.onyxium.eventbus.CancellableEvent;
import dev.onyxium.proxy.api.backend.BackendServer;
import dev.onyxium.proxy.api.message.FormattedMessage;
import dev.onyxium.proxy.api.player.Player;

/// Fired before opening a game connection to a backend. Listeners run on a virtual
/// thread and must decide before returning.
///
/// Cancelling a switch keeps the player on their previous backend. The built-in
/// server command displays the cancellation reason. API requests are silent.
/// During login or recovery a cancellation skips that destination and the next
/// candidate gets its own event.
public final class BackendPreConnectEvent implements CancellableEvent {

	private final Player player;

	private final BackendServer previousBackend;

	private final BackendServer backend;

	private final boolean recovery;

	private boolean cancelled;

	private FormattedMessage cancelledMessage = FormattedMessage.text("Connection blocked");

	public BackendPreConnectEvent(@NotNull Player player, @Nullable BackendServer previousBackend,
			@NotNull BackendServer backend) {
		this(player, previousBackend, backend, false);
	}

	public BackendPreConnectEvent(@NotNull Player player, @Nullable BackendServer previousBackend,
			@NotNull BackendServer backend, boolean recovery) {
		this.player = Objects.requireNonNull(player, "player");
		this.previousBackend = previousBackend;
		this.backend = Objects.requireNonNull(backend, "backend");
		this.recovery = recovery;
	}

	public @NotNull Player player() {
		return player;
	}

	/// The backend being left or recovered from, or `null` for login attempts.
	public @Nullable BackendServer previousBackend() {
		return previousBackend;
	}

	/// The configured destination awaiting approval.
	public @NotNull BackendServer backend() {
		return backend;
	}

	/// True when the proxy is finding a replacement for a lost backend.
	public boolean isRecovery() {
		return recovery;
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

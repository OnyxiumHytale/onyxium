package dev.onyxium.proxy.api.event;

import java.util.Objects;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import dev.onyxium.proxy.api.player.Player;

/// Fired after authentication and any password challenge, before registration
/// and backend connection. Cancelling this event rejects the login.
public final class PostLoginEvent extends CancellableConnectionEvent {

	private final Player player;

	private String initialBackend;

	public PostLoginEvent(@NotNull Player player) {
		this.player = Objects.requireNonNull(player, "player");
	}

	/// Returns the authenticated player attempting to log in.
	@NotNull
	public Player player() {
		return this.player;
	}

	/// The preferred registered name, or `null` to use the configured login order.
	public @Nullable String initialBackend() {
		return initialBackend;
	}

	/// Try this backend first for this login only. Missing or unreachable backends
	/// and attempts cancelled by [BackendPreConnectEvent] fall through to the
	/// configured list. An explicit kick from a login backend ends the connection.
	public void setInitialBackend(@Nullable String name) {
		requireDispatchThread();
		initialBackend = name;
	}

}

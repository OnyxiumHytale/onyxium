package dev.onyxium.proxy.api.event;

import java.util.Objects;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import dev.onyxium.proxy.api.backend.BackendServer;
import dev.onyxium.proxy.api.player.Player;
import dev.onyxium.proxy.api.ui.CustomHud;

/// Fired before opening a game connection to a backend. Listeners run on a virtual
/// thread and must decide before returning.
///
/// Cancelling a switch keeps the player on their previous backend. The built-in
/// server command displays the cancellation reason. API requests are silent.
/// During login or recovery a cancellation skips that destination and the next
/// candidate gets its own event.
public final class BackendPreConnectEvent extends CancellableConnectionEvent {

	private final Player player;

	private final BackendServer previousBackend;

	private final BackendServer backend;

	private final boolean recovery;

	private CustomHud transitionHud;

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

	/// The HUD selected by a listener, or `null` for the native fade.
	public @Nullable CustomHud transitionHud() {
		return transitionHud;
	}

	/// Replaces the native fade with a fullscreen HUD from handoff until gameplay
	/// resumes. Onyxium hides the built-in HUD components during the transition
	/// and restores the destination's selection afterwards. The document must
	/// cover the world while chunks are replaced.
	/// Initial login and cancelled connections never show it.
	public void setTransitionHud(@Nullable CustomHud hud) {
		transitionHud = hud;
	}

}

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

	/// The player whose connection is awaiting approval.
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

	/// The current choice for this attempt, or `null` for Hytale's fade.
	/// Check this before replacing a screen supplied by an earlier listener.
	public @Nullable CustomHud transitionHud() {
		return transitionHud;
	}

	/// Selects a loading screen for a switch or recovery. The screen appears when
	/// the proxy hands the player over to the destination. Initial login and
	/// attempts that end before handoff never show it.
	///
	/// ```java
	/// var hud = CustomHud.fromFile("Onyxium/Example/Transition.ui", 1000);
	/// event.setTransitionHud(hud.set("#Destination.Text", event.backend().name()));
	/// ```
	///
	/// Use an opaque, full-screen background to cover the world as terrain changes.
	/// Onyxium hides the built-in HUD during the switch. When gameplay resumes,
	/// it removes the screen and restores the latest HUD visibility settings
	/// before firing [BackendConnectedEvent].
	///
	/// @param hud the loading screen, or `null` to restore Hytale's fade
	public void setTransitionHud(@Nullable CustomHud hud) {
		requireDispatchThread();
		transitionHud = hud;
	}

}

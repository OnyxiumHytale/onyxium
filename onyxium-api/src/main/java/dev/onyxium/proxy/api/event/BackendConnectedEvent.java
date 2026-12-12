package dev.onyxium.proxy.api.event;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import dev.onyxium.eventbus.Event;
import dev.onyxium.proxy.api.backend.BackendServer;
import dev.onyxium.proxy.api.player.Player;

/// Fired once when the client confirms gameplay on its initial backend or after
/// a successful switch. The previous backend is `null` on the initial join.
/// Listeners run on a virtual thread without holding up gameplay. Use the backend
/// values on the event because the player may have moved again by delivery time.
public record BackendConnectedEvent(@NotNull Player player, @Nullable BackendServer previousBackend,
		@NotNull BackendServer backend) implements Event {

}

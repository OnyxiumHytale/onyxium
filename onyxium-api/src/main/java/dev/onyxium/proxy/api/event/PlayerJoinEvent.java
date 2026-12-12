package dev.onyxium.proxy.api.event;

import dev.onyxium.eventbus.Event;
import dev.onyxium.proxy.api.player.Player;

/// Fired once after a verified game session enters the proxy's player registry.
/// Backend selection may still be in progress. Use [BackendConnectedEvent]
/// when the client must already be playing on a backend.
/// Delivery runs on a virtual thread in session order. Editors are excluded.
public record PlayerJoinEvent(Player player) implements Event {
}

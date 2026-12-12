package dev.onyxium.proxy.api.event;

import dev.onyxium.eventbus.Event;
import dev.onyxium.proxy.api.player.Player;

/// Fired once after removing a registered game session, including a player
/// who never reached a backend. Backend switches and recovery stay in the
/// same session. Another session with the same UUID may already have joined.
/// Delivery runs on a virtual thread in session order. Editors are excluded.
public record PlayerDisconnectEvent(Player player) implements Event {
}

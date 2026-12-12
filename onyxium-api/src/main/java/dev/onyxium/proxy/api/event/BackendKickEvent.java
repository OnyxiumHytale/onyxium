package dev.onyxium.proxy.api.event;

import dev.onyxium.eventbus.Event;
import dev.onyxium.proxy.api.backend.BackendServer;
import dev.onyxium.proxy.api.message.FormattedMessage;
import dev.onyxium.proxy.api.player.Player;

/// A backend explicitly rejected or kicked a player. This notification includes
/// rejected connection attempts and excludes shutdowns and transport failures.
/// For an active session it precedes [BackendDisconnectEvent].
public record BackendKickEvent(Player player, BackendServer backend, FormattedMessage reason) implements Event {

}

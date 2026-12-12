package dev.onyxium.proxy.api.event;

import org.jetbrains.annotations.Nullable;

import dev.onyxium.eventbus.Event;
import dev.onyxium.proxy.api.backend.BackendServer;
import dev.onyxium.proxy.api.message.FormattedMessage;
import dev.onyxium.proxy.api.player.Player;

/// Posted once when an active game connection to a backend ends. Failed attempts
/// and editor connections are excluded. Delivery is asynchronous, so use the
/// backend on this event even if the player has already moved on.
public record BackendDisconnectEvent(Player player, BackendServer backend, Cause cause,
		@Nullable FormattedMessage reason) implements Event {

	public enum Cause {

		SWITCHED, LEFT_PROXY, KICKED, SHUTDOWN, CRASH, CONNECTION_LOST

	}

}

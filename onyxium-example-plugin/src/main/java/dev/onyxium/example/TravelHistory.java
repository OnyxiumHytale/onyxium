package dev.onyxium.example;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import dev.onyxium.eventbus.Subscribe;
import dev.onyxium.proxy.api.backend.BackendServer;
import dev.onyxium.proxy.api.event.BackendConnectedEvent;
import dev.onyxium.proxy.api.event.PlayerDisconnectEvent;
import dev.onyxium.proxy.api.player.Player;

/// Other plugins can declare a dependency on `example` and look up this service
/// through `proxy.services().get(TravelHistory.class)`.
public final class TravelHistory {

	// Key by session so a late disconnect cannot clear a reconnected player's history.
	private final Map<Player, BackendServer> previous = new ConcurrentHashMap<>();

	public Optional<BackendServer> previous(Player player) {
		return Optional.ofNullable(previous.get(player));
	}

	void clear() {
		previous.clear();
	}

	/// Track all successful switches, including ones initiated by other plugins.
	@Subscribe
	public void onConnected(BackendConnectedEvent event) {
		if (event.previousBackend() != null)
			previous.put(event.player(), event.previousBackend());
	}

	@Subscribe
	public void onDisconnect(PlayerDisconnectEvent event) {
		previous.remove(event.player());
	}

}

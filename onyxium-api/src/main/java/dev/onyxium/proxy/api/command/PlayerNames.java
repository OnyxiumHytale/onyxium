package dev.onyxium.proxy.api.command;

import java.util.Collection;

import dev.onyxium.proxy.api.ProxyServer;
import dev.onyxium.proxy.api.player.Player;

/// Suggests online player names. This is also the default for [Player] arguments.
public record PlayerNames(ProxyServer proxy) implements SuggestionProvider {

	@Override
	public Collection<String> suggest(CommandSource source) {
		return proxy.players().stream().map(Player::username).toList();
	}
}

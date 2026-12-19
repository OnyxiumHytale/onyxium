package dev.onyxium.proxy.api.command;

import java.util.Collection;

import dev.onyxium.proxy.api.ProxyServer;

/// Suggests the current backend IDs. The proxy registers this provider at startup.
public record BackendIds(ProxyServer proxy) implements SuggestionProvider {

	@Override
	public Collection<String> suggest(CommandSource source) {
		return proxy.backends().keySet();
	}
}

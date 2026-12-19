package dev.onyxium.proxy.api.command;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import dev.onyxium.eventbus.RegistrationScope;
import dev.onyxium.proxy.api.plugin.Plugin;

/// Shared suggestion providers for one [CommandDispatcher], keyed by the type in [Suggest].
public final class SuggestionProviders {

	private record Entry(Object owner, SuggestionProvider provider) {
	}

	private final Map<Class<? extends SuggestionProvider>, Entry> entries = new ConcurrentHashMap<>();

	SuggestionProviders() {
	}

	/// Registers a provider before its command handlers. Registrations made during
	/// plugin load or enable belong to that plugin. Duplicate types are rejected.
	public <T extends SuggestionProvider> void register(Class<T> type, T provider) {
		register(Plugin.registrationOwner(), type, provider);
	}

	/// Registers a provider until its owner is unregistered from the dispatcher.
	public <T extends SuggestionProvider> void register(Object owner, Class<T> type, T provider) {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(provider, "provider");
		var scope = RegistrationScope.of(owner);
		var entry = new Entry(owner, source -> scope.call(() -> List.copyOf(provider.suggest(source))));
		scope.publish(() -> {
			if (entries.putIfAbsent(type, entry) != null) {
				throw new IllegalArgumentException("A suggestion provider already exists for " + type.getTypeName());
			}
		});
	}

	boolean registered(Class<? extends SuggestionProvider> type) {
		return entries.containsKey(type);
	}

	Collection<String> suggest(Class<? extends SuggestionProvider> type, CommandSource source) {
		var entry = entries.get(type);
		return entry == null ? List.of() : entry.provider().suggest(source);
	}

	void unregister(Object owner) {
		entries.values().removeIf(entry -> entry.owner() == owner);
	}

}

package dev.onyxium.proxy.plugin;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import dev.onyxium.proxy.api.plugin.Plugin;
import dev.onyxium.proxy.api.service.ServiceRegistry;

final class PluginServices implements ServiceRegistry {

	private final PluginManager plugins;

	private final Map<Class<?>, Entry> entries = new ConcurrentHashMap<>();

	PluginServices(PluginManager plugins) {
		this.plugins = plugins;
	}

	@Override
	public <T> Registration register(Plugin owner, Class<T> type, T service) {
		var plugin = plugins.requireRegistered(owner);
		var entry = new Entry(owner, type, type.cast(Objects.requireNonNull(service)));
		if (!plugin.needsCleanup)
			throw new IllegalStateException("Plugin is inactive");
		if (entries.putIfAbsent(type, entry) != null)
			throw new IllegalStateException("A service is already registered for " + type.getName());
		// Disable can run between the first check and publication.
		if (!plugin.needsCleanup) {
			entry.close();
			throw new IllegalStateException("Plugin was disabled during registration");
		}
		return entry;
	}

	@Override
	public <T> Optional<T> get(Class<T> type) {
		var entry = entries.get(type);
		return entry == null ? Optional.empty() : Optional.of(type.cast(entry.service));
	}

	void unregister(Plugin owner) {
		entries.values().removeIf(entry -> entry.owner == owner);
	}

	/// Identity matters when an owner re-registers the same instance.
	private final class Entry implements Registration {

		final Plugin owner;

		final Class<?> type;

		final Object service;

		Entry(Plugin owner, Class<?> type, Object service) {
			this.owner = owner;
			this.type = type;
			this.service = service;
		}

		@Override
		public void close() {
			entries.remove(type, this);
		}

	}

}

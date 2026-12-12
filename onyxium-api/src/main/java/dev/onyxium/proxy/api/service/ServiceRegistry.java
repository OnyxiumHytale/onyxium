package dev.onyxium.proxy.api.service;

import java.util.Optional;

import dev.onyxium.proxy.api.plugin.Plugin;

/// Shares service implementations between plugins on this proxy. The provider
/// and consumer must use the same class object. Declare a plugin dependency
/// to load its API from the provider's JAR instead of bundling a second copy.
///
/// The registry supports concurrent lookups. Consumers call the returned
/// implementation directly, so providers must handle concurrent calls.
/// Closing a registration leaves existing references in consumers' hands.
public interface ServiceRegistry {

	/// Publishes a service until the handle closes or its owner is disabled.
	/// A second registration for the same type is rejected.
	<T> Registration register(Plugin owner, Class<T> type, T service);

	/// Looks up the current provider. For an optional dependency, look it up
	/// when needed because its owner can be disabled independently.
	<T> Optional<T> get(Class<T> type);

	interface Registration extends AutoCloseable {

		/// Closing an old handle cannot remove a replacement registration.
		@Override
		void close();

	}

}

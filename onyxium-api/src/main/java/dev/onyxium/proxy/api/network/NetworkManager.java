package dev.onyxium.proxy.api.network;

import java.util.Optional;

import org.jetbrains.annotations.NotNull;

public interface NetworkManager {

	@NotNull
	NetworkInfo networkInfo();

	boolean running();

	/// Returns the latest sample without waiting for any network event loop.
	/// Empty while the listener is stopped or monitoring is unavailable.
	default Optional<NetworkMetrics> metrics() {
		return Optional.empty();
	}

}

package dev.onyxium.proxy.api.backend;

import java.net.InetSocketAddress;

/// A configured destination. Two names may point to the same address.
/// This describes configuration only, without credentials or a health guarantee.
public record BackendServer(String name, InetSocketAddress address) {

	public BackendServer {
		if (name == null || name.isBlank() || address == null || address.isUnresolved() || address.getPort() == 0) {
			throw new IllegalArgumentException("Invalid backend server");
		}
	}

}

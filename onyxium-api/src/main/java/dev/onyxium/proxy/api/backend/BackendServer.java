package dev.onyxium.proxy.api.backend;

import java.net.InetSocketAddress;

/// A named destination. Two names may point to the same address.
/// This describes configuration only, without credentials or a health guarantee.
public record BackendServer(String name, InetSocketAddress address) {

	public BackendServer {
		if (name == null || !name.matches("[a-zA-Z0-9_-]{1,64}") || address == null || address.isUnresolved()
				|| address.getPort() == 0) {
			throw new IllegalArgumentException("Invalid backend server");
		}
	}

}

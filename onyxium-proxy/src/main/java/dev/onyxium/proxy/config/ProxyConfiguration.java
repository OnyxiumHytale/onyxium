package dev.onyxium.proxy.config;

import java.net.InetSocketAddress;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import eu.okaeri.configs.OkaeriConfig;
import eu.okaeri.configs.annotation.Comment;
import eu.okaeri.configs.annotation.CustomKey;
import eu.okaeri.configs.annotation.Header;
import eu.okaeri.validator.annotation.Max;
import eu.okaeri.validator.annotation.Min;
import eu.okaeri.validator.annotation.NotBlank;
import eu.okaeri.validator.annotation.NotNull;
import eu.okaeri.validator.annotation.Size;

import dev.onyxium.proxy.api.backend.BackendServer;

@Header({ "Restart to apply changes.", "Environment placeholders: ${NAME} or ${NAME:default}." })
public final class ProxyConfiguration extends OkaeriConfig {

	@NotNull
	public Listener listener = new Listener();

	@Comment({ "Hytale Server Discovery listing token. Keep private.",
			"Leave empty to disable heartbeats. The proxy must sign in with the listing owner's profile." })
	@CustomKey("discovery-token")
	@NotNull
	public String discoveryToken = "";

	@Comment("Each backend needs the Onyxium plugin")
	@Size(min = 1, max = 128)
	@NotNull
	public Map<String, Backend> backends = new LinkedHashMap<>(Map.of("lobby", new Backend()));

	@Comment({ "Try these backends in order on login (15s timeout each).",
			"Also used for recovery after backend loss, skipping the failed address." })
	@CustomKey("initial-servers")
	@Size(min = 1, max = 16)
	@NotNull
	public List<String> initialServers = List.of("lobby");

	@NotNull
	public Forwarding forwarding = new Forwarding();

	public InetSocketAddress bindAddress() {
		return new InetSocketAddress(listener.host, listener.port);
	}

	public Map<String, BackendServer> backendServers() {
		var servers = new LinkedHashMap<String, BackendServer>();
		backends.forEach((name, backend) -> servers.put(name, new BackendServer(name, backend.address())));
		return Collections.unmodifiableMap(servers);
	}

	public String password() {
		return listener.password;
	}

	@Override
	public String toString() {
		return "ProxyConfiguration[backends=" + backends.keySet() + "]";
	}

	public enum Transport {

		NIO, AUTO, EPOLL

	}

	public static final class Listener extends OkaeriConfig {

		public static final int MAX_EVENT_LOOPS = 64;

		@Comment("0.0.0.0 binds all IPv4 interfaces.")
		@NotBlank
		@NotNull
		public String host = "0.0.0.0";

		@Comment("UDP port (1-65535).")
		@Min(1)
		@Max(65535)
		@NotNull
		public Integer port = 5520;

		@Comment({ "AUTO uses epoll on Linux when available and NIO everywhere else.",
				"Set EPOLL to require it at startup, or NIO to skip it." })
		@NotNull
		public Transport transport = Transport.AUTO;

		@Comment({ "Number of UDP listeners sharing this port (1-64).",
				"0 selects up to four based on available processors. Use 1 to disable port sharing." })
		@CustomKey("event-loops")
		@Min(0)
		@Max(MAX_EVENT_LOOPS)
		@NotNull
		public Integer eventLoops = 0;

		@Comment("Leave empty to disable the password challenge.")
		@NotNull
		public String password = "";

	}

	public static final class Backend extends OkaeriConfig {

		@NotBlank
		@NotNull
		public String host = "127.0.0.1";

		@Comment("Backend UDP port (1-65535).")
		@Min(1)
		@Max(65535)
		@NotNull
		public Integer port = 5521;

		public InetSocketAddress address() {
			return new InetSocketAddress(host, port);
		}

	}

	public static final class Forwarding extends OkaeriConfig {

		@Comment({ "Generated on first run: Base64, at least 32 random bytes.",
				"Copy to ForwardingSecret in each backend's config.json. Keep private." })
		@NotBlank
		@NotNull
		public String secret = "";

	}

}

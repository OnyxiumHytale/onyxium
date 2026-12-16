package dev.onyxium.proxy.auth;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import com.nimbusds.jose.util.JSONObjectUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.onyxium.proxy.BuildInfo;
import dev.onyxium.proxy.io.packet.ProtocolVersion;

/// Advertises the proxy's public listing using its current Hytale game session.
public final class ServerDiscovery implements AutoCloseable {

	private static final Logger LOGGER = LoggerFactory.getLogger(ServerDiscovery.class);

	private static final int REJECTION_LIMIT = 6;

	private final ScheduledExecutorService timer = Executors
		.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("onyxium-discovery").factory());

	private final HttpClient client = HttpClient.newBuilder()
		.connectTimeout(Duration.ofSeconds(10))
		.followRedirects(HttpClient.Redirect.NEVER)
		.build();

	private final HytaleAuthenticationService authentication;

	private final URI endpoint;

	private final String body;

	private int consecutiveRejections;

	private boolean accepted;

	public ServerDiscovery(String token, HytaleAuthenticationService authentication) {
		this(token, authentication, URI.create("https://server-discovery.hytale.com"));
	}

	ServerDiscovery(String token, HytaleAuthenticationService authentication, URI baseUri) {
		this.authentication = authentication;
		this.endpoint = baseUri.resolve("/servers/heartbeat");
		body = JSONObjectUtils.toJSONString(Map.of("discoveryToken", token, "serverPatchline", "release",
				"serverVersion", BuildInfo.CURRENT.hytaleVersion(), "protocolVersion", ProtocolVersion.CURRENT.crc()));
	}

	/// Starts the dedicated server's heartbeat schedule once the proxy is listening.
	public void start() {
		timer.scheduleAtFixedRate(this::heartbeat, 20, 60, TimeUnit.SECONDS);
	}

	void heartbeat() {
		if (timer.isShutdown())
			return;
		try {
			var request = HttpRequest.newBuilder(endpoint)
				.timeout(Duration.ofSeconds(15))
				.header("User-Agent", BuildInfo.USER_AGENT)
				.header("Content-Type", "application/json")
				.header("Authorization", "Bearer " + authentication.sessionToken())
				.POST(HttpRequest.BodyPublishers.ofString(body))
				.build();
			var response = client.send(request, HttpResponse.BodyHandlers
				.limiting(HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8), 65536));
			handleResponse(response.statusCode(), response.body());
		}
		catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
		}
		catch (IOException | RuntimeException exception) {
			accepted = false;
			consecutiveRejections = 0;
			if (!timer.isShutdown())
				LOGGER.warn("Hytale discovery heartbeat failed ({}), retrying next minute",
						exception.getClass().getSimpleName());
		}
	}

	private void handleResponse(int status, String response) {
		if (status == 204) {
			if (!accepted)
				LOGGER.info("Hytale Server Discovery accepted the proxy heartbeat");
			accepted = true;
			consecutiveRejections = 0;
			return;
		}

		accepted = false;
		// Older discovery responses have a message but no error code.
		if (status == 404 && (response.contains("TOKEN_NOT_FOUND") || response.contains("server not found"))) {
			LOGGER.warn("Hytale Server Discovery did not recognise the discovery token");
		}
		else if (status == 403 && (response.contains("PROFILE_MISMATCH")
				|| response.contains("session token needs to be from same profile as server"))) {
			LOGGER.warn("The proxy's Hytale profile does not own the Server Discovery listing");
		}
		else {
			consecutiveRejections = 0;
			LOGGER.warn("Hytale discovery heartbeat failed (HTTP {}), retrying next minute", status);
			return;
		}

		if (++consecutiveRejections >= REJECTION_LIMIT) {
			LOGGER.warn(
					"Stopped discovery heartbeats after {} rejections. Check discovery-token and the signed-in profile, then restart the proxy",
					REJECTION_LIMIT);
			close();
		}
	}

	@Override
	public void close() {
		timer.shutdownNow();
		client.shutdownNow();
	}

}

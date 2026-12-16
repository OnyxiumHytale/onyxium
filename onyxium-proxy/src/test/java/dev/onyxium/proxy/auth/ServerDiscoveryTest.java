package dev.onyxium.proxy.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.slf4j.LoggerFactory;

import dev.onyxium.proxy.BuildInfo;
import dev.onyxium.proxy.io.packet.ProtocolVersion;

public class ServerDiscoveryTest {

	private static final String TOKEN = "private-\"listing\"";

	private final HytaleAuthenticationService authentication = mock(HytaleAuthenticationService.class);

	private final Queue<Request> requests = new ConcurrentLinkedQueue<>();

	private HttpServer server;

	private ServerDiscovery discovery;

	private volatile Response response = new Response(204, "");

	@Before
	public void setup() throws Exception {
		when(authentication.sessionToken()).thenReturn("first-session", "refreshed-session");
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/servers/heartbeat", exchange -> {
			try (exchange) {
				var headers = exchange.getRequestHeaders();
				requests.add(new Request(exchange.getRequestMethod(), headers.getFirst("Authorization"),
						headers.getFirst("Content-Type"), headers.getFirst("User-Agent"),
						new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
				var reply = response;
				var bytes = reply.body().getBytes(StandardCharsets.UTF_8);
				exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
				if (bytes.length > 0)
					exchange.getResponseBody().write(bytes);
			}
		});
		server.start();
		discovery = new ServerDiscovery(TOKEN, authentication,
				URI.create("http://127.0.0.1:" + server.getAddress().getPort()));
	}

	@After
	public void close() {
		discovery.close();
		server.stop(0);
	}

	@Test
	public void advertisesTheHytaleVersionAndWireCrcWithTheCurrentSession() throws Exception {
		discovery.heartbeat();
		discovery.heartbeat();
		var first = requests.remove();
		assertThat(first.method()).isEqualTo("POST");
		assertThat(first.authorization()).isEqualTo("Bearer first-session");
		assertThat(first.userAgent()).isEqualTo(BuildInfo.USER_AGENT);
		assertThat(first.contentType()).isEqualTo("application/json");
		var body = JSONObjectUtils.parse(first.body());
		assertThat(BuildInfo.CURRENT.hytaleVersion()).isNotIn("dev", "unknown", "");
		assertThat(body).hasSize(4)
			.containsEntry("discoveryToken", TOKEN)
			.containsEntry("serverPatchline", "release")
			.containsEntry("serverVersion", BuildInfo.CURRENT.hytaleVersion());
		assertThat(((Number) body.get("protocolVersion")).longValue()).isEqualTo(ProtocolVersion.CURRENT.crc());
		assertThat(requests.remove().authorization()).isEqualTo("Bearer refreshed-session");
	}

	@Test
	public void successAndTemporaryFailuresResetConsecutiveRejections() {
		var missing = new Response(404, "{\"errorCode\":\"TOKEN_NOT_FOUND\"}");
		for (var interruption : new Response[] { new Response(204, ""), new Response(503, "server not found"),
				new Response(403, "unavailable") }) {
			requests.clear();
			response = missing;
			for (var i = 0; i < 5; i++)
				discovery.heartbeat();
			response = interruption;
			discovery.heartbeat();
			assertThat(requests).hasSize(6);
		}
		discovery.heartbeat();
		assertThat(requests).hasSize(7);
	}

	@Test
	public void stopsAfterSixConsecutiveListingRejectionsIncludingLegacyMessages() {
		response = new Response(404, "server not found");
		discovery.heartbeat();
		response = new Response(403, "session token needs to be from same profile as server");
		discovery.heartbeat();
		response = new Response(404, "{\"errorCode\":\"TOKEN_NOT_FOUND\"}");
		discovery.heartbeat();
		response = new Response(403, "{\"errorCode\":\"PROFILE_MISMATCH\"}");
		for (var i = 0; i < 3; i++)
			discovery.heartbeat();
		assertThat(requests).hasSize(6);
		discovery.heartbeat();
		assertThat(requests).hasSize(6);
	}

	@Test
	public void retriesAfterSessionFailureAndKeepsSecretsOutOfLogs() {
		when(authentication.sessionToken()).thenThrow(new AuthenticationException("private-error"))
			.thenReturn("secret-session");
		var logger = (Logger) LoggerFactory.getLogger(ServerDiscovery.class);
		var output = new ListAppender<ILoggingEvent>();
		output.start();
		logger.addAppender(output);
		try {
			discovery.heartbeat();
			response = new Response(500, "private-response");
			discovery.heartbeat();
			assertThat(requests).hasSize(1);
			assertThat(output.list).hasSize(2).allSatisfy(event -> {
				assertThat(event.getFormattedMessage()).doesNotContain("private-", "secret-session");
				assertThat(event.getThrowableProxy()).isNull();
			});
		}
		finally {
			logger.detachAppender(output);
			output.stop();
		}
	}

	@Test
	public void shutdownPreventsFurtherHeartbeats() {
		discovery.start();
		discovery.close();
		discovery.heartbeat();
		assertThat(requests).isEmpty();
	}

	private record Request(String method, String authorization, String contentType, String userAgent, String body) {
	}

	private record Response(int status, String body) {
	}

}

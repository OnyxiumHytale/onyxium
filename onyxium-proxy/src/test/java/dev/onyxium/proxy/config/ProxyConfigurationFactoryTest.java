package dev.onyxium.proxy.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;

import eu.okaeri.configs.exception.OkaeriException;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ProxyConfigurationFactoryTest {

	private static final String SECRET = Base64.getEncoder().encodeToString(new byte[32]);

	@Rule
	public final TemporaryFolder temporary = new TemporaryFolder();

	@Test
	public void createsCommentedDefaultsOnceWithoutAuthenticationSettings() throws Exception {
		var path = path();
		var config = ProxyConfigurationFactory.load(path);
		var content = Files.readString(path);
		assertEquals(5520, config.bindAddress().getPort());
		assertEquals("", config.discoveryToken);
		assertTrue(content.contains("discovery-token:"));
		assertTrue(content.contains("event-loops: 0"));
		assertEquals(ProxyConfiguration.Transport.AUTO, config.listener.transport);
		assertEquals(5521, config.backends.get("lobby").address().getPort());
		assertEquals(List.of("lobby"), config.initialServers);
		assertTrue(content.contains("# Copy to ForwardingSecret"));
		assertFalse(content.contains("session-token:"));
		assertFalse(content.contains("identity-token:"));
		assertFalse(content.contains("audience:"));
		ProxyConfigurationFactory.load(path);
		assertEquals(content, Files.readString(path));
		Files.writeString(path, "listener:\n  port: 5520\n");
		assertThrows(IllegalArgumentException.class, () -> ProxyConfigurationFactory.load(path));
		assertEquals("listener:\n  port: 5520\n", Files.readString(path));
	}

	@Test
	public void fillsInMissingDefaultsAndPreservesPlaceholdersAndNamedBackends() throws Exception {
		var path = path();
		var content = """
				listener:
				  port: '${onyxium.test.port:5522}'
				  transport: nio
				  event-loops: 8
				  password: 'a # password: ${onyxium.test.password}'
				discovery-token: '${onyxium.test.discovery}'
				backends:
				  lobby:
				    host: 127.0.0.1
				    port: 5521
				  survival:
				    host: 127.0.0.1
				    port: 5523
				initial-servers: [survival, lobby]
				forwarding:
				  secret: '${onyxium.test.secret}'
				""";
		Files.writeString(path, content);
		System.setProperty("onyxium.test.secret", SECRET);
		System.setProperty("onyxium.test.password", "private-password");
		System.setProperty("onyxium.test.discovery", "private-listing-token");
		try {
			var config = ProxyConfigurationFactory.load(path);
			assertEquals(5522, config.bindAddress().getPort());
			assertEquals(8, config.listener.eventLoops.intValue());
			assertEquals(ProxyConfiguration.Transport.NIO, config.listener.transport);
			assertEquals(2, config.backends.size());
			assertEquals(5523, config.backends.get("survival").address().getPort());
			assertEquals(List.of("survival", "lobby"), config.initialServers);
			assertEquals("a # password: private-password", config.password());
			assertEquals("private-listing-token", config.discoveryToken);
			assertFalse(config.toString().contains("private-listing-token"));
			assertFalse(config.toString().contains("private-password"));
			var saved = Files.readString(path);
			assertTrue(saved.contains("host: 0.0.0.0"));
			assertTrue(saved.contains("${onyxium.test.port:5522}"));
			assertTrue(saved.contains("${onyxium.test.password}"));
			assertTrue(saved.contains("${onyxium.test.secret}"));
			assertTrue(saved.contains("${onyxium.test.discovery}"));
			assertFalse(saved.contains("private-listing-token"));
			assertFalse(saved.contains("private-password"));
			assertFalse(saved.contains(SECRET));
			var reloaded = ProxyConfigurationFactory.load(path);
			assertEquals(config.listener.transport, reloaded.listener.transport);
			assertEquals(config.listener.eventLoops, reloaded.listener.eventLoops);
			assertEquals(config.backendServers(), reloaded.backendServers());
			assertEquals(config.initialServers, reloaded.initialServers);
			System.setProperty("onyxium.test.port", "65536");
			assertThrows(OkaeriException.class, () -> ProxyConfigurationFactory.load(path));
			assertEquals(saved, Files.readString(path));
		}
		finally {
			System.clearProperty("onyxium.test.secret");
			System.clearProperty("onyxium.test.password");
			System.clearProperty("onyxium.test.discovery");
			System.clearProperty("onyxium.test.port");
		}
	}

	@Test
	public void resolvesRealEnvironmentValuesAndEscapedPlaceholders() throws Exception {
		var path = path();
		Files.writeString(path, "listener:\n  password: '${PATH}'\nforwarding:\n  secret: '" + SECRET + "'\n");
		assertEquals(System.getenv("PATH"), ProxyConfigurationFactory.load(path).password());
		Files.writeString(path, "listener:\n  password: '$${LITERAL}'\nforwarding:\n  secret: '" + SECRET + "'\n");
		assertEquals("${LITERAL}", ProxyConfigurationFactory.load(path).password());
	}

	@Test
	public void rejectsInvalidSettingsIncludingNestedBackendConstraints() throws Exception {
		var invalid = List.of("listener: {port: 0}", "listener: {port: 65536}", "listener: {host: '  '}",
				"listener: {transport: invalid}", "listener: {transport: null}", "listener: {event-loops: -1}",
				"listener: {event-loops: 65}", "listener: {event-loops: null}", "listener: null",
				"listener: {password: null}", "discovery-token: null", "backends: {}", "backends: {lobby: {port: -1}}",
				"backends: {lobby: {host: ''}}", "backends: {lobby: null}", "initial-servers: []",
				"initial-servers: [missing]", "initial-servers: [lobby, lobby]", "initial-servers: [null]",
				"listener: {port: '${ONYXIUM_TEST_UNDEFINED}'}");
		for (var settings : invalid) {
			var path = path();
			var content = settings + "\nforwarding:\n  secret: '" + SECRET + "'\n";
			Files.writeString(path, content);
			var exception = assertThrows(settings, RuntimeException.class, () -> ProxyConfigurationFactory.load(path));
			assertTrue(settings, exception instanceof OkaeriException || exception instanceof IllegalArgumentException);
			assertEquals(content, Files.readString(path));
		}
	}

	@Test
	public void rejectsMalformedYamlAndSecretsWithoutRewritingFile() throws Exception {
		for (var content : List.of("listener: [\nsecret-value", "!!java.net.URL ['https://example.com']",
				"[not, a, mapping]", "forwarding: {secret: secret-value}")) {
			var path = path();
			Files.writeString(path, content);
			var exception = assertThrows(RuntimeException.class, () -> ProxyConfigurationFactory.load(path));
			assertTrue(exception instanceof OkaeriException || exception instanceof IllegalArgumentException);
			assertEquals(content, Files.readString(path));
		}
	}

	private Path path() throws Exception {
		return temporary.newFolder().toPath().resolve("onyxium.yml");
	}

}

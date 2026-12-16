package dev.onyxium.proxy;

import ch.qos.logback.classic.LoggerContext;
import eu.okaeri.configs.exception.OkaeriException;
import module java.base;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import dev.onyxium.proxy.auth.AuthConfiguration;
import dev.onyxium.proxy.auth.AuthenticationException;
import dev.onyxium.proxy.auth.HytaleDeviceLogin;
import dev.onyxium.proxy.config.ProxyConfigurationFactory;
import dev.onyxium.proxy.io.NettyNetworkManager;
import dev.onyxium.proxy.lifecycle.LifecycleException;

@Command(name = "onyxium-proxy", description = "Start the Onyxium Hytale proxy.", mixinStandardHelpOptions = true,
	versionProvider = BuildInfo.class)
public final class AppBootstrap implements Callable<Integer> {

	private static final Logger LOGGER = LoggerFactory.getLogger(AppBootstrap.class);

	private static final Logger PROMPT = LoggerFactory.getLogger(AppBootstrap.class.getName() + ".prompt");

	private volatile OnyxiumProxy proxy;

	Path configurationPath = Path.of("onyxium.yml");

	@Option(names = { "-c", "--config" }, paramLabel = "<path>", description = "Configuration file (default: onyxium.yml).")
	void configurationPath(String value) {
		if (value.isBlank())
			throw new IllegalArgumentException("Configuration path must not be blank");
		configurationPath = Path.of(value);
	}

	BufferedReader input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));

	void main(String... args) {
		Runtime.getRuntime().addShutdownHook(new Thread(this::shutdown, "onyxium-shutdown"));
		var exitCode = commandLine().execute(args);
		if (exitCode != 0)
			System.exit(exitCode);
	}

	private void shutdown() {
		try {
			if (proxy != null)
				proxy.shutdown();
		}
		finally {
			// Plugins can still log while disabling. Drain the file queue after they finish.
			if (LoggerFactory.getILoggerFactory() instanceof LoggerContext context)
				context.stop();
		}
	}

	CommandLine commandLine() {
		return new CommandLine(this);
	}

	@Override
	public Integer call() {
		LOGGER.info("Loading {}", BuildInfo.CURRENT.display());
		try {
			var path = configurationPath.toAbsolutePath().normalize();
			var configuration = ProxyConfigurationFactory.load(path);

			LOGGER.info("Loaded configuration from {}", path);

			var credentials = authenticate(path);

			proxy = new OnyxiumProxy(new NettyNetworkManager(configuration, credentials));

			LOGGER.info("Hytale authentication completed");

			proxy.start();

			Thread.ofVirtual().name("onyxium-console").start(() -> proxy.console().read(input));
		}
		catch (OkaeriException exception) {
			LOGGER.error(
				"Could not load proxy configuration, check YAML types, validation constraints and environment placeholders");
			return 1;
		}

		catch (IllegalArgumentException | AuthenticationException | LifecycleException exception) {
			LOGGER.error("{}", exception.getMessage());
			return 1;
		}

		return 0;
	}

	private AuthConfiguration authenticate(Path configurationPath) {
		try (var login = new HytaleDeviceLogin(configurationPath.resolveSibling("onyxium-auth.json"))) {
			return login.login(prompt -> PROMPT.info(
					"Log in to Hytale at {}?user_code={} (expires in {} seconds)",
					prompt.verificationUri(), URLEncoder.encode(prompt.userCode(), StandardCharsets.UTF_8),
					prompt.expiresIn()), this::selectProfile);
		}
	}

	UUID selectProfile(List<HytaleDeviceLogin.GameProfile> profiles) {
		for (var i = 0; i < profiles.size(); i++) {
			PROMPT.info("[{}] {} ({})", i + 1, profiles.get(i).username(), profiles.get(i).uuid());
		}

		while (true) {
			PROMPT.info("Enter the number of the Hytale profile to use:");
			try {
				var line = input.readLine();
				if (line == null)
					throw new AuthenticationException(
							"Profile selection requires console input; restart with stdin available");
				var selected = Integer.parseInt(line.trim());
				if (selected >= 1 && selected <= profiles.size())
					return profiles.get(selected - 1).uuid();
			}
			catch (NumberFormatException exception) {
				PROMPT.warn("Enter a profile number from the list");
			}
			catch (IOException exception) {
				throw new AuthenticationException("Could not read profile selection from the console");
			}
		}
	}

}

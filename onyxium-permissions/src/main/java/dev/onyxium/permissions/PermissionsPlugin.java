package dev.onyxium.permissions;

import eu.okaeri.configs.ConfigManager;
import eu.okaeri.configs.OkaeriConfig;
import eu.okaeri.configs.annotation.Comment;
import eu.okaeri.configs.yaml.snakeyaml.YamlSnakeYamlConfigurer;
import eu.okaeri.validator.OkaeriValidator;
import eu.okaeri.validator.annotation.NotNull;
import module java.base;

import dev.onyxium.proxy.api.ProxyServer;
import dev.onyxium.proxy.api.command.Command;
import dev.onyxium.proxy.api.command.ConsoleSource;
import dev.onyxium.proxy.api.permission.PermissionProvider;
import dev.onyxium.proxy.api.player.Player;
import dev.onyxium.proxy.api.plugin.Plugin;

/// Grants are managed from the proxy console. Names resolve to online players,
/// but permissions follow the verified UUID across reconnects and name changes.
public final class PermissionsPlugin extends Plugin implements PermissionProvider {

	private PermissionsConfig config;

	private volatile Map<UUID, Set<String>> grants = Map.of();

	public PermissionsPlugin(ProxyServer proxy) {
		super(proxy);
	}

	@Override
	public void enable() {
		var validator = OkaeriValidator.of();
		config = ConfigManager.create(PermissionsConfig.class, it -> it.configure(options -> {
			options.configurer(new YamlSnakeYamlConfigurer());
			options.bindFile(dataDirectory().resolve("permissions.yml"));
			options.validator(entity -> validator.validate(entity).isEmpty());
		}));
		config.saveDefaults();
		config.load();
		grants = Map.copyOf(config.players);

		proxyServer().permissionService().register(this, this);
		proxyServer().commandDispatcher().registerHandler(this, this);
		logger().info("Grant permissions from the proxy console with perms grant <player> <permission>");
	}

	@Override
	public boolean hasPermission(UUID player, String permission) {
		var nodes = grants.getOrDefault(player, Set.of());
		return nodes.contains("*") || nodes.contains(permission);
	}

	@Command(name = "perms grant")
	public void grant(ConsoleSource console, Player player, String permission) {
		update(console, player, permission, true);
	}

	@Command(name = "perms revoke")
	public void revoke(ConsoleSource console, Player player, String permission) {
		update(console, player, permission, false);
	}

	@Command(name = "perms list")
	public void list(ConsoleSource console, Player player) {
		var nodes = grants.getOrDefault(player.uuid(), Set.of());
		console.sendMessage(player.username() + " permissions: " + (nodes.isEmpty() ? "none" : String.join(", ", nodes)));
	}

	/// The console is the only writer. Publish a new snapshot after saving so player
	/// commands can check permissions concurrently without reading the YAML file.
	private void update(ConsoleSource console, Player player, String permission, boolean grant) {
		if (permission.isBlank()) {
			console.sendMessage("Specify a permission or *.");
			return;
		}
		var id = player.uuid();
		var nodes = new LinkedHashSet<>(grants.getOrDefault(id, Set.of()));
		var changed = grant ? nodes.add(permission) : nodes.remove(permission);
		if (changed) {
			config.players = new LinkedHashMap<>(grants);
			if (nodes.isEmpty()) {
				config.players.remove(id);
			}
			else {
				config.players.put(id, nodes);
			}
			config.save();
			grants = Map.copyOf(config.players);
		}
		list(console, player);
	}

	public static final class PermissionsConfig extends OkaeriConfig {

		@Comment("Exact proxy permissions by player UUID. '*' grants every player permission.")
		@NotNull
		public Map<UUID, Set<String>> players = new LinkedHashMap<>();

	}
}

package dev.onyxium.example;

import java.time.Duration;

import dev.onyxium.eventbus.Subscribe;
import dev.onyxium.proxy.api.ProxyServer;
import dev.onyxium.proxy.api.command.Command;
import dev.onyxium.proxy.api.command.CommandSource;
import dev.onyxium.proxy.api.event.BackendPreConnectEvent;
import dev.onyxium.proxy.api.message.FormattedMessage;
import dev.onyxium.proxy.api.player.Player;
import dev.onyxium.proxy.api.plugin.Plugin;
import dev.onyxium.proxy.api.ui.CustomHud;

/// Lists servers, remembers each player's previous server and shows the
/// destination during a switch. Both travel commands use the same permission
/// as `/onyxium server`.
public final class ExamplePlugin extends Plugin {

	private static final String SWITCH_PERMISSION = "onyxium.server";

	private static final CustomHud TRANSITION = CustomHud.fromFile("Onyxium/Example/Transition.ui", 1000);

	private TravelHistory history;

	public ExamplePlugin(ProxyServer proxyServer) {
		super(proxyServer);
	}

	@Override
	public void enable() {
		history = new TravelHistory();
		registerListener(this);
		registerListener(history);
		registerService(TravelHistory.class, history);
		registerCommands(this);
	}

	/// The proxy removes registrations and cancels scheduled tasks. The loaded
	/// plugin instance survives disable, so release its player references too.
	@Override
	public void disable() {
		if (history != null)
			history.clear();
	}

	@Subscribe
	public void onPreConnect(BackendPreConnectEvent event) {
		if (event.previousBackend() == null || event.transitionHud() != null)
			return;
		event.setTransitionHud(TRANSITION.set("#Destination.Text", event.backend().name()));
	}

	@Command(name = "example", description = "List servers and their player counts")
	public void servers(CommandSource source) {
		var proxy = proxyServer();
		var current = source instanceof Player player ? player.currentBackend().orElse(null) : null;
		var servers = proxy.backends();
		if (servers.isEmpty()) {
			source.sendMessage("No servers are registered.");
			return;
		}

		var message = FormattedMessage.builder().append(title -> title.text("Servers").bold());
		for (var server : servers.values()) {
			var count = proxy.playerCount(server);
			var here = server.equals(current);
			message.append(line -> line.text("\n" + server.name()).color(here ? "#78DFAB" : "#8CC8FF"))
				.append(" - " + count + (count == 1 ? " player" : " players") + (here ? " (here)" : ""));
		}
		if (source instanceof Player && source.hasPermission(SWITCH_PERMISSION))
			message.append("\n/example join <server>\n/example back");
		source.sendMessage(message.build());
	}

	@Command(name = "example join", permission = SWITCH_PERMISSION, description = "Join a named server")
	public void join(Player player, String server) {
		travel(player, server);
	}

	@Command(name = "example back", permission = SWITCH_PERMISSION, description = "Return to your previous server")
	public void back(Player player) {
		var previous = history.previous(player);
		if (previous.isEmpty()) {
			player.sendMessage("You haven't switched servers yet.");
			return;
		}
		var server = previous.get();
		// A plugin may have reused the same name for a different destination.
		if (!server.equals(proxyServer().backends().get(server.name()))) {
			player.sendMessage("Your previous server is no longer registered.");
			return;
		}
		travel(player, server.name());
	}

	/// Switching is silent. Only show progress when the connection takes a while.
	private void travel(Player player, String server) {
		var progress = scheduler().delay(Duration.ofSeconds(2),
				() -> player.sendMessage("Still connecting to " + server + "..."));
		player.switchBackend(server).thenAccept(response -> {
			progress.cancel();
			switch (response.result()) {
				case CONNECTED -> player.sendMessage("Connected to " + server + ".");
				case ALREADY_CONNECTED -> player.sendMessage("You're already there.");
				case UNKNOWN_BACKEND -> player.sendMessage("Unknown server. Use /example to see the list.");
				case NOT_READY, IN_PROGRESS -> player.sendMessage("Wait for your current connection to finish.");
				case CANCELLED, FAILED -> player.sendMessage(response.reason() != null ? response.reason()
						: FormattedMessage.text("Could not connect to " + server + "."));
				case DISCONNECTED -> {
				}
			}
		});
	}

}

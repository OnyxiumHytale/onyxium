package dev.onyxium.proxy.command;

import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

import dev.onyxium.proxy.api.ProxyServer;
import dev.onyxium.proxy.api.command.BackendIds;
import dev.onyxium.proxy.api.command.Command;
import dev.onyxium.proxy.api.command.CommandSource;
import dev.onyxium.proxy.api.command.ConsoleSource;
import dev.onyxium.proxy.api.command.Greedy;
import dev.onyxium.proxy.api.command.PlayerNames;
import dev.onyxium.proxy.api.command.Suggest;
import dev.onyxium.proxy.api.message.FormattedMessage;
import dev.onyxium.proxy.api.player.Player;

public final class ProxyCommands {

	ProxyServer proxy;

	public ProxyCommands(ProxyServer proxy) {
		this.proxy = proxy;
	}

	@Command(name = "onyxium", permission = "onyxium.status", aliases = { "proxy" }, description = "Show proxy status.")
	public void status(CommandSource source) {
		source.sendMessage("Onyxium proxy: %d player(s) connected.".formatted(proxy.players().size()));
	}

	@Command(name = "onyxium metrics", description = "Show network and asset worker load.")
	public void metrics(ConsoleSource source) {
		proxy.networkManager().metrics().ifPresentOrElse(sample -> {
			var assets = sample.assets();
			source.sendMessage(String.format(Locale.ROOT,
					"Event loop delay %.2f ms (peak %.2f ms), %d pending tasks. Asset jobs %d active, %d queued, %d rejected.",
					sample.delayMillis(), sample.peakDelayMillis(), sample.pendingTasks(), assets.active(),
					assets.queued(), assets.rejected()));
			var index = 1;
			for (var loop : sample.loops()) {
				source.sendMessage(String.format(Locale.ROOT,
						"Loop %d, %d connections, delay %.2f ms (peak %.2f ms), %d pending tasks.", index++,
						loop.connections(), loop.delayMillis(), loop.peakDelayMillis(), loop.pendingTasks()));
			}
		}, () -> source.sendMessage("Network metrics are unavailable."));
	}

	@Command(name = "onyxium players", permission = "onyxium.players",
			description = "List players connected to the proxy.")
	public void players(CommandSource source) {
		var players = proxy.players();
		var names = players.stream()
			.map(Player::username)
			.sorted(String.CASE_INSENSITIVE_ORDER)
			.collect(Collectors.joining(", "));

		source.sendMessage("Online players (%d): %s".formatted(players.size(), names.isEmpty() ? "none" : names));
	}

	@Command(name = "onyxium server", permission = "onyxium.server", description = "Switch to a configured backend.")
	public void server(Player player, @Suggest(BackendIds.class) String id) {
		player.switchBackend(id, () -> player.sendMessage("Connecting to " + id + "..."), (result, reason) -> {
			switch (result) {
				case CONNECTED -> player.sendMessage("Connected to " + id + ".");
				case CANCELLED -> player.sendMessage(reason);
				case FAILED -> {
					var message = "Could not switch to " + id + ".";
					player.sendMessage(reason == null ? message : message + " " + reason.plainText());
				}
				case UNKNOWN_BACKEND ->
					player.sendMessage("Unknown server. Servers: " + String.join(", ", proxy.backends().keySet()));
				case ALREADY_CONNECTED -> player.currentBackend()
					.ifPresent(backend -> player.sendMessage("You are already on " + backend.name() + "."));
				case NOT_READY, IN_PROGRESS -> player.sendMessage("A server connection is already in progress.");
			}
		});
	}

	@Command(name = "onyxium stop", permission = "onyxium.stop", description = "Shuts down the proxy")
	public void stop(ConsoleSource source) {
		source.sendMessage("Stopping proxy...");
		proxy.shutdown();
	}

	@Command(name = "onyxium kick", permission = "onyxium.kick", description = "Kicks the target player from the proxy")
	public void kick(CommandSource source, @Suggest(PlayerNames.class) String target, @Greedy Optional<String> reason) {
		var player = proxy.player(target);
		if (player.isEmpty()) {
			source.sendMessage("This player is not online.");
			return;
		}

		player.get()
			.disconnect(FormattedMessage.builder()
				.text("You have been kicked: ")
				.color("#777777")
				.append(reason.orElse("No reason provided."))
				.color("#fff154")
				.build());
	}

}

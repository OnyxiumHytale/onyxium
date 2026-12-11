package dev.onyxium.backend;

import java.nio.file.Files;
import java.util.concurrent.CompletableFuture;

import com.hypixel.hytale.server.core.io.adapter.PacketAdapters;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.util.Config;

import dev.onyxium.forwarding.ForwardingToken;

public class BackendPlugin extends JavaPlugin {

	private final Config<BackendPluginConfiguration> configuration = withConfig(BackendPluginConfiguration.CODEC);

	private ForwardingToken tokens;

	private ForwardingFilter filter;

	public BackendPlugin(JavaPluginInit init) {
		super(init);
	}

	/// Complete preload even on failure so setup still installs a rejecting filter.
	/// Only write defaults for a missing file, preserving malformed files for repair.
	@Override
	public CompletableFuture<Void> preLoad() {
		var path = getDataDirectory().resolve("config.json");
		return super.preLoad()
			.thenCompose(
					ignored -> Files.notExists(path) ? configuration.save() : CompletableFuture.completedFuture(null))
			.thenRun(() -> {
				tokens = configuration.get().forwardingTokens();
				getLogger().atInfo().log("Onyxium forwarding configured from %s", path);
			})
			.exceptionally(failure -> {
				tokens = null;
				getLogger().atSevere()
					.log("Cannot configure forwarding from %s. Check the file and ForwardingSecret. Backend connections will be rejected.",
							path);
				return null;
			});
	}

	@Override
	protected void setup() {
		filter = new ForwardingFilter(tokens);
		PacketAdapters.registerInbound(filter);
	}

	@Override
	protected void shutdown() {
		if (filter != null) {
			PacketAdapters.deregisterInbound(filter);
			filter = null;
		}
	}

}

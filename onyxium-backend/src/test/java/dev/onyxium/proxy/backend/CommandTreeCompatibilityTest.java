package dev.onyxium.proxy.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.foreign.MemorySegment;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;

import com.github.luben.zstd.Zstd;
import com.hypixel.hytale.protocol.packets.interface_.ArgValuesRequest;
import com.hypixel.hytale.protocol.packets.interface_.ArgValuesResponse;
import com.hypixel.hytale.protocol.packets.interface_.CommandOptionalArgEntry;
import com.hypixel.hytale.protocol.packets.interface_.CommandSuggestionOverride;
import com.hypixel.hytale.protocol.packets.interface_.CommandTreeEntry;
import com.hypixel.hytale.protocol.packets.interface_.CommandTreeSync;
import io.netty.buffer.Unpooled;
import org.junit.Test;

import dev.onyxium.proxy.api.ProxyServer;
import dev.onyxium.proxy.api.command.BackendIds;
import dev.onyxium.proxy.api.command.Command;
import dev.onyxium.proxy.api.command.CommandDispatcher;
import dev.onyxium.proxy.api.command.CommandSource;
import dev.onyxium.proxy.api.command.PlayerNames;
import dev.onyxium.proxy.api.player.Player;
import dev.onyxium.proxy.command.ProxyCommands;

public class CommandTreeCompatibilityTest {

	private CommandTreeCodec tree;

	private final HashMap<String, Integer> backends = new HashMap<>();

	private final ArrayList<Player> players = new ArrayList<>();

	private final CommandDispatcher dispatcher = new CommandDispatcher();

	private final ProxyServer proxy = (ProxyServer) Proxy.newProxyInstance(ProxyServer.class.getClassLoader(),
			new Class<?>[] { ProxyServer.class }, (_, method, _) -> switch (method.getName()) {
				case "commandDispatcher" -> dispatcher;
				case "backends" -> backends;
				case "players" -> players;
				default -> throw new AssertionError(method);
			});

	@Command(name = "travel mode", aliases = "m", description = "Change travel mode")
	public void mode(CommandSource source, boolean enabled) {
		throw new AssertionError();
	}

	@Test
	public void mergesNativeEntriesAndFiltersByPlayerAccess() {
		backends.put("lobby", 1);
		backends.put("arena", 2);
		var providers = dispatcher.suggestionProviders();
		providers.register(BackendIds.class, new BackendIds(proxy));
		providers.register(PlayerNames.class, new PlayerNames(proxy));
		dispatcher.registerHandler(new ProxyCommands(proxy));
		dispatcher.registerHandler(this);
		var backend = new CommandTreeEntry();
		backend.name = "world";
		backend.aliases = new String[] { "w", "PROXY" };
		backend.description = "World 🌍";
		backend.optionalArgs = new CommandOptionalArgEntry[] {
				new CommandOptionalArgEntry("--all", "", null, "Every world") };
		var shadowed = new CommandTreeEntry();
		shadowed.name = "onyxium";
		shadowed.suggestionOverrides = new CommandSuggestionOverride[] {
				new CommandSuggestionOverride(0, 1, "Player") };
		var entries = merge(new CommandTreeEntry[] { backend, shadowed }, true);
		assertThat(entries).extracting(entry -> entry.name).containsExactly("world", "onyxium", "travel");
		backend.aliases = new String[] { "w" };
		assertThat(entries[0]).isEqualTo(backend);
		assertThat(entries[1].aliases).containsExactly("proxy");
		assertThat(entries[1].subcommands).extracting(entry -> entry.name).containsExactly("kick", "server");
		var kick = entries[1].subcommands[0];
		var target = kick.requiredArgs[0].argTypeId;
		assertThat(answer(target, "").values).isEmpty();
		players.add((Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] { Player.class },
				(_, method, _) -> {
					if (method.getName().equals("username")) {
						return "Oskar";
					}
					throw new AssertionError(method);
				}));
		assertThat(answer(target, "os").values).containsExactly("Oskar");
		assertThat(kick.requiredArgs[1].argTypeId).isNull();
		var server = entries[1].subcommands[1];
		assertThat(server.usageText).isEqualTo("/onyxium server <id>");
		var id = server.requiredArgs[0].argTypeId;
		assertThat(answer(id, "").values).containsExactly("arena", "lobby");
		backends.put("lounge", 3);
		assertThat(answer(id, "LO").values).containsExactly("lobby", "lounge");
		assertThat(answer("backend", "")).isNull();
		var mode = entries[2].subcommands[0];
		assertThat(mode.aliases).containsExactly("m");
		assertThat(mode.description).isEqualTo("Change travel mode");
		assertThat(answer(mode.requiredArgs[0].argTypeId, "").values).containsExactly("false", "true");
		assertThat(merge(new CommandTreeEntry[] { shadowed }, false)).extracting(entry -> entry.name)
			.containsExactly("travel");
		assertThat(answer(id, "")).isNull();
	}

	@Test
	public void handlesEmptyAndAbsentBackendTrees() {
		dispatcher.registerHandler(this);
		assertThat(merge(null, false)).hasSize(1);

		assertThat(merge(new CommandTreeEntry[0], false)).hasSize(1);
	}

	private ArgValuesResponse answer(String id, String partial) {
		var request = new ArgValuesRequest(id, partial);
		assertThat(request.getId()).isEqualTo(CommandTreeCodec.REQUEST);
		var bytes = new byte[request.computeSize()];
		request.serialize(MemorySegment.ofArray(bytes), 0);
		var input = Unpooled.wrappedBuffer(bytes);
		try {
			var provider = tree.request(input);
			if (provider == null) {
				return null;
			}
			var response = provider.get();
			assertThat(response.id()).isEqualTo(ArgValuesResponse.PACKET_ID);
			var result = ArgValuesResponse.toObject(MemorySegment.ofArray(response.bytes()).asSlice(8));
			assertThat(result.argTypeId).isEqualTo(id);
			assertThat(result.isComplete).isEqualTo(partial.isEmpty());
			assertThat(result.continuations).hasSize(result.values.length);
			return result;
		}
		finally {
			input.release();
		}
	}

	private CommandTreeEntry[] merge(CommandTreeEntry[] commands, boolean permitted) {
		var player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[] { Player.class },
				(_, method, args) -> {
					if (method.getName().equals("hasPermission")) {
						return permitted && (args[0].equals("onyxium.server") || args[0].equals("onyxium.kick"));
					}
					throw new AssertionError(method);
				});
		var nativePacket = new CommandTreeSync(commands);
		var data = new byte[nativePacket.computeSize()];
		nativePacket.serialize(MemorySegment.ofArray(data), 0);
		var frame = SwitchSetup.frame(nativePacket.getId(), Zstd.compress(data));
		tree = CommandTreeCodec.merge(frame, proxy, player);
		var merged = tree.packet();
		assertThat(merged.id()).isEqualTo(nativePacket.getId());
		var bytes = BackendAssets.decompress(merged);
		var decoded = CommandTreeSync.toObject(MemorySegment.ofArray(bytes));
		assertThat(decoded.computeSize()).isEqualTo(bytes.length);
		return decoded.commands;
	}

}

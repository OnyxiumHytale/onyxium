package dev.onyxium.proxy.io.packet.handler;

import io.netty.handler.codec.quic.QuicStreamChannel;
import io.netty.util.concurrent.Future;
import module java.base;

import dev.onyxium.proxy.api.command.CommandDispatcher;
import dev.onyxium.proxy.io.connection.HytaleProtocolConnection;
import dev.onyxium.proxy.io.packet.Packet;
import dev.onyxium.proxy.io.packet.chat.ChatMessage;
import dev.onyxium.proxy.player.ProxyPlayer;

public class ForwardingPacketHandler extends GenericPacketHandler {

	private static final int MAX_PENDING_COMMANDS = 32;

	private final Queue<String> pendingCommands = new ArrayDeque<>();

	ProxyPlayer player;

	CommandDispatcher commands;

	QuicStreamChannel game;

	Consumer<String> onFailure;

	public ForwardingPacketHandler(ProxyPlayer player, CommandDispatcher commands, QuicStreamChannel game,
			Consumer<String> onFailure) {
		super(player.connection());
		this.player = player;
		this.commands = commands;
		this.game = game;
		this.onFailure = onFailure;
	}

	@Override
	protected void handle(Packet forwarded) {
		if (forwarded instanceof ChatMessage chat && isCommand(chat.message()) && commands.hasCommand(chat.message())) {
			if (pendingCommands.size() >= MAX_PENDING_COMMANDS) {
				player.sendMessage("Too many pending commands.");
				return;
			}
			pendingCommands.add(chat.message());
			if (pendingCommands.size() == 1) {
				dispatchNext();
			}
			return;
		}

		game.writeAndFlush(forwarded).addListener(this::writeComplete);
		((HytaleProtocolConnection) connection).readEnabled(game.isWritable());
	}

	/// Only queue proxy commands. A slow plugin must not stall gameplay or other players.
	private void dispatchNext() {
		var command = pendingCommands.element();
		connection.runPlugin(() -> commands.dispatch(player, command), () -> {
			pendingCommands.remove();
			if (!pendingCommands.isEmpty()) {
				dispatchNext();
			}
		});
	}

	static boolean isCommand(String message) {
		return message != null && message.startsWith("/");
	}

	void writeComplete(Future<? super Void> result) {
		if (!result.isSuccess()) {
			onFailure.accept("Backend write failed.");
		}
	}

}

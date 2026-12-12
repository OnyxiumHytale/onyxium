package dev.onyxium.proxy.io.packet.handler;

import module java.base;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.onyxium.proxy.api.ProxyServer;
import dev.onyxium.proxy.api.event.PlayerChatEvent;
import dev.onyxium.proxy.io.packet.Packet;
import dev.onyxium.proxy.io.packet.chat.ChatMessage;
import dev.onyxium.proxy.player.ProxyPlayer;

public final class ForwardingPacketHandler extends GenericPacketHandler {

	private static final Logger LOGGER = LoggerFactory.getLogger(ForwardingPacketHandler.class);
	private static final int MAX_PENDING = 32;

	private final Queue<Input> pending = new ArrayDeque<>();
	private final ProxyPlayer player;
	private final ProxyServer proxy;
	private final Consumer<Packet> forward;

	public ForwardingPacketHandler(ProxyPlayer player, ProxyServer proxy, Consumer<Packet> forward) {
		super(player.connection());
		this.player = player;
		this.proxy = proxy;
		this.forward = forward;
	}

	@Override
	protected void handle(Packet packet) {
		if (!(packet instanceof ChatMessage chat) || chat.message() == null) {
			forward.accept(packet);
			return;
		}
		if (pending.size() >= MAX_PENDING) {
			player.sendMessage("Too many pending messages.");
			return;
		}
		var text = chat.message();
		pending.add(new Input(text, player.backendSession(),
				text.startsWith("/") && proxy.commandDispatcher().hasCommand(text)));
		if (pending.size() == 1)
			dispatchNext();
	}

	/// Preserve input order without holding up gameplay. A delayed response must
	/// never forward a message or command to a different backend session.
	private void dispatchNext() {
		var input = pending.element();
		connection.runPlugin(input::process, () -> {
			pending.remove();
			if (input.outbound != null && input.session == player.backendSession())
				forward.accept(input.outbound);
			if (!pending.isEmpty())
				dispatchNext();
		});
	}

	private final class Input {

		final String text;
		final long session;
		final boolean proxyCommand;
		ChatMessage outbound;

		Input(String text, long session, boolean proxyCommand) {
			this.text = text;
			this.session = session;
			this.proxyCommand = proxyCommand;
		}

		void process() {
			if (text.startsWith("/")) {
				// Never leak an owned command if its plugin disabled while queued.
				if (!proxy.commandDispatcher().dispatch(player, text) && !proxyCommand)
					outbound = new ChatMessage(text);
				return;
			}
			var event = new PlayerChatEvent(player, text);
			try {
				proxy.eventBus().postEvent(event);
				if (!event.isCancelled())
					outbound = new ChatMessage(event.message());
			}
			catch (RuntimeException failure) {
				LOGGER.warn("Chat listener failed for {}", player, failure);
			}
		}
	}
}

package dev.onyxium.proxy.api.event;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

import dev.onyxium.eventbus.CancellableEvent;
import dev.onyxium.proxy.api.player.Player;

/// Fired on a virtual thread before forwarding ordinary player chat. Listeners
/// can replace the text or cancel delivery. Slash commands have their own event.
public final class PlayerChatEvent implements CancellableEvent {

	private final Player player;

	private String message;

	private boolean cancelled;

	public PlayerChatEvent(Player player, String message) {
		this.player = Objects.requireNonNull(player);
		setMessage(message);
	}

	public Player player() {
		return player;
	}

	public String message() {
		return message;
	}

	/// Replacements must fit Hytale's chat packet and remain ordinary chat.
	public void setMessage(String message) {
		if (message.startsWith("/") || message.getBytes(StandardCharsets.UTF_8).length > 255)
			throw new IllegalArgumentException("Expected chat text of at most 255 UTF-8 bytes");
		this.message = message;
	}

	@Override
	public boolean isCancelled() {
		return cancelled;
	}

	@Override
	public void setCancelled(boolean cancelled) {
		this.cancelled = cancelled;
	}

}

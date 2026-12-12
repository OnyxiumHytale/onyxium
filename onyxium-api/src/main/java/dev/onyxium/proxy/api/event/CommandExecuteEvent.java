package dev.onyxium.proxy.api.event;

import java.util.Objects;

import dev.onyxium.eventbus.CancellableEvent;
import dev.onyxium.proxy.api.command.CommandSource;

/// Fired before parsing arguments or checking permissions. Cancelling consumes
/// the command, including an unknown player command headed to a backend.
/// Player input runs on a virtual thread. Other dispatches run on the caller.
public final class CommandExecuteEvent implements CancellableEvent {

	private final CommandSource source;

	private final String command;

	private boolean cancelled;

	public CommandExecuteEvent(CommandSource source, String command) {
		this.source = Objects.requireNonNull(source);
		this.command = Objects.requireNonNull(command);
	}

	public CommandSource source() {
		return source;
	}

	/// Original input, including the leading slash when supplied.
	public String command() {
		return command;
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

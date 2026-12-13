package dev.onyxium.proxy.api.event;

import java.util.Objects;

import org.jetbrains.annotations.NotNull;

import dev.onyxium.eventbus.DecisionEvent;
import dev.onyxium.proxy.api.message.FormattedMessage;

/// A login or backend connection that a listener can deny with a reason.
public abstract class CancellableConnectionEvent extends DecisionEvent {

	private FormattedMessage cancelledMessage = FormattedMessage.text("Connection blocked");

	public void cancel(String reason) {
		cancel(FormattedMessage.text(reason));
	}

	public void cancel(FormattedMessage reason) {
		setFormattedMessage(reason);
		cancel();
	}

	public @NotNull FormattedMessage getCancelledMessage() {
		return cancelledMessage;
	}

	public void setFormattedMessage(@NotNull FormattedMessage message) {
		requireDispatchThread();
		cancelledMessage = Objects.requireNonNull(message, "message");
	}

}

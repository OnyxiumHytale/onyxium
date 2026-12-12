package dev.onyxium.proxy.api.backend;

import java.util.Objects;

import org.jetbrains.annotations.Nullable;

import dev.onyxium.proxy.api.message.FormattedMessage;

/// The result of a switch, with the cancellation or failure reason when provided.
/// The caller decides whether to display the reason.
public record BackendSwitchResponse(BackendSwitchResult result, @Nullable FormattedMessage reason) {

	public BackendSwitchResponse {
		Objects.requireNonNull(result, "result");
	}

	public boolean successful() {
		return result == BackendSwitchResult.CONNECTED;
	}
}

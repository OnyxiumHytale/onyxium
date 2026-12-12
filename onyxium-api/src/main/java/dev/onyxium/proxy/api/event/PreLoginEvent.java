package dev.onyxium.proxy.api.event;

import java.net.SocketAddress;
import java.util.Objects;
import java.util.UUID;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/// Fired after basic handshake checks, before any authentication-service calls.
/// Cancelling this event rejects the attempt.
///
/// **Warning:** [#uuid()] and [#username()] have not been verified and may be forged.
/// Use [PostLoginEvent] for verified identity. Unreadable or missing claims are `null`.
public final class PreLoginEvent extends CancellableConnectionEvent {

	private final SocketAddress remoteAddress;

	private final UUID uuid;

	private final String username;

	public PreLoginEvent(@NotNull SocketAddress remoteAddress, @Nullable UUID uuid, @Nullable String username) {
		this.remoteAddress = Objects.requireNonNull(remoteAddress, "remoteAddress");
		this.uuid = uuid;
		this.username = username;
	}

	/// Returns the remote address of the client attempting to log in.
	@NotNull
	public SocketAddress remoteAddress() {
		return this.remoteAddress;
	}

	/// Returns the unverified UUID, or `null` if missing or unreadable.
	@Nullable
	public UUID uuid() {
		return this.uuid;
	}

	/// Returns the unverified username, or `null` if missing or unreadable.
	@Nullable
	public String username() {
		return this.username;
	}

}

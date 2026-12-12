package dev.onyxium.proxy.api.backend;

/// Outcome of a single request to change a player's backend.
public enum BackendSwitchResult {

	/// The client acknowledged gameplay on the destination.
	CONNECTED,

	/// The player is already on this address, possibly under another name.
	ALREADY_CONNECTED,

	/// No backend is configured under the requested name.
	UNKNOWN_BACKEND,

	/// The player has not finished joining their initial backend.
	NOT_READY,

	/// Another switch is still connecting or loading the destination world.
	IN_PROGRESS,

	/// A plugin denied this switch before the proxy contacted the destination.
	CANCELLED,

	/// The player left the proxy before the request completed.
	DISCONNECTED,

	/// The destination failed to load. The original session is kept until handoff.
	FAILED

}

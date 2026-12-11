package dev.onyxium.eventbus;

import java.lang.invoke.MethodHandle;

/// A subscriber's invocation handle, priority and owner.
///
/// @param handle the subscriber handle, accepting a single event argument
/// @param priority the dispatch priority, higher values run first
/// @param owner the object whose registrations are removed together
public record EventRegistration(MethodHandle handle, int priority, Object owner) {

	public EventRegistration(MethodHandle handle, int priority) {
		this(handle, priority, handle);
	}

}

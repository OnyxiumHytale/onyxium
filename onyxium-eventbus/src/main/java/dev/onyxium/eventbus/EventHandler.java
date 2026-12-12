package dev.onyxium.eventbus;

import java.util.Arrays;
import java.util.Comparator;

/// Stores and invokes subscribers for one event type in descending priority order.
///
/// @param <T> the event type
public final class EventHandler<T extends Event> {

	private volatile EventRegistration[] registrations = new EventRegistration[0];

	/// Adds a subscriber, preserving registration order for equal priorities.
	/// The bus serializes updates per event type. Direct callers must do the same.
	///
	/// @param eventRegistration the subscriber to add
	public void register(EventRegistration eventRegistration) {
		var current = registrations;

		var updated = Arrays.copyOf(current, current.length + 1);
		updated[current.length] = eventRegistration;

		Arrays.sort(updated, Comparator.comparingInt(EventRegistration::priority).reversed());

		registrations = updated;
	}

	/// Existing dispatches can finish using their snapshot.
	boolean removeOwner(Object owner) {
		registrations = Arrays.stream(registrations)
			.filter(registration -> registration.owner() != owner)
			.toArray(EventRegistration[]::new);
		return registrations.length == 0;
	}

	/// Invokes a snapshot of the registered subscribers on the calling thread.
	/// Listener failures on notifications are isolated. A failed cancellable decision
	/// propagates to its caller so access checks can fail closed.
	///
	/// @param event the event to deliver
	/// @throws RuntimeException if a cancellable event listener fails
	public void dispatch(T event) {
		var snapshot = registrations;

		for (var registration : snapshot) {
			try {
				registration.handle().invoke(event);
			}
			catch (Throwable e) {
				if (event instanceof CancellableEvent)
					throw new RuntimeException(e);
				System.getLogger(EventHandler.class.getName())
					.log(System.Logger.Level.WARNING, "Listener failed for " + event.getClass().getName(), e);
			}
		}
	}

}

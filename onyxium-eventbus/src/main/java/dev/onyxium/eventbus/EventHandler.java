package dev.onyxium.eventbus;

import java.util.Arrays;
import java.util.Comparator;

/// Stores and invokes subscribers for one event type in descending priority order.
///
/// @param <T> the event type
public final class EventHandler<T extends Event> {

	private record Subscriber(EventRegistration registration, RegistrationScope scope) {
	}

	private volatile Subscriber[] registrations = new Subscriber[0];

	/// Adds a subscriber, preserving registration order for equal priorities.
	/// The bus serializes updates per event type. Direct callers must do the same.
	///
	/// @param eventRegistration the subscriber to add
	public void register(EventRegistration eventRegistration) {
		var current = registrations;

		var updated = Arrays.copyOf(current, current.length + 1);
		updated[current.length] = new Subscriber(eventRegistration, RegistrationScope.of(eventRegistration.owner()));

		Arrays.sort(updated, Comparator.comparingInt((Subscriber s) -> s.registration.priority()).reversed());

		registrations = updated;
	}

	/// Existing dispatches can finish using their snapshot.
	boolean removeOwner(Object owner) {
		registrations = Arrays.stream(registrations)
			.filter(subscriber -> subscriber.registration.owner() != owner)
			.toArray(Subscriber[]::new);
		return registrations.length == 0;
	}

	/// Invokes a snapshot of the registered subscribers on the calling thread.
	/// Listener failures on notifications are isolated. A failed cancellable decision
	/// propagates to its caller so access checks can fail closed.
	///
	/// @param event the event to deliver
	/// @throws RuntimeException if a cancellable event listener fails
	public void dispatch(T event) {
		var decision = event instanceof DecisionEvent mutable ? mutable : null;
		if (decision != null)
			decision.beginDispatch();
		try {
			for (var subscriber : registrations)
				subscriber.scope.run(() -> invoke(subscriber.registration, event));
		}
		finally {
			if (decision != null)
				decision.endDispatch();
		}
	}

	private void invoke(EventRegistration registration, T event) {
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

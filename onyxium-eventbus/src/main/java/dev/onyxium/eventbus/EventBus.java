package dev.onyxium.eventbus;

import java.lang.invoke.MethodHandles;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/// Dispatches events synchronously to subscribers for their exact runtime class.
/// Higher priorities run first. Dispatch uses a snapshot of the subscribers.
public final class EventBus {

	private static final EventHandler<Event> EMPTY = new EventHandler<>();

	private final Map<Class<? extends Event>, EventHandler<? extends Event>> eventMap = new ConcurrentHashMap<>();

	private final ScopedValue<Object> currentOwner = ScopedValue.newInstance();

	/// Associates listeners registered during a lifecycle callback with its owner.
	public void withOwner(Object owner, Runnable callback) {
		ScopedValue.where(currentOwner, Objects.requireNonNull(owner)).run(callback);
	}

	/// Removes all subscriptions belonging to this owner by identity.
	public void unregister(Object owner) {
		Objects.requireNonNull(owner);
		for (var type : eventMap.keySet()) {
			eventMap.computeIfPresent(type, (_, handler) -> handler.removeOwner(owner) ? null : handler);
		}
	}

	/// Registers accessible [Subscribe] instance methods declared by the handler's
	/// class. Each method must accept exactly one [Event] parameter; inherited
	/// methods are ignored. Registering the same handler again adds duplicate
	/// subscriptions. Outside an owner scope the handler owns its subscriptions.
	///
	/// @param handler the object containing subscriber methods
	/// @throws IllegalArgumentException if a subscriber has an invalid signature
	/// @throws RuntimeException if a subscriber method cannot be accessed
	public void registerHandler(Object handler) {
		registerHandler(currentOwner.orElse(handler), handler);
	}

	/// Explicitly assigns an owner when registering outside a lifecycle callback.
	public void registerHandler(Object owner, Object handler) {
		Objects.requireNonNull(owner);
		RegistrationScope.of(owner).publish(() -> register(owner, handler));
	}

	private void register(Object owner, Object handler) {
		for (var method : handler.getClass().getDeclaredMethods()) {
			var subscribe = method.getAnnotation(Subscribe.class);

			if (subscribe == null) {
				continue;
			}

			var parameters = method.getParameterTypes();

			if (parameters.length != 1) {
				throw new IllegalArgumentException("Subscriber methods must take exactly one event");
			}

			var eventType = parameters[0];

			if (!Event.class.isAssignableFrom(eventType)) {
				throw new IllegalArgumentException("Subscriber parameter must implement Event");
			}

			@SuppressWarnings("unchecked")
			var eventClass = (Class<? extends Event>) eventType;

			var lookup = MethodHandles.lookup();

			try {
				var handle = lookup.unreflect(method).bindTo(handler);

				var registration = new EventRegistration(handle, subscribe.value(), owner);
				eventMap.compute(eventClass, (_, existing) -> {
					var subscribers = existing == null ? new EventHandler<>() : existing;
					subscribers.register(registration);
					return subscribers;
				});
			}
			catch (IllegalAccessException e) {
				throw new RuntimeException(e);
			}
		}
	}

	/// Returns the [EventHandler] of type [T] for the specified eventClass.
	///
	/// @param eventClass the event class being handled by the EventHandler
	@SuppressWarnings("unchecked")
	public <T extends Event> EventHandler<T> getHandler(Class<T> eventClass) {
		return (EventHandler<T>) this.eventMap.get(eventClass);
	}

	/// Delivers the event on the calling thread. A [DecisionEvent] is final after
	/// posting, even when its exact class has no subscribers.
	///
	/// @param event the event to deliver
	/// @throws IllegalStateException if the same decision is posted twice
	/// @throws RuntimeException if a cancellable event listener fails
	public <T extends Event> void postEvent(T event) {
		dispatch(eventMap.getOrDefault(event.getClass(), EMPTY), event);
	}

	@SuppressWarnings("unchecked")
	private <T extends Event> void dispatch(EventHandler<?> handler, T event) {
		((EventHandler<T>) handler).dispatch(event);
	}

}

package dev.onyxium.eventbus;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class EventBusTest {

	@Test
	public void lowerPriorityListenerSeesCancellation() {
		var bus = new EventBus();
		var listener = new Listener();
		bus.registerHandler(listener);
		bus.postEvent(new Request());

		assertTrue(listener.sawCancellation);
	}

	static class Listener {

		boolean sawCancellation;

		@Subscribe(5)
		void cancel(Request request) {
			request.cancel();
		}

		@Subscribe
		void observe(Request request) {
			sawCancellation = request.isCancelled();
		}

	}

	static class Request implements CancellableEvent {

		boolean cancelled;

		@Override
		public boolean isCancelled() {
			return cancelled;
		}

		@Override
		public void setCancelled(boolean cancelled) {
			this.cancelled = cancelled;
		}

	}

}

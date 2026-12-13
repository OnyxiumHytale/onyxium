package dev.onyxium.eventbus;

import java.util.concurrent.atomic.AtomicBoolean;

/// A cancellable decision that the producer reads after synchronous dispatch.
/// Post each instance once. Listeners may change it only on the dispatch thread
/// while delivery is in progress, even when the producer created it elsewhere.
public abstract class DecisionEvent implements CancellableEvent {

	private final AtomicBoolean dispatched = new AtomicBoolean();

	private volatile Thread dispatchThread;

	private boolean cancelled;

	final void beginDispatch() {
		if (!dispatched.compareAndSet(false, true))
			throw new IllegalStateException(getClass().getSimpleName() + " has already been dispatched");
		dispatchThread = Thread.currentThread();
	}

	final void endDispatch() {
		dispatchThread = null;
	}

	/// Call before changing any part of the decision in a subclass.
	protected final void requireDispatchThread() {
		if (Thread.currentThread() != dispatchThread)
			throw new IllegalStateException(
					"Change " + getClass().getSimpleName() + " only inside a synchronous listener");
	}

	@Override
	public boolean isCancelled() {
		return cancelled;
	}

	@Override
	public void setCancelled(boolean cancelled) {
		requireDispatchThread();
		this.cancelled = cancelled;
	}

}

package dev.onyxium.eventbus;

import java.util.function.Supplier;

/// Groups registrations that expire together. A callback retains its original
/// scope even if the same owner has since started a new one.
public final class RegistrationScope {

	public interface Owner {

		RegistrationScope registrationScope();

	}

	private static final ScopedValue<RegistrationScope> CURRENT = ScopedValue.newInstance();

	private static final RegistrationScope UNMANAGED = new RegistrationScope(null);

	private final Owner owner;

	private volatile boolean closed;

	public RegistrationScope(Owner owner) {
		this.owner = owner;
	}

	public static RegistrationScope of(Object owner) {
		if (!(owner instanceof Owner managed))
			return UNMANAGED;
		var current = CURRENT.orElse(UNMANAGED);
		return current.owner == managed ? current : managed.registrationScope();
	}

	/// Only publication and closing share a lock. Dispatch never holds it.
	public void publish(Runnable registration) {
		if (this == UNMANAGED) {
			registration.run();
			return;
		}
		synchronized (this) {
			checkOpen();
			registration.run();
		}
	}

	public void checkOpen() {
		if (closed)
			throw new IllegalStateException("Registration scope is closed");
	}

	public void close() {
		if (this != UNMANAGED) {
			synchronized (this) {
				closed = true;
			}
		}
	}

	public void run(Runnable callback) {
		if (this == UNMANAGED)
			callback.run();
		else
			ScopedValue.where(CURRENT, this).run(callback);
	}

	public <T> T call(Supplier<T> callback) {
		return this == UNMANAGED ? callback.get() : ScopedValue.where(CURRENT, this).call(callback::get);
	}

}

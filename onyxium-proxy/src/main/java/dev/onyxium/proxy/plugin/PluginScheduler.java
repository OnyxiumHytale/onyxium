package dev.onyxium.proxy.plugin;

import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import dev.onyxium.eventbus.RegistrationScope;
import dev.onyxium.proxy.api.plugin.Plugin;
import dev.onyxium.proxy.api.scheduler.TaskScheduler;

/// A fresh scheduler for each enable prevents stale handles from scheduling
/// work into a later activation.
final class PluginScheduler implements TaskScheduler {

	private final Plugin plugin;

	private final RegistrationScope scope;

	private final Set<Job> tasks = ConcurrentHashMap.newKeySet();

	private volatile boolean closed;

	PluginScheduler(Plugin plugin, RegistrationScope scope) {
		this.plugin = plugin;
		this.scope = scope;
	}

	@Override
	public Task run(Runnable action) {
		return delay(Duration.ZERO, action);
	}

	@Override
	public Task delay(Duration delay, Runnable action) {
		if (delay.isNegative())
			throw new IllegalArgumentException("Negative delay");
		return schedule(delay, false, action);
	}

	@Override
	public Task repeat(Duration interval, Runnable action) {
		if (interval.isNegative() || interval.isZero())
			throw new IllegalArgumentException("Expected a positive interval");
		return schedule(interval, true, action);
	}

	private Job schedule(Duration delay, boolean repeat, Runnable action) {
		Objects.requireNonNull(action, "action");
		var job = new Job(delay, repeat, action);
		tasks.add(job);
		if (closed) {
			tasks.remove(job);
			throw new IllegalStateException("Plugin scheduler is closed");
		}
		job.thread.start();
		return job;
	}

	void close() {
		closed = true;
		tasks.forEach(Job::cancel);
	}

	private final class Job implements Task {

		private final Thread thread;

		private volatile boolean cancelled;

		private volatile boolean done;

		Job(Duration delay, boolean repeat, Runnable action) {
			thread = Thread.ofVirtual().unstarted(() -> {
				try {
					do {
						if (!delay.isZero())
							Thread.sleep(delay);
						if (cancelled || closed)
							break;
						scope.run(action);
					}
					while (repeat && !cancelled && !closed);
				}
				catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
				}
				catch (RuntimeException | Error failure) {
					plugin.logger().error("Scheduled task failed", failure);
				}
				finally {
					done = true;
					tasks.remove(this);
				}
			});
			thread.setContextClassLoader(plugin.getClass().getClassLoader());
		}

		@Override
		public void cancel() {
			if (!done) {
				cancelled = true;
				if (thread != Thread.currentThread())
					thread.interrupt();
			}
		}

		@Override
		public boolean isCancelled() {
			return cancelled;
		}

		@Override
		public boolean isDone() {
			return done;
		}

	}

}

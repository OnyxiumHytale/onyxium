package dev.onyxium.proxy.api.scheduler;

import java.time.Duration;

/// Owned by one plugin activation. Each task runs on a virtual thread with
/// the plugin's class loader. An uncaught exception is logged and ends that task.
public interface TaskScheduler {

	Task run(Runnable action);

	/// The delay must be non-negative.
	Task delay(Duration delay, Runnable action);

	/// Waits one interval before the first run and after each completed run.
	/// The interval must be positive. A task never overlaps itself.
	Task repeat(Duration interval, Runnable action);

	interface Task {

		/// Stops future runs and interrupts an active task. Code that catches
		/// interruption should finish promptly. Repeated cancellation is safe.
		void cancel();

		boolean isCancelled();

		boolean isDone();

	}

}

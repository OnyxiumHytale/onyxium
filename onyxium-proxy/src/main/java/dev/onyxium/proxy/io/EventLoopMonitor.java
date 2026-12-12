package dev.onyxium.proxy.io;

import java.util.concurrent.TimeUnit;

import io.netty.channel.Channel;
import io.netty.channel.SingleThreadEventLoop;

import dev.onyxium.proxy.api.network.NetworkMetrics;

/// Sample the actual UDP listener. A fixed delay avoids a burst of overdue
/// samples when a busy loop catches up.
final class EventLoopMonitor {

	private static final long INTERVAL = TimeUnit.MILLISECONDS.toNanos(250);

	private record Sample(long due, long delay, long peak) {
	}

	private final SingleThreadEventLoop loop;

	private volatile Sample sample;

	EventLoopMonitor(Channel channel) {
		loop = (SingleThreadEventLoop) channel.eventLoop();
		sample = new Sample(System.nanoTime() + INTERVAL, 0, 0);
		var timer = loop.scheduleWithFixedDelay(this::record, INTERVAL, INTERVAL, TimeUnit.NANOSECONDS);
		channel.closeFuture().addListener(_ -> timer.cancel(false));
	}

	private void record() {
		var now = System.nanoTime();
		var delay = Math.max(0, now - sample.due());
		sample = new Sample(now + INTERVAL, delay, Math.max(delay, sample.peak()));
	}

	/// A console query must still report a stall while the loop is busy.
	NetworkMetrics snapshot(NetworkMetrics.AssetQueue assets) {
		var current = sample;
		var delay = Math.max(current.delay(), System.nanoTime() - current.due());
		return new NetworkMetrics(delay / 1_000_000.0, Math.max(delay, current.peak()) / 1_000_000.0,
				loop.pendingTasks(), assets);
	}

}

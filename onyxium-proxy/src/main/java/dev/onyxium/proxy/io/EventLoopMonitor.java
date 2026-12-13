package dev.onyxium.proxy.io;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;

import io.netty.channel.Channel;
import io.netty.channel.EventLoop;
import io.netty.channel.SingleThreadEventLoop;
import io.netty.channel.group.ChannelGroup;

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

	/// Count connections only on request. Reading the samples must not wait for
	/// the network threads, especially when one of them has stalled.
	static NetworkMetrics snapshot(List<EventLoopMonitor> monitors, ChannelGroup connections,
			NetworkMetrics.AssetQueue assets) {
		var counts = new IdentityHashMap<EventLoop, Integer>();
		for (var channel : connections)
			counts.merge(channel.eventLoop(), 1, Integer::sum);

		var loops = new ArrayList<NetworkMetrics.Loop>(monitors.size());
		var delay = 0.0;
		var peak = 0.0;
		var pending = 0;
		for (var monitor : monitors) {
			var sample = monitor.sample(counts.getOrDefault(monitor.loop, 0));
			loops.add(sample);
			delay = Math.max(delay, sample.delayMillis());
			peak = Math.max(peak, sample.peakDelayMillis());
			pending += sample.pendingTasks();
		}
		return new NetworkMetrics(delay, peak, pending, assets, loops);
	}

	private NetworkMetrics.Loop sample(int connections) {
		var current = sample;
		var delay = Math.max(current.delay(), System.nanoTime() - current.due());
		return new NetworkMetrics.Loop(connections, delay / 1_000_000.0, Math.max(delay, current.peak()) / 1_000_000.0,
				loop.pendingTasks());
	}

}

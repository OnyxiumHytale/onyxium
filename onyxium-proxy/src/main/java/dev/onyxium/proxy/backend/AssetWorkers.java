package dev.onyxium.proxy.backend;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import dev.onyxium.proxy.api.network.NetworkMetrics;

/// Compression and asset comparisons are CPU bound. A queued switch can retain
/// 32 MiB of frames, so keep the backlog short and never run work on the caller.
final class AssetWorkers implements AutoCloseable {

	private final ThreadPoolExecutor pool;

	private final AtomicLong rejected = new AtomicLong();

	AssetWorkers() {
		var threads = Math.clamp(Runtime.getRuntime().availableProcessors() - 1, 1, 4);
		var factory = Thread.ofPlatform().daemon().name("onyxium-assets-", 0).factory();
		pool = new ThreadPoolExecutor(threads, threads, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(8), factory);
	}

	<T> CompletableFuture<T> submit(Supplier<T> work) {
		try {
			return CompletableFuture.supplyAsync(work, pool);
		}
		catch (RejectedExecutionException busy) {
			rejected.incrementAndGet();
			return CompletableFuture.failedFuture(busy);
		}
	}

	NetworkMetrics.AssetQueue metrics() {
		return new NetworkMetrics.AssetQueue(pool.getActiveCount(), pool.getQueue().size(), rejected.get());
	}

	@Override
	public void close() {
		pool.close();
	}

}

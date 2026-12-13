package dev.onyxium.proxy.api.network;

import java.util.List;

/// An approximate snapshot of the proxy listeners and their shared asset workers.
///
/// @param delayMillis largest current timer delay across the event loops
/// @param peakDelayMillis largest observed timer delay since startup
/// @param pendingTasks total immediate tasks waiting across all event loops
/// @param assets work submitted for logins and backend switches
/// @param loops per-loop samples in listener bind order, empty when unavailable
public record NetworkMetrics(double delayMillis, double peakDelayMillis, int pendingTasks, AssetQueue assets,
		List<Loop> loops) {

	public NetworkMetrics {
		loops = List.copyOf(loops);
	}

	/// Creates an aggregate snapshot without individual loop samples.
	public NetworkMetrics(double delayMillis, double peakDelayMillis, int pendingTasks, AssetQueue assets) {
		this(delayMillis, peakDelayMillis, pendingTasks, assets, List.of());
	}

	/// Connections include clients still logging in and asset editors. Backend
	/// connections run on the same loop as their client and are excluded here.
	public record Loop(int connections, double delayMillis, double peakDelayMillis, int pendingTasks) {
	}

	/// Active and waiting jobs are current counts. Rejections accumulate until restart.
	public record AssetQueue(int active, int queued, long rejected) {
	}

}

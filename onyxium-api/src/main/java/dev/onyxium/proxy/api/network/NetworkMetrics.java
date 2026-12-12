package dev.onyxium.proxy.api.network;

/// An approximate snapshot of the proxy listener and its asset workers.
///
/// @param delayMillis how late the latest event loop timer ran, or how far overdue it is
/// @param peakDelayMillis largest observed timer delay since the listener started
/// @param pendingTasks immediate tasks waiting on the listener's event loop
/// @param assets work submitted for logins and backend switches
public record NetworkMetrics(double delayMillis, double peakDelayMillis, int pendingTasks, AssetQueue assets) {

	/// Active and waiting jobs are current counts. Rejections accumulate until restart.
	public record AssetQueue(int active, int queued, long rejected) {
	}

}

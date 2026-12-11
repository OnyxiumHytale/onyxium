package dev.onyxium.proxy.backend;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.zip.CRC32C;

import dev.onyxium.proxy.io.packet.Packet;
import dev.onyxium.proxy.io.packet.UnknownPacket;

/// Track each registry across setup and live editor updates. A registry can span
/// multiple frames, so compare the whole sequence before replaying any of it.
final class BackendAssets {

	private static final int MAX_PENDING_BYTES = 32 * 1024 * 1024;

	private final Map<Integer, CRC32C> checksums = new HashMap<>();

	private final List<UnknownPacket> pending = new ArrayList<>();

	private int pendingBytes;

	void record(Packet packet, boolean switching) {
		if (!(packet instanceof UnknownPacket frame) || !isRegistry(frame.id()))
			return;
		frame.updateChecksum(checksums.computeIfAbsent(frame.id(), ignored -> new CRC32C()));
		if (switching) {
			pendingBytes += 8 + frame.payloadSize();
			if (pendingBytes > MAX_PENDING_BYTES)
				throw new IllegalStateException("Backend asset setup exceeds the switch buffer");
			pending.add(frame);
		}
	}

	/// Preserve the destination's packet order and replace changed registries in
	/// both directions, including when the destination has fewer definitions.
	void sendChanges(BackendAssets previous, Consumer<Packet> send) {
		for (var frame : pending) {
			var before = previous.checksums.get(frame.id());
			if (before == null || before.getValue() != checksums.get(frame.id()).getValue())
				send.accept(frame);
		}
		pending.clear();
		pendingBytes = 0;
	}

	private static boolean isRegistry(int id) {
		// Hytale 0.8.1 ServerTags and asset tables. IDs 69-71 are live objectives.
		return id == 34 || (id >= 40 && id <= 68) || (id >= 72 && id <= 95);
	}

}

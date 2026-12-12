package dev.onyxium.proxy.backend;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.zip.CRC32C;

import com.github.luben.zstd.Zstd;

import dev.onyxium.proxy.io.packet.Packet;
import dev.onyxium.proxy.io.packet.PacketDecoder;
import dev.onyxium.proxy.io.packet.UnknownPacket;

/// Track each registry across setup and live editor updates. A registry can span
/// multiple frames, so compare the whole sequence before replaying any of it.
final class BackendAssets {

	private static final int MAX_PENDING_BYTES = 32 * 1024 * 1024;

	private static final int MAX_TABLE_BYTES = 64 * 1024 * 1024;

	private static final byte INIT = 0, ADD_OR_UPDATE = 1, REMOVE = 2;

	private final Map<Integer, CRC32C> checksums = new HashMap<>();

	private final List<UnknownPacket> pending = new ArrayList<>();

	private int pendingBytes;

	private int revision;

	int revision() {
		return revision;
	}

	void record(Packet packet, boolean switching) {
		if (!(packet instanceof UnknownPacket frame) || !isRegistry(frame.id()))
			return;
		frame.updateChecksum(checksums.computeIfAbsent(frame.id(), ignored -> new CRC32C()));
		revision++;
		if (switching) {
			pendingBytes += 8 + frame.payloadSize();
			if (pendingBytes > MAX_PENDING_BYTES)
				throw new IllegalStateException("Backend asset setup exceeds the switch buffer");
			pending.add(frame);
		}
	}

	/// Snapshot the changed tables on the event loop, then transcode them off it.
	/// A failed conversion must leave the player on their original backend.
	CompletableFuture<List<UnknownPacket>> prepareChanges(BackendAssets previous) {
		var changed = new ArrayList<UnknownPacket>();
		for (var frame : pending) {
			var before = previous.checksums.get(frame.id());
			if (before == null || before.getValue() != checksums.get(frame.id()).getValue())
				changed.add(frame);
		}
		pending.clear();
		pendingBytes = 0;
		if (changed.isEmpty())
			return CompletableFuture.completedFuture(List.of());
		return CompletableFuture.supplyAsync(() -> changed.stream().map(BackendAssets::liveUpdate).toList());
	}

	/// Hytale only accepts Init during setup. Use the same operation as a live
	/// asset edit, preserving subsequent AddOrUpdate and Remove frames verbatim.
	private static UnknownPacket liveUpdate(UnknownPacket frame) {
		var bytes = frame.bytes();
		var size = Zstd.getFrameContentSize(bytes, 8, frame.payloadSize());
		// Only BlockBreakingDecals, ItemCategories and ViewBobbing omit the
		// nullable field mask before UpdateType in the 0.8.1 wire format.
		int offset = switch (frame.id()) {
			case 45, 56, 76 -> 0;
			default -> 1;
		};
		if (size <= offset || size > MAX_TABLE_BYTES)
			throw new IllegalArgumentException("Invalid asset table size");
		var table = new byte[(int) size];
		if (Zstd.decompressByteArray(table, 0, table.length, bytes, 8, frame.payloadSize()) != size)
			throw new IllegalArgumentException("Incomplete asset table");
		if (table[offset] == ADD_OR_UPDATE || table[offset] == REMOVE)
			return frame;
		if (table[offset] != INIT)
			throw new IllegalArgumentException("Unknown asset update type");
		table[offset] = ADD_OR_UPDATE;
		var compressed = Zstd.compress(table, 1);
		if (compressed.length > PacketDecoder.FORWARDING_MAX_FRAME_SIZE)
			throw new IllegalArgumentException("Asset update too large");
		return SwitchSetup.frame(frame.id(), compressed);
	}

	private static boolean isRegistry(int id) {
		// Only UpdateType-bearing asset packets. ServerTags is a setup packet
		// and IDs 69-71 are live objectives.
		return (id >= 40 && id <= 68) || (id >= 72 && id <= 95);
	}

}

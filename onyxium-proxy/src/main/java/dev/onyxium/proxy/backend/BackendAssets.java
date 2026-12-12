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

	private static final int BLOCK_TYPES = 40, FLUIDS = 83;

	private static final byte INIT = 0, ADD_OR_UPDATE = 1, REMOVE = 2;

	private final Map<Integer, CRC32C> checksums = new HashMap<>();

	private final List<UnknownPacket> pending = new ArrayList<>();

	final CommonAssets common = new CommonAssets();

	private boolean loaded;

	private int pendingBytes;

	private int revision;

	int revision() {
		return revision;
	}

	/// Chunks reference numeric block and fluid IDs. A common file rebuild can
	/// also replace their models and textures without changing either table.
	static boolean affectsTerrain(UnknownPacket update) {
		return switch (update.id()) {
			case BLOCK_TYPES, FLUIDS, CommonAssets.REBUILD -> true;
			default -> false;
		};
	}

	void record(Packet packet, boolean switching) {
		if (!(packet instanceof UnknownPacket frame))
			return;
		int id = frame.id();
		if (id == SwitchSetup.WORLD_LOAD_FINISHED)
			loaded = true;
		if (isRegistry(id)) {
			frame.updateChecksum(checksums.computeIfAbsent(id, ignored -> new CRC32C()));
		}
		else if (loaded && (id == CommonAssets.INITIALIZE || id == CommonAssets.REMOVE)) {
			common.edited(frame);
		}
		else if (!switching || id < CommonAssets.INITIALIZE || id > CommonAssets.FINALIZE)
			return;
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
	CompletableFuture<List<UnknownPacket>> prepareChanges(BackendAssets previous, CommonAssets.Transfer transfer,
			AssetWorkers workers) {
		var changed = new ArrayList<UnknownPacket>();
		var files = new ArrayList<UnknownPacket>();
		for (var frame : pending) {
			if (!isRegistry(frame.id())) {
				files.add(frame);
				continue;
			}
			var before = previous.checksums.get(frame.id());
			if (before == null || before.getValue() != checksums.get(frame.id()).getValue())
				changed.add(frame);
		}
		pending.clear();
		pendingBytes = 0;
		return workers.submit(() -> {
			var updates = new ArrayList<UnknownPacket>();
			transfer.appendTo(updates, files);
			for (var frame : changed)
				updates.add(liveUpdate(frame));
			return updates;
		});
	}

	static byte[] decompress(UnknownPacket frame) {
		var bytes = frame.bytes();
		var size = Zstd.getFrameContentSize(bytes, 8, frame.payloadSize());
		if (size <= 0 || size > MAX_TABLE_BYTES)
			throw new IllegalArgumentException("Invalid asset packet size");
		var data = new byte[(int) size];
		if (Zstd.decompressByteArray(data, 0, data.length, bytes, 8, frame.payloadSize()) != size)
			throw new IllegalArgumentException("Incomplete asset packet");
		return data;
	}

	/// Hytale only accepts Init during setup. Use the same operation as a live
	/// asset edit, preserving subsequent AddOrUpdate and Remove frames verbatim.
	private static UnknownPacket liveUpdate(UnknownPacket frame) {
		var table = decompress(frame);
		// Only BlockBreakingDecals, ItemCategories and ViewBobbing omit the
		// nullable field mask before UpdateType in the 0.8.1 wire format.
		int offset = switch (frame.id()) {
			case 45, 56, 76 -> 0;
			default -> 1;
		};
		if (table.length <= offset)
			throw new IllegalArgumentException("Invalid asset table size");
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

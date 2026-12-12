package dev.onyxium.proxy.backend;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import dev.onyxium.proxy.io.packet.Packet;
import dev.onyxium.proxy.io.packet.UnknownPacket;

/// Complete Hytale 0.8.1 setup upstream. BackendAssets handles registry changes,
/// but both worlds must still share common files such as textures and models.
final class SwitchSetup {

	static final int VIEW_RADIUS = 32;

	private static final int JOIN_WORLD = 104;

	private static final int WORLD_SETTINGS = 20;

	private static final int WORLD_LOAD_FINISHED = 22;

	// RequestAssets (23), Zstd single raw block containing a present, empty array [1, 0].
	static final UnknownPacket REQUEST_NONE = frame(23, HexFormat.of().parseHex("28b52ffd20021100000100"));

	static final UnknownPacket FINALIZE = frame(33);

	private boolean requested;

	private boolean loaded;

	private int sourceRevision;

	private int targetRevision;

	private List<UnknownPacket> updates;

	/// Hold SetupFinalize until every changed registry is safe to send in play.
	void prepare(BackendAssets source, BackendAssets target, Executor eventLoop, Consumer<Throwable> complete) {
		sourceRevision = source.revision();
		targetRevision = target.revision();
		target.prepareChanges(source).whenCompleteAsync((packets, failure) -> {
			updates = packets;
			complete.accept(failure);
		}, eventLoop);
	}

	/// An editor can change either set of assets while the destination is loading.
	List<UnknownPacket> updates(BackendAssets source, BackendAssets target) {
		if (sourceRevision != source.revision() || targetRevision != target.revision())
			throw new IllegalStateException("Assets changed during the switch");
		return updates;
	}

	/// Returns the world transition once the new backend has admitted the player.
	/// The destination's definitions stay buffered until this succeeds.
	Packet accept(Packet packet, Packet radius, Consumer<Packet> send, Runnable prepare) {
		switch (packet.id()) {
			case WORLD_SETTINGS -> {
				if (requested)
					throw new IllegalStateException("Duplicate WorldSettings");
				requested = true;
				send.accept(REQUEST_NONE);
			}
			case WORLD_LOAD_FINISHED -> {
				if (!requested || loaded)
					throw new IllegalStateException("Unexpected WorldLoadFinished");
				loaded = true;
				if (radius != null)
					send.accept(radius);
				prepare.run();
			}
			case JOIN_WORLD -> {
				if (updates == null || !(packet instanceof UnknownPacket join) || join.payloadSize() != 17)
					throw new IllegalStateException("Unexpected JoinWorld");
				// JoinWorld packs clearWorld and fadeInOut into the first payload byte.
				var bytes = join.bytes();
				bytes[8] |= 3;
				return new UnknownPacket(bytes);
			}
			case 18 -> throw new IllegalStateException("Destination sent a referral");
		}
		return null;
	}

	static UnknownPacket frame(int id, byte... payload) {
		var frame = ByteBuffer.allocate(8 + payload.length).order(ByteOrder.LITTLE_ENDIAN);
		return new UnknownPacket(frame.putInt(payload.length).putInt(id).put(payload).array());
	}

}

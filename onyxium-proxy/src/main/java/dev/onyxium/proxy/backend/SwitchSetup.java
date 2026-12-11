package dev.onyxium.proxy.backend;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HexFormat;
import java.util.function.Consumer;

import dev.onyxium.proxy.io.packet.Packet;
import dev.onyxium.proxy.io.packet.UnknownPacket;

/// Experimental Hytale 0.8.1 setup for backends with identical assets. A playing
/// client cannot be relied on to negotiate a second asset download. Complete
/// setup upstream and let the client handle the actual world change.
final class SwitchSetup {

	static final int VIEW_RADIUS = 32;

	private static final int JOIN_WORLD = 104;

	private static final int WORLD_SETTINGS = 20;

	private static final int WORLD_LOAD_FINISHED = 22;

	// RequestAssets (23), Zstd single raw block containing a present, empty array [1, 0].
	static final UnknownPacket REQUEST_NONE = frame(23, HexFormat.of().parseHex("28b52ffd20021100000100"));

	static final UnknownPacket FINALIZE = frame(33);

	static final UnknownPacket RESET_UI = frame(231);

	private boolean requested;

	private boolean finalized;

	/// Returns the world transition once the new backend has admitted the player.
	/// Asset and setup packets belong to this exchange and never reach the old world.
	Packet accept(Packet packet, Packet radius, Consumer<Packet> send) {
		switch (packet.id()) {
			case WORLD_SETTINGS -> {
				if (requested)
					throw new IllegalStateException("Duplicate WorldSettings");
				requested = true;
				send.accept(REQUEST_NONE);
			}
			case WORLD_LOAD_FINISHED -> {
				if (!requested || finalized)
					throw new IllegalStateException("Unexpected WorldLoadFinished");
				finalized = true;
				if (radius != null)
					send.accept(radius);
				send.accept(FINALIZE);
			}
			case JOIN_WORLD -> {
				if (!finalized || !(packet instanceof UnknownPacket join) || join.payloadSize() != 17)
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

	private static UnknownPacket frame(int id, byte... payload) {
		var frame = ByteBuffer.allocate(8 + payload.length).order(ByteOrder.LITTLE_ENDIAN);
		return new UnknownPacket(frame.putInt(payload.length).putInt(id).put(payload).array());
	}

}

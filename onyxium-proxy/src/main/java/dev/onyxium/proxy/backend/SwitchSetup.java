package dev.onyxium.proxy.backend;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;

import io.netty.buffer.ByteBufUtil;

import dev.onyxium.proxy.io.packet.Packet;
import dev.onyxium.proxy.io.packet.PacketFrame;
import dev.onyxium.proxy.io.packet.UnknownPacket;

/// Negotiate common files and registry changes upstream while the client keeps
/// playing on its original backend.
final class SwitchSetup {

	static final int VIEW_RADIUS = 32;

	private static final int JOIN_WORLD = 104;

	private static final int CLEAR_WORLD = 1, FADE_IN_OUT = 2;

	static final int WORLD_LOAD_FINISHED = 22;

	static final UnknownPacket FINALIZE = frame(33);

	private final BackendAssets source;

	private final BackendAssets target;

	private final Executor eventLoop;

	private final AssetWorkers workers;

	private final BiConsumer<Packet, Throwable> reply;

	private boolean requested;

	private CommonAssets.Transfer transfer;

	private boolean loaded;

	private int sourceRevision;

	private int targetRevision;

	private List<UnknownPacket> updates;

	SwitchSetup(BackendAssets source, BackendAssets target, Executor eventLoop, AssetWorkers workers,
			BiConsumer<Packet, Throwable> reply) {
		this.source = source;
		this.target = target;
		this.eventLoop = eventLoop;
		this.workers = workers;
		this.reply = reply;
	}

	/// An editor can change either set of assets while the destination is loading.
	List<UnknownPacket> updates() {
		if (sourceRevision != source.revision() || targetRevision != target.revision())
			throw new IllegalStateException("Assets changed during the switch");
		return updates;
	}

	/// Returns the world transition once the new backend has admitted the player.
	/// The destination's definitions stay buffered until this succeeds.
	Packet accept(Packet packet, Packet radius, boolean fadeInOut) {
		switch (packet.id()) {
			case CommonAssets.WORLD_SETTINGS -> {
				if (requested)
					throw new IllegalStateException("Duplicate WorldSettings");
				requested = true;
				sourceRevision = source.revision();
				target.common.changesFrom(source.common, workers).whenCompleteAsync((changes, failure) -> {
					transfer = changes;
					reply.accept(failure == null ? changes.request() : null, failure);
				}, eventLoop);
			}
			case WORLD_LOAD_FINISHED -> {
				if (transfer == null || loaded)
					throw new IllegalStateException("Unexpected WorldLoadFinished");
				loaded = true;
				if (radius != null)
					reply.accept(radius, null);
				// Only admit the player after the complete transfer is verified.
				targetRevision = target.revision();
				target.prepareChanges(source, transfer, workers).whenCompleteAsync((packets, failure) -> {
					updates = packets;
					reply.accept(FINALIZE, failure);
				}, eventLoop);
			}
			case JOIN_WORLD -> {
				if (updates == null || !(packet instanceof PacketFrame join) || join.payloadSize() != 17)
					throw new IllegalStateException("Unexpected JoinWorld");
				// Only replace the transition flags. Keep the destination world UUID.
				var bytes = ByteBufUtil.getBytes(join.content());
				bytes[8] = (byte) (CLEAR_WORLD | (fadeInOut ? FADE_IN_OUT : 0));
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

package dev.onyxium.proxy.io.packet.player;

import io.netty.buffer.ByteBuf;

import dev.onyxium.proxy.io.packet.Packet;

/// Hytale acknowledges chunk streaming first and gameplay once the world is loaded.
public record ClientReady(boolean chunks, boolean gameplay) implements Packet {

	public static ClientReady deserialize(ByteBuf buffer) {
		var flags = buffer.readUnsignedByte();
		return new ClientReady((flags & 1) != 0, (flags & 2) != 0);
	}

	@Override
	public int id() {
		return 105;
	}

	@Override
	public void serialize(ByteBuf buffer) {
		buffer.writeByte((chunks ? 1 : 0) | (gameplay ? 2 : 0));
	}

}

package dev.onyxium.proxy.io.packet;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.DefaultByteBufHolder;

/// A complete opaque frame borrowed for the duration of the inbound callback.
/// Take a snapshot before storing it or passing it to another thread.
public final class PacketFrame extends DefaultByteBufHolder implements Packet {

	private final int id;

	PacketFrame(int id, ByteBuf frame) {
		super(frame);
		this.id = id;
	}

	@Override
	public int id() {
		return id;
	}

	public int payloadSize() {
		return content().readableBytes() - 8;
	}

	/// Read the payload independently without advancing the frame being forwarded.
	public ByteBuf payload() {
		var frame = content();
		return frame.slice(frame.readerIndex() + 8, payloadSize());
	}

	public UnknownPacket snapshot() {
		return new UnknownPacket(content());
	}

	@Override
	public void serialize(ByteBuf buf) {
		buf.writeBytes(payload());
	}

}

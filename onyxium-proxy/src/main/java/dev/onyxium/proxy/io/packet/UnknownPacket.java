package dev.onyxium.proxy.io.packet;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.zip.Checksum;

import io.netty.buffer.ByteBuf;

/// An owned copy of the complete frame, including its header. Compression stays untouched.
public final class UnknownPacket implements Packet {

	private final byte[] bytes;

	public UnknownPacket(byte[] bytes) {
		if (bytes.length < 8 || ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt() != bytes.length - 8) {
			throw new IllegalArgumentException("Invalid opaque packet frame");
		}
		this.bytes = bytes.clone();
	}

	/// The decoder has already validated the header. Copy once so the packet can
	/// outlive Netty's input buffer without retaining a larger pooled allocation.
	UnknownPacket(ByteBuf frame) {
		bytes = new byte[frame.readableBytes()];
		frame.readBytes(bytes);
	}

	public int payloadSize() {
		return bytes.length - 8;
	}

	public byte[] bytes() {
		return bytes.clone();
	}

	public boolean sameContent(UnknownPacket other) {
		return other != null && Arrays.equals(bytes, other.bytes);
	}

	/// Include the frame boundary without copying or decompressing large asset packets.
	public void updateChecksum(Checksum checksum) {
		checksum.update(bytes);
	}

	@Override
	public void serialize(ByteBuf buf) {
		buf.writeBytes(bytes);
	}

	@Override
	public int id() {
		return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(4);
	}

	@Override
	public String toString() {
		return "UnknownPacket[id=" + id() + ", size=" + bytes.length + "]";
	}

}

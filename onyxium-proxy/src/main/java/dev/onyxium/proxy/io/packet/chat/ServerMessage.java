package dev.onyxium.proxy.io.packet.chat;

import java.util.Objects;

import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.CorruptedFrameException;

import dev.onyxium.proxy.api.message.FormattedMessage;
import dev.onyxium.proxy.io.packet.FormattedMessageCodec;
import dev.onyxium.proxy.io.packet.Packet;

/// The chat type is followed directly by a required formatted message.
public record ServerMessage(FormattedMessage message) implements Packet {

	// Chat is the only message type in this protocol version.
	private static final int CHAT_TYPE = 0;

	public ServerMessage {
		Objects.requireNonNull(message, "message");
	}

	public static ServerMessage deserialize(ByteBuf buf) {
		if (buf.readUnsignedByte() != CHAT_TYPE)
			throw new CorruptedFrameException("Invalid chat type");
		return new ServerMessage(FormattedMessageCodec.deserialize(buf));
	}

	@Override
	public int id() {
		return 210;
	}

	@Override
	public void serialize(ByteBuf buf) {
		buf.writeByte(CHAT_TYPE);
		FormattedMessageCodec.serialize(buf, message);
	}

}

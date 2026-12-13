package dev.onyxium.proxy.io.packet;

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.MessageToByteEncoder;

public class PacketEncoder extends MessageToByteEncoder<Packet> {

	/// Forward the complete frame once. The write owns a reference even if QUIC
	/// queues it beyond the inbound handler's automatic release.
	public static ChannelFuture writeAndFlush(Channel channel, Packet packet) {
		if (packet instanceof PacketFrame frame)
			return channel.writeAndFlush(frame.content().retain());
		return channel.writeAndFlush(packet);
	}

	@Override
	protected void encode(ChannelHandlerContext ctx, Packet packet, ByteBuf buf) throws Exception {
		switch (packet) {
			case UnknownPacket frame -> frame.serialize(buf);
			default -> {
				var lengthPosition = buf.writerIndex();
				buf.writeIntLE(-1);

				buf.writeIntLE(packet.id());
				packet.serialize(buf);

				buf.setIntLE(lengthPosition, buf.writerIndex() - lengthPosition - 8);
			}
		}
	}

}

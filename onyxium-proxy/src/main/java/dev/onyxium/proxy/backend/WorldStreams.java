package dev.onyxium.proxy.backend;

import java.nio.ByteOrder;
import java.util.function.Consumer;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.LengthFieldBasedFrameDecoder;
import io.netty.handler.codec.quic.QuicChannel;
import io.netty.handler.codec.quic.QuicStreamChannel;
import io.netty.handler.codec.quic.QuicStreamType;

import dev.onyxium.proxy.io.packet.PacketDecoder;

/// Hytale 0.8.1 uses stream 3 for chunks and 7 for the map. Keep these streams
/// open for the lifetime of the client, even when their upstreams go away.
final class WorldStreams {

	private final Pipe chunks = new Pipe(3, 139);

	private final Pipe map = new Pipe(7, 242);

	private final Consumer<String> fail;

	WorldStreams(QuicChannel client, Consumer<String> fail) {
		this.fail = fail;
		chunks.open(client);
		map.open(client);
	}

	void bind(QuicStreamChannel source) {
		if (source.streamId() == 3)
			chunks.bind(source);
		else if (source.streamId() == 7)
			map.bind(source);
		else
			source.close();
	}

	/// ClearChunks and ClearWorldMap must follow the last complete frame from
	/// the previous world on their respective streams, before any new frames.
	void reset() {
		chunks.reset();
		map.reset();
	}

	private final class Pipe extends ChannelInboundHandlerAdapter {

		private final long streamId;

		private final int clearPacket;

		private QuicStreamChannel source;

		private QuicStreamChannel target;

		Pipe(long streamId, int clearPacket) {
			this.streamId = streamId;
			this.clearPacket = clearPacket;
		}

		void open(QuicChannel client) {
			client.createStream(QuicStreamType.UNIDIRECTIONAL, this).addListener(result -> {
				if (!result.isSuccess()) {
					fail.accept("Could not open world stream.");
					return;
				}
				target = (QuicStreamChannel) result.getNow();
				if (target.streamId() != streamId) {
					fail.accept("Unexpected world stream ID.");
					return;
				}
				updateReads();
			});
		}

		void bind(QuicStreamChannel upstream) {
			source = upstream;
			// A raw relay could leave the client halfway through a chunk when we switch.
			upstream.pipeline()
				.addLast(
						new LengthFieldBasedFrameDecoder(ByteOrder.LITTLE_ENDIAN,
								PacketDecoder.FORWARDING_MAX_FRAME_SIZE + 8, 0, 4, 4, 0, true),
						new SimpleChannelInboundHandler<ByteBuf>() {
							@Override
							protected void channelRead0(ChannelHandlerContext context, ByteBuf frame) {
								if (source != upstream)
									return;
								send(frame.retain());
								updateReads();
							}

							@Override
							public void exceptionCaught(ChannelHandlerContext context, Throwable cause) {
								if (source == upstream)
									fail.accept("Invalid world stream.");
							}
						});
			updateReads();
		}

		void reset() {
			source = null;
			if (target != null)
				send(target.alloc().buffer(8).writeIntLE(0).writeIntLE(clearPacket));
		}

		void send(ByteBuf frame) {
			target.writeAndFlush(frame).addListener(result -> {
				if (!result.isSuccess())
					fail.accept("World stream write failed.");
			});
		}

		void updateReads() {
			if (source != null)
				source.config().setAutoRead(target != null && target.isWritable());
		}

		@Override
		public void channelWritabilityChanged(ChannelHandlerContext context) {
			updateReads();
			context.fireChannelWritabilityChanged();
		}

	}

}

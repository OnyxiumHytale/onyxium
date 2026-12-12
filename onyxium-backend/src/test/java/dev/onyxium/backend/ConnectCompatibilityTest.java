package dev.onyxium.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.foreign.MemorySegment;
import java.util.List;

import com.hypixel.hytale.protocol.packets.connection.Connect;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import dev.onyxium.proxy.io.packet.ClientType;
import dev.onyxium.proxy.io.packet.HostAddress;
import dev.onyxium.proxy.io.packet.PacketDecoder;
import dev.onyxium.proxy.io.packet.PacketEncoder;
import dev.onyxium.proxy.io.packet.ProtocolVersion;

@RunWith(Parameterized.class)
public class ConnectCompatibilityTest {

	@Parameterized.Parameter
	public int optionalFields;

	@Parameterized.Parameter(1)
	public long crc;

	@Parameterized.Parameter(2)
	public String language;

	@Parameterized.Parameter(3)
	public String clientVersion;

	// Vary CRC and string boundaries across the eight optional field layouts.
	@Parameterized.Parameters(name = "optionalFields={0}")
	public static List<Object[]> cases() {
		var current = ProtocolVersion.CURRENT.crc();
		return List.of(new Object[] { 0, 0L, "", "" }, new Object[] { 1, current, "en-US", "0.8.1" },
				new Object[] { 2, 0x7FFFFFFFL, "en-US", "0.8.1" }, new Object[] { 3, 0x80000000L, "en-US", "0.8.1" },
				new Object[] { 4, current, "", "0.8.1" }, new Object[] { 5, 0xFFFFFFFFL, "en-US", "0.8.1" },
				new Object[] { 6, current, "en-US", "0.8.1" },
				new Object[] { 7, current, "a".repeat(100), "v".repeat(20) });
	}

	@Test
	public void matchesHytaleConnectEncodingAndDecoding() {
		var identityToken = (optionalFields & 1) != 0 ? "a".repeat(8192) : null;
		var referralData = (optionalFields & 2) != 0 ? new byte[4096] : null;
		var referralSource = (optionalFields & 4) != 0 ? new HostAddress("source.example", (short) 5520) : null;
		var packet = new dev.onyxium.proxy.io.packet.auth.Connect(crc, ProtocolVersion.CURRENT.buildNumber(),
				clientVersion, ClientType.GAME, language, identityToken, referralData, referralSource);
		var hytale = new Connect((int) crc, packet.protocolBuildNumber(), packet.clientVersion(),
				com.hypixel.hytale.protocol.packets.connection.ClientType.Game, identityToken, language, referralData,
				referralSource == null ? null
						: new com.hypixel.hytale.protocol.HostAddress(referralSource.host(), referralSource.port()));
		var expected = new byte[hytale.computeSize()];
		hytale.serialize(MemorySegment.ofArray(expected), 0);
		var channel = new EmbeddedChannel(new PacketDecoder(), new PacketEncoder());
		try {
			assertThat(channel.writeOutbound(packet)).isTrue();
			var frame = (ByteBuf) channel.readOutbound();
			try {
				assertThat(frame.readIntLE()).isEqualTo(expected.length);
				assertThat(frame.readIntLE()).isEqualTo(hytale.getId());
				var actual = new byte[frame.readableBytes()];
				frame.readBytes(actual);
				assertThat(actual).containsExactly(expected);
			}
			finally {
				frame.release();
			}
			assertThat(channel.writeInbound(Unpooled.buffer().writeIntLE(expected.length))).isFalse();
			assertThat(channel.writeInbound(Unpooled.buffer().writeIntLE(hytale.getId()).writeBytes(expected)))
				.isTrue();
			var decoded = (dev.onyxium.proxy.io.packet.auth.Connect) channel.readInbound();
			assertThat(decoded).usingRecursiveComparison().isEqualTo(packet);
		}
		finally {
			channel.finishAndReleaseAll();
		}
	}

}

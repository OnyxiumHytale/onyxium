package dev.onyxium.proxy.io.packet.auth;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.CorruptedFrameException;
import org.junit.Test;

import dev.onyxium.proxy.io.packet.ClientType;
import dev.onyxium.proxy.io.packet.HostAddress;

public class ConnectTest {

	private static final int FIXED_PART_SIZE = 46;

	private static final String IDENTITY_TOKEN = "a".repeat(512);

	private static final byte[] REFERRAL_DATA = { 0x00, 0x7F, -0x80, -0x01, 0x2A };

	private static final HostAddress REFERRAL_SOURCE = new HostAddress("hub.onyxium.dev", (short) 5520);

	@Test
	public void leavesTheReaderIndexAtTheEndOfThePacket() {
		var buf = Unpooled.buffer();
		try {
			buf.writeZero(37).skipBytes(37);
			var packet = new Connect(1, 2, "1.0.0", ClientType.EDITOR, "en-US", IDENTITY_TOKEN, REFERRAL_DATA,
					REFERRAL_SOURCE);
			packet.serialize(buf);

			var end = buf.writerIndex();
			buf.writeInt(0xDEADBEEF);

			var decoded = Connect.deserialize(buf);

			assertEquals(ClientType.EDITOR, decoded.clientType());
			assertArrayEquals(REFERRAL_DATA, decoded.referralData());
			assertEquals(REFERRAL_SOURCE, decoded.referralSource());
			assertEquals(end, buf.readerIndex());
			assertEquals(0xDEADBEEF, buf.readInt());
		}
		finally {
			buf.release();
		}
	}

	@Test
	public void rejectsOffsetsPointingOutsideThePacket() {
		var buf = Unpooled.buffer();
		try {
			new Connect(0, 0, "1.0.0", ClientType.GAME, "en-US", null, null, null).serialize(buf);
			buf.setIntLE(FIXED_PART_SIZE - 12, Integer.MAX_VALUE);

			assertThrows(CorruptedFrameException.class, () -> Connect.deserialize(buf));
		}
		finally {
			buf.release();
		}
	}

}

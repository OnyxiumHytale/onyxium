package dev.onyxium.proxy.io.packet.player;

import java.util.List;
import java.util.Map;

import com.github.luben.zstd.Zstd;
import com.nimbusds.jose.util.JSONObjectUtils;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import org.jetbrains.annotations.Nullable;

import dev.onyxium.proxy.api.ui.CustomHud;
import dev.onyxium.proxy.io.packet.Packet;
import dev.onyxium.proxy.io.packet.VarInts;
import dev.onyxium.proxy.util.NettyUtil;

/// A layout replaces a layer, Set alone patches it, and a null command list
/// removes it. All three operations target just the given HUD ID.
public record CustomHudPacket(String hudId, int zOrder, @Nullable CustomHud layout,
		List<CustomHud.Property> properties) implements Packet {

	private static final int APPEND = 0;

	private static final int APPEND_INLINE = 1;

	private static final int SET = 5;

	public CustomHudPacket(String hudId, @Nullable CustomHud hud) {
		this(hudId, hud == null ? 0 : hud.zOrder(), hud, hud == null ? List.of() : hud.properties());
	}

	@Override
	public int id() {
		return 217;
	}

	@Override
	public void serialize(ByteBuf buf) {
		var payload = Unpooled.buffer();
		try {
			var count = properties.size() + (layout == null ? 0 : 1);
			payload.writeBoolean(count > 0);
			payload.writeIntLE(zOrder);
			payload.writeBoolean(layout != null || count == 0);
			payload.writeIntLE(0);
			var commandsOffset = payload.writerIndex();
			payload.writeIntLE(-1);
			var start = payload.writerIndex();
			NettyUtil.writeVarString(payload, hudId, 4_096_000);
			if (count > 0) {
				payload.setIntLE(commandsOffset, payload.writerIndex() - start);
				VarInts.write(payload, count);
				if (layout != null)
					writeCommand(payload, layout.inline() ? APPEND_INLINE : APPEND, null, null, layout.document());
				for (var property : properties) {
					// Hytale wraps scalar values under "0" in a JSON document.
					var data = JSONObjectUtils.toJSONString(Map.of("0", property.value()));
					writeCommand(payload, SET, property.selector(), data, null);
				}
			}
			buf.writeBytes(Zstd.compress(ByteBufUtil.getBytes(payload), 1));
		}
		finally {
			payload.release();
		}
	}

	private static void writeCommand(ByteBuf buf, int type, String selector, String data, String text) {
		buf.writeByte((selector == null ? 0 : 1) | (data == null ? 0 : 2) | (text == null ? 0 : 4));
		buf.writeByte(type);
		var offsets = buf.writerIndex();
		buf.writeZero(12);
		var start = buf.writerIndex();
		writeField(buf, offsets, start, selector);
		writeField(buf, offsets + 4, start, data);
		writeField(buf, offsets + 8, start, text);
	}

	private static void writeField(ByteBuf buf, int offset, int start, @Nullable String value) {
		buf.setIntLE(offset, value == null ? -1 : buf.writerIndex() - start);
		if (value != null)
			NettyUtil.writeVarString(buf, value, 4_096_000);
	}

}

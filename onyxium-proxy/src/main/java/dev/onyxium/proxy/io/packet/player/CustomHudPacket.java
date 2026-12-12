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

/// Hytale applies the clear flag before executing commands. Clear with a layout
/// replaces a layer. Clear without a command array removes it.
public record CustomHudPacket(String hudId, int zOrder, @Nullable CustomHud layout,
		List<CustomHud.Property> properties) implements Packet {

	private static final int APPEND = 0;

	private static final int APPEND_INLINE = 1;

	private static final int SET = 5;

	public static CustomHudPacket show(String hudId, CustomHud hud) {
		return new CustomHudPacket(hudId, hud.zOrder(), hud, hud.properties());
	}

	public static CustomHudPacket update(String hudId, int zOrder, CustomHud.Property property) {
		return new CustomHudPacket(hudId, zOrder, null, List.of(property));
	}

	public static CustomHudPacket remove(String hudId) {
		return new CustomHudPacket(hudId, 0, null, List.of());
	}

	@Override
	public int id() {
		return 217;
	}

	@Override
	public void serialize(ByteBuf buf) {
		var payload = Unpooled.buffer();
		try {
			var hasCommands = layout != null || !properties.isEmpty();
			var clear = layout != null || !hasCommands;
			payload.writeBoolean(hasCommands);
			payload.writeIntLE(zOrder);
			payload.writeBoolean(clear);
			payload.writeIntLE(0); // HUD ID starts at the first variable field.
			var commandsOffset = payload.writerIndex();
			payload.writeIntLE(-1);
			var start = payload.writerIndex();
			NettyUtil.writeVarString(payload, hudId, 4_096_000);
			if (hasCommands) {
				payload.setIntLE(commandsOffset, payload.writerIndex() - start);
				writeCommands(payload);
			}
			buf.writeBytes(Zstd.compress(ByteBufUtil.getBytes(payload), 1));
		}
		finally {
			payload.release();
		}
	}

	private void writeCommands(ByteBuf buf) {
		VarInts.write(buf, properties.size() + (layout == null ? 0 : 1));
		if (layout != null)
			writeCommand(buf, layout.inline() ? APPEND_INLINE : APPEND, null, null, layout.document());
		for (var property : properties) {
			// Hytale reads the scalar from the "0" field of a JSON document.
			var data = JSONObjectUtils.toJSONString(Map.of("0", property.value()));
			writeCommand(buf, SET, property.selector(), data, null);
		}
	}

	private static void writeCommand(ByteBuf buf, int type, @Nullable String selector, @Nullable String data,
			@Nullable String text) {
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

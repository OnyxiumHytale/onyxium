package dev.onyxium.proxy.backend;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Map;
import java.util.function.Supplier;

import com.github.luben.zstd.Zstd;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;

import dev.onyxium.proxy.api.ProxyServer;
import dev.onyxium.proxy.api.command.CommandSource;
import dev.onyxium.proxy.io.packet.UnknownPacket;
import dev.onyxium.proxy.io.packet.VarInts;
import dev.onyxium.proxy.util.NettyUtil;

record CommandTreeCodec(UnknownPacket packet, Map<String, Supplier<Collection<String>>> values) {

	static final int ID = 238;

	private static final int MAX_STRING = 4_096_000;

	private static final int HEADER = 42;

	static final int REQUEST = 239;

	private static final int RESPONSE = 247;

	private static final int MAX_VALUES = 150;

	/// Leave backend argument types untouched. Only answer IDs advertised to this player.
	Supplier<UnknownPacket> request(ByteBuf input) {
		var start = input.readerIndex();
		if (input.readableBytes() < 9 || (input.getByte(start) & 1) == 0 || input.getIntLE(start + 1) != 0) {
			return null;
		}
		input.skipBytes(9);
		var id = NettyUtil.readVarString(input, 512);
		var choices = values.get(id);
		if (choices == null) {
			return null;
		}
		var partial = (input.getByte(start) & 2) == 0 ? "" : NettyUtil.readVarString(input, 1024);
		return () -> answer(id, partial, choices.get());
	}

	private static UnknownPacket answer(String id, String partial, Collection<String> choices) {
		var matches = choices.stream()
			.filter(value -> value.regionMatches(true, 0, partial, 0, partial.length()))
			.limit(MAX_VALUES + 1)
			.sorted(String.CASE_INSENSITIVE_ORDER)
			.toList();
		var count = Math.min(MAX_VALUES, matches.size());
		var buf = Unpooled.buffer();
		try {
			// A filtered result must not replace the full set in the client cache.
			buf.writeByte(7).writeBoolean(partial.isEmpty() && matches.size() <= MAX_VALUES).writeZero(12);
			string(buf, id);
			buf.setIntLE(6, buf.writerIndex() - 14);
			strings(buf, matches.subList(0, count));
			buf.setIntLE(10, buf.writerIndex() - 14);
			VarInts.write(buf, count);
			buf.writeZero(count);
			return SwitchSetup.frame(RESPONSE, ByteBufUtil.getBytes(buf));
		}
		finally {
			buf.release();
		}
	}

	static CommandTreeCodec merge(UnknownPacket packet, ProxyServer proxy, CommandSource source) {
		var tree = CommandCompletions.build(proxy, source);
		var root = tree.root;
		var input = Unpooled.wrappedBuffer(BackendAssets.decompress(packet));
		var entries = Unpooled.buffer();
		var output = Unpooled.buffer();
		try {
			var count = (input.readUnsignedByte() & 1) == 0 ? 0 : VarInts.read(input);
			var total = root.children.size();
			var dispatcher = proxy.commandDispatcher();
			for (var i = 0; i < count; i++) {
				var start = input.readerIndex();
				var flags = input.readUnsignedShortLE();
				input.skipBytes(40);
				var name = (flags & 1) == 0 ? "" : NettyUtil.readVarString(input, MAX_STRING);
				var aliasesStart = input.readerIndex();
				var aliases = (flags & 2) == 0 ? 0 : VarInts.read(input);
				var kept = new ArrayList<String>();
				for (var alias = 0; alias < aliases; alias++) {
					var value = NettyUtil.readVarString(input, MAX_STRING);
					if (!dispatcher.hasCommand(value)) {
						kept.add(value);
					}
				}
				var aliasesEnd = input.readerIndex();
				skipTail(input, start, flags, 0);
				if (dispatcher.hasCommand(name)) {
					continue;
				}
				total++;
				if (kept.size() == aliases) {
					entries.writeBytes(input, start, input.readerIndex() - start);
				}
				else {
					var base = entries.writerIndex();
					entries.writeBytes(input, start, aliasesStart - start);
					strings(entries, kept);
					var removed = aliasesEnd - start - (entries.writerIndex() - base);
					for (var field = 2; field < 10; field++) {
						if ((flags & (1 << field)) != 0) {
							var index = base + 2 + field * 4;
							entries.setIntLE(index, entries.getIntLE(index) - removed);
						}
					}
					entries.writeBytes(input, aliasesEnd, input.readerIndex() - aliasesEnd);
				}
			}
			if (input.isReadable() || count < 0) {
				throw new IllegalArgumentException("Invalid command tree");
			}
			output.writeByte(1);
			VarInts.write(output, total);
			output.writeBytes(entries);
			for (var child : root.children.values()) {
				write(output, child);
			}
			return new CommandTreeCodec(SwitchSetup.frame(ID, Zstd.compress(ByteBufUtil.getBytes(output), 1)),
					tree.values);
		}
		finally {
			input.release();
			entries.release();
			output.release();
		}
	}

	// Entries have offsets but no length. Jump to the last present field and
	// walk only that field to locate the next root, preserving all other bytes.
	private static void skipTail(ByteBuf buf, int start, int flags, int depth) {
		if (depth > 64) {
			throw new IllegalArgumentException("Command tree too deep");
		}
		var field = 31 - Integer.numberOfLeadingZeros(flags);
		if (field < 2) {
			return;
		}
		NettyUtil.seekToField(buf, start + HEADER, buf.getIntLE(start + 2 + 4 * field));
		if (field <= 3) {
			skipString(buf);
			return;
		}
		var count = VarInts.read(buf);
		for (var i = 0; i < count; i++) {
			switch (field) {
				case 4 -> skipVariant(buf);
				case 5 -> {
					var child = buf.readerIndex();
					var bits = buf.readUnsignedShortLE();
					buf.skipBytes(40);
					if ((bits & 1) != 0) {
						skipString(buf);
					}
					if ((bits & 2) != 0) {
						skipStrings(buf);
					}
					skipTail(buf, child, bits, depth + 1);
				}
				case 6 -> skipString(buf);
				case 7 -> skipFields(buf, 21);
				case 8 -> skipFields(buf, 17);
				case 9 -> skipFields(buf, 9);
				default -> throw new IllegalArgumentException("Unknown command field");
			}
		}
	}

	private static void skipVariant(ByteBuf buf) {
		var flags = buf.readUnsignedByte();
		buf.skipBytes(20);
		for (var field = 0; field < 5; field++) {
			if ((flags & (1 << field)) == 0) {
				continue;
			}
			if (field == 1 || field == 3) {
				var count = VarInts.read(buf);
				for (var i = 0; i < count; i++) {
					skipFields(buf, field == 1 ? 21 : 9);
				}
			}
			else {
				skipString(buf);
			}
		}
	}

	private static void skipFields(ByteBuf buf, int header) {
		var count = Integer.bitCount(buf.readUnsignedByte());
		buf.skipBytes(header - 1);
		for (var i = 0; i < count; i++) {
			skipString(buf);
		}
	}

	private static void skipStrings(ByteBuf buf) {
		var count = VarInts.read(buf);
		for (var i = 0; i < count; i++) {
			skipString(buf);
		}
	}

	private static void skipString(ByteBuf buf) {
		buf.skipBytes(VarInts.read(buf));
	}

	private static void write(ByteBuf buf, CommandCompletions.Node node) {
		var start = buf.writerIndex();
		buf.writeShortLE(0x1ff).writeZero(36).writeIntLE(-1);
		string(buf, node.name);
		offset(buf, start, 1);
		strings(buf, node.aliases);
		offset(buf, start, 2);
		string(buf, node.prefix + (node.hint.isEmpty() ? "" : " " + node.hint));
		offset(buf, start, 3);
		string(buf, node.description);
		offset(buf, start, 4);
		VarInts.write(buf, 0);
		offset(buf, start, 5);
		VarInts.write(buf, node.children.size());
		for (var child : node.children.values()) {
			write(buf, child);
		}
		offset(buf, start, 6);
		VarInts.write(buf, node.children.size());
		for (var child : node.children.values()) {
			string(buf, child.hint());
		}
		offset(buf, start, 7);
		VarInts.write(buf, node.arguments.size());
		for (var argument : node.arguments) {
			var base = buf.writerIndex();
			buf.writeByte(argument.typeId() == null ? 1 : 3)
				.writeIntLE(1)
				.writeIntLE(0)
				.writeIntLE(-1)
				.writeIntLE(-1)
				.writeIntLE(-1);
			string(buf, argument.name());
			if (argument.typeId() != null) {
				buf.setIntLE(base + 9, buf.writerIndex() - base - 21);
				string(buf, argument.typeId());
			}
		}
		offset(buf, start, 8);
		VarInts.write(buf, 0);
	}

	private static void offset(ByteBuf buf, int start, int field) {
		buf.setIntLE(start + 2 + 4 * field, buf.writerIndex() - start - HEADER);
	}

	private static void strings(ByteBuf buf, Collection<String> values) {
		VarInts.write(buf, values.size());
		for (var value : values) {
			string(buf, value);
		}
	}

	private static void string(ByteBuf buf, String value) {
		NettyUtil.writeVarString(buf, value, MAX_STRING);
	}

}

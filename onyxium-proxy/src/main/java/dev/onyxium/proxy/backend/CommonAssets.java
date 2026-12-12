package dev.onyxium.proxy.backend;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import com.github.luben.zstd.Zstd;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

import dev.onyxium.proxy.io.packet.PacketDecoder;
import dev.onyxium.proxy.io.packet.UnknownPacket;
import dev.onyxium.proxy.io.packet.VarInts;

/// WorldSettings describes the files the client has after login, including
/// cache hits. Keep the compressed snapshot and only track subsequent edits.
final class CommonAssets {

	static final int WORLD_SETTINGS = 20;

	private static final int REQUEST = 23;

	static final int INITIALIZE = 24;

	static final int PART = 25;

	static final int FINALIZE = 26;

	static final int REMOVE = 27;

	private static final int REBUILD = 28;

	private UnknownPacket settings;

	private final Map<String, String> edits = new HashMap<>();

	void settings(UnknownPacket packet) {
		settings = packet;
	}

	void edited(UnknownPacket packet) {
		var buf = Unpooled.wrappedBuffer(packet.bytes());
		try {
			buf.skipBytes(8);
			if (packet.id() == INITIALIZE) {
				buf.skipBytes(4);
				var file = readFile(buf);
				edits.put(file.name, file.hash);
			}
			else {
				for (var file : readFiles(buf))
					edits.put(file.name, "");
			}
		}
		finally {
			buf.release();
		}
	}

	/// Compare paths as well as hashes. Two packs can override the same name,
	/// or use the same bytes under different names.
	CompletableFuture<Transfer> changesFrom(CommonAssets previous) {
		var source = previous.settings;
		var target = settings;
		var changes = Map.copyOf(previous.edits);
		return CompletableFuture.supplyAsync(() -> {
			if (changes.isEmpty() && target.sameContent(source))
				return new Transfer(files(REQUEST, List.of()), List.of(), null);
			var known = new HashMap<String, String>();
			for (var file : manifest(source))
				known.put(file.name, file.hash);
			changes.forEach((name, hash) -> {
				if (hash.isEmpty())
					known.remove(name);
				else
					known.put(name, hash);
			});

			var missing = new ArrayList<Asset>();
			for (var file : manifest(target)) {
				if (!file.hash.equals(known.remove(file.name)))
					missing.add(file);
			}
			var removed = new ArrayList<Asset>();
			known.forEach((name, hash) -> removed.add(new Asset(name, hash)));
			return new Transfer(files(REQUEST, missing), missing, removed.isEmpty() ? null : files(REMOVE, removed));
		});
	}

	private record Asset(String name, String hash) {
		int initialize(UnknownPacket frame, List<UnknownPacket> updates) {
			if (frame.id() != INITIALIZE)
				throw new IllegalArgumentException("Expected AssetInitialize");
			var buf = Unpooled.buffer().writeBytes(frame.bytes());
			try {
				buf.skipBytes(8);
				int size = buf.readIntLE();
				var actual = readFile(buf);
				if (size < 0 || buf.isReadable() || !hash.equals(actual.hash))
					throw new IllegalArgumentException("Unexpected common asset");
				if (!name.equals(actual.name)) {
					buf.clear().writeIntLE(size);
					write(buf);
					var header = new byte[buf.readableBytes()];
					buf.readBytes(header);
					frame = SwitchSetup.frame(INITIALIZE, header);
				}
				updates.add(frame);
				return size;
			}
			finally {
				buf.release();
			}
		}

		void write(ByteBuf buf) {
			buf.writeCharSequence(hash, StandardCharsets.US_ASCII);
			var path = name.getBytes(StandardCharsets.UTF_8);
			VarInts.write(buf, path.length);
			buf.writeBytes(path);
		}
	}

	private static List<Asset> manifest(UnknownPacket packet) {
		var buf = Unpooled.wrappedBuffer(BackendAssets.decompress(packet));
		try {
			return readFiles(buf);
		}
		finally {
			buf.release();
		}
	}

	private static List<Asset> readFiles(ByteBuf buf) {
		int count = switch (buf.readUnsignedByte()) {
			case 0 -> 0;
			case 1 -> VarInts.read(buf);
			default -> throw new IllegalArgumentException("Invalid common asset array");
		};
		if (count < 0 || count > buf.readableBytes() / 65)
			throw new IllegalArgumentException("Invalid common asset count");
		var files = new ArrayList<Asset>(count);
		for (int i = 0; i < count; i++)
			files.add(readFile(buf));
		if (buf.isReadable())
			throw new IllegalArgumentException("Unexpected common asset data");
		return files;
	}

	private static Asset readFile(ByteBuf buf) {
		var hash = buf.readCharSequence(64, StandardCharsets.US_ASCII).toString();
		int length = VarInts.read(buf);
		if (length <= 0 || length > 2048)
			throw new IllegalArgumentException("Invalid asset path length");
		return new Asset(buf.readCharSequence(length, StandardCharsets.UTF_8).toString(), hash);
	}

	/// RequestAssets and RemoveAssets share the same array layout. A null
	/// request means every file, so an empty request must still set the presence bit.
	private static UnknownPacket files(int id, List<Asset> files) {
		var buf = Unpooled.buffer();
		try {
			buf.writeByte(1);
			VarInts.write(buf, files.size());
			files.forEach(file -> file.write(buf));
			var payload = new byte[buf.readableBytes()];
			buf.readBytes(payload);
			if (id == REQUEST)
				payload = Zstd.compress(payload, 1);
			if (payload.length > PacketDecoder.FORWARDING_MAX_FRAME_SIZE)
				throw new IllegalArgumentException("Common asset list too large");
			return SwitchSetup.frame(id, payload);
		}
		finally {
			buf.release();
		}
	}

	/// Check the complete response before committing the switch. The backend
	/// looks files up by hash, so restore the requested path for shared content.
	record Transfer(UnknownPacket request, List<Asset> missing, UnknownPacket remove) {
		void appendTo(List<UnknownPacket> updates, List<UnknownPacket> frames) {
			if (remove != null)
				updates.add(remove);
			var iterator = frames.iterator();
			for (var file : missing) {
				long remaining = file.initialize(iterator.next(), updates);
				var digest = sha256();
				var frame = iterator.next();
				while (frame.id() == PART) {
					remaining -= hashPart(frame, digest);
					updates.add(frame);
					frame = iterator.next();
				}
				if (frame.id() != FINALIZE || remaining != 0
						|| !HexFormat.of().formatHex(digest.digest()).equals(file.hash))
					throw new IllegalArgumentException("Incomplete or corrupt common asset");
				updates.add(frame);
			}
			if (iterator.hasNext())
				throw new IllegalArgumentException("Unrequested common asset");
			if (remove != null || !missing.isEmpty())
				updates.add(SwitchSetup.frame(REBUILD));
		}

		private static int hashPart(UnknownPacket frame, MessageDigest digest) {
			var data = BackendAssets.decompress(frame);
			var part = Unpooled.wrappedBuffer(data);
			try {
				if (part.readUnsignedByte() != 1 || VarInts.read(part) != part.readableBytes())
					throw new IllegalArgumentException("Invalid common asset part");
				digest.update(data, part.readerIndex(), part.readableBytes());
				return part.readableBytes();
			}
			finally {
				part.release();
			}
		}

		private static MessageDigest sha256() {
			try {
				return MessageDigest.getInstance("SHA-256");
			}
			catch (NoSuchAlgorithmException e) {
				throw new IllegalStateException(e);
			}
		}
	}

}

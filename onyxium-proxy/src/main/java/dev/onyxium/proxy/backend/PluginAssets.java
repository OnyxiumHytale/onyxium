package dev.onyxium.proxy.backend;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import com.github.luben.zstd.Zstd;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;

import dev.onyxium.proxy.backend.CommonAssets.Asset;
import dev.onyxium.proxy.io.packet.UnknownPacket;
import dev.onyxium.proxy.io.packet.VarInts;

/// UI resources belong to the client connection. They appear in the login
/// manifest only, so a backend switch never requests or removes them.
final class PluginAssets {

	private static final int PART_SIZE = 2_621_440;

	private final Map<Asset, List<UnknownPacket>> resources = new LinkedHashMap<>();

	PluginAssets(List<Path> jars) {
		var names = new HashSet<String>();
		for (var path : jars) {
			try (var jar = new JarFile(path.toFile())) {
				var entries = jar.entries();
				while (entries.hasMoreElements()) {
					var entry = entries.nextElement();
					if (entry.isDirectory() || !entry.getName().startsWith("Common/UI/Custom/"))
						continue;
					var name = entry.getName().substring("Common/".length());
					if (!names.add(name))
						throw new IllegalArgumentException("Duplicate plugin UI asset: " + name);
					load(jar, entry, name);
				}
			}
			catch (IOException e) {
				throw new UncheckedIOException("Could not load UI assets from " + path, e);
			}
		}
	}

	/// Prepare the packets once at startup so logins share the compressed data.
	private void load(JarFile jar, JarEntry entry, String name) throws IOException {
		if (name.contains("../") || name.contains("\\") || name.getBytes(StandardCharsets.UTF_8).length > 512)
			throw new IllegalArgumentException("Invalid UI asset path: " + name);
		try (var input = jar.getInputStream(entry)) {
			var bytes = input.readAllBytes();
			var hash = HexFormat.of().formatHex(CommonAssets.sha256().digest(bytes));
			var asset = new Asset(name, hash);
			resources.put(asset, packets(asset, bytes));
		}
	}

	boolean isEmpty() {
		return resources.isEmpty();
	}

	UnknownPacket advertise(UnknownPacket settings) {
		var files = CommonAssets.manifest(settings);
		files.addAll(resources.keySet());
		return CommonAssets.files(CommonAssets.WORLD_SETTINGS, files);
	}

	/// The worker only selects prebuilt packets. The connection owns their delivery.
	record Response(List<UnknownPacket> local, UnknownPacket upstream) {
	}

	/// A null request asks for every file, an empty array asks for none.
	Response prepare(UnknownPacket request) {
		var local = new ArrayList<UnknownPacket>();
		var data = BackendAssets.decompress(request);
		if (data.length == 1 && data[0] == 0) {
			resources.values().forEach(local::addAll);
			return new Response(local, request);
		}
		var buf = Unpooled.wrappedBuffer(data);
		try {
			var requested = CommonAssets.readFiles(buf);
			var sent = new HashSet<Asset>();
			for (var asset : requested) {
				var frames = resources.get(asset);
				if (frames != null && sent.add(asset))
					local.addAll(frames);
			}
			if (sent.isEmpty())
				return new Response(local, request);
			requested.removeIf(sent::contains);
			// The backend only triggers a rebuild when it sends files of its own.
			if (requested.isEmpty())
				local.add(SwitchSetup.frame(CommonAssets.REBUILD));
			return new Response(local, CommonAssets.files(CommonAssets.REQUEST, requested));
		}
		finally {
			buf.release();
		}
	}

	private static List<UnknownPacket> packets(Asset file, byte[] bytes) {
		var frames = new ArrayList<UnknownPacket>();
		var buf = Unpooled.buffer();
		try {
			buf.writeIntLE(bytes.length);
			file.write(buf);
			frames.add(SwitchSetup.frame(CommonAssets.INITIALIZE, ByteBufUtil.getBytes(buf)));
			for (int offset = 0; offset < bytes.length; offset += PART_SIZE) {
				var length = Math.min(PART_SIZE, bytes.length - offset);
				buf.clear().writeByte(1);
				VarInts.write(buf, length);
				buf.writeBytes(bytes, offset, length);
				frames.add(SwitchSetup.frame(CommonAssets.PART, Zstd.compress(ByteBufUtil.getBytes(buf), 1)));
			}
			frames.add(SwitchSetup.frame(CommonAssets.FINALIZE));
			return frames;
		}
		finally {
			buf.release();
		}
	}

}

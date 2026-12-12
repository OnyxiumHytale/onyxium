package dev.onyxium.proxy.api.ui;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.jetbrains.annotations.NotNull;

/// A Hytale HUD backed by inline markup or a bundled [#fromFile(String)] layout.
/// Higher layers draw above lower custom HUDs. Bind dynamic values with [#set].
public record CustomHud(@NotNull String document, int zOrder, @NotNull List<Property> properties, boolean inline) {

	public CustomHud {
		Objects.requireNonNull(document, "document");
		if (document.isBlank() || document.getBytes(StandardCharsets.UTF_8).length > 4_096_000)
			throw new IllegalArgumentException("Expected a non-empty HUD document of at most 4096000 UTF-8 bytes");
		if (!inline && (!document.endsWith(".ui") || document.startsWith("/") || document.contains("\\")
				|| document.contains("../")))
			throw new IllegalArgumentException("Expected a .ui path relative to Common/UI/Custom/");
		properties = List.copyOf(properties);
	}

	public CustomHud(@NotNull String document, int zOrder, @NotNull List<Property> properties) {
		this(document, zOrder, properties, true);
	}

	public CustomHud(@NotNull String document, int zOrder) {
		this(document, zOrder, List.of());
	}

	public CustomHud(@NotNull String document) {
		this(document, 0);
	}

	/// Loads a client asset relative to `Common/UI/Custom/` in the plugin JAR.
	public static CustomHud fromFile(@NotNull String path) {
		return fromFile(path, 0);
	}

	/// Loads a bundled layout at the given layer order. Texture paths inside
	/// the file resolve relative to the layout's directory.
	public static CustomHud fromFile(@NotNull String path, int zOrder) {
		return new CustomHud(path, zOrder, List.of(), false);
	}

	/// Returns a copy with a property applied after the layout loads. For example,
	/// `hud.set("#Destination.Text", "Joining survival")`.
	public CustomHud set(@NotNull String selector, @NotNull Object value) {
		var entries = new ArrayList<>(properties);
		entries.add(new Property(selector, value));
		return new CustomHud(document, zOrder, entries, inline);
	}

	/// A Hytale property selector and its scalar value, in command order.
	public record Property(@NotNull String selector, @NotNull Object value) {

		public Property {
			if (selector.isBlank())
				throw new IllegalArgumentException("Expected a HUD property selector");
			var supported = switch (value) {
				case String _, Boolean _, Integer _ -> true;
				case Float f -> Float.isFinite(f);
				case Double d -> Double.isFinite(d);
				default -> false;
			};
			if (!supported)
				throw new IllegalArgumentException("Expected a string, boolean, int or finite float or double");
		}

	}

}

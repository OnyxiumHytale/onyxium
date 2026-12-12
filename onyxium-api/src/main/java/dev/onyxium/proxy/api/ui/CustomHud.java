package dev.onyxium.proxy.api.ui;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.jetbrains.annotations.NotNull;

/// An immutable Hytale layout and the properties to apply when it opens.
/// Share a layout across players and use [#set] to supply each player's values.
///
/// ```java
/// var status = CustomHud.fromFile("MyPlugin/Status.ui");
/// player.showHud("myplugin.status", status.set("#Name.Text", player.username()));
/// ```
///
/// @param document inline markup or a path relative to `Common/UI/Custom/`
/// @param zOrder higher values draw above lower custom HUDs
/// @param properties property changes in the order the client applies them
/// @param inline `true` for markup, `false` for a bundled layout
/// @see dev.onyxium.proxy.api.player.Player#showHud(String, CustomHud)
/// @see dev.onyxium.proxy.api.event.BackendPreConnectEvent#setTransitionHud(CustomHud)
public record CustomHud(@NotNull String document, int zOrder, @NotNull List<Property> properties, boolean inline) {

	/// Use [#fromFile(String, int)] for a bundled layout or [#CustomHud(String, int)]
	/// for inline markup. The client parses the layout when it opens.
	public CustomHud {
		Objects.requireNonNull(document, "document");
		if (document.isBlank() || document.getBytes(StandardCharsets.UTF_8).length > 4_096_000)
			throw new IllegalArgumentException("Expected a non-empty HUD document of at most 4096000 UTF-8 bytes");
		if (!inline && (!document.endsWith(".ui") || document.startsWith("/") || document.contains("\\")
				|| document.contains("../")))
			throw new IllegalArgumentException("Expected a .ui path relative to Common/UI/Custom/");
		properties = List.copyOf(properties);
	}

	/// Creates an inline layout and copies its initial property changes.
	public CustomHud(@NotNull String document, int zOrder, @NotNull List<Property> properties) {
		this(document, zOrder, properties, true);
	}

	/// Accepts inline Hytale UI markup. Higher layers draw above lower ones.
	public CustomHud(@NotNull String document, int zOrder) {
		this(document, zOrder, List.of());
	}

	/// Creates an inline layout at `zOrder` zero.
	public CustomHud(@NotNull String document) {
		this(document, 0);
	}

	/// References a [bundled layout][#fromFile(String, int)] at `zOrder` zero.
	public static CustomHud fromFile(@NotNull String path) {
		return fromFile(path, 0);
	}

	/// References a layout in a proxy plugin JAR. For `"MyPlugin/Status.ui"`, put
	/// the file in `src/main/resources/Common/UI/Custom/MyPlugin/Status.ui`.
	/// Texture paths inside the layout resolve relative to the file.
	///
	/// Onyxium offers every file under `Common/UI/Custom/` to clients at login.
	/// Use a unique folder for your plugin and keep private files elsewhere.
	/// This method checks the path syntax only.
	public static CustomHud fromFile(@NotNull String path, int zOrder) {
		return new CustomHud(path, zOrder, List.of(), false);
	}

	/// Returns a copy with one more property change. The client applies these in
	/// order after loading the layout. To change a HUD already on screen, call
	/// [Player.updateHud][dev.onyxium.proxy.api.player.Player#updateHud] instead.
	///
	/// @param selector the target element and property, such as `#Destination.Text`
	/// @param value a string, boolean, int, finite float or finite double
	/// @throws IllegalArgumentException for a blank selector or unsupported value
	public CustomHud set(@NotNull String selector, @NotNull Object value) {
		var entries = new ArrayList<>(properties);
		entries.add(new Property(selector, value));
		return new CustomHud(document, zOrder, entries, inline);
	}

	/// A single property change. The client resolves the selector against the layout,
	/// so the property must exist and accept the supplied value type.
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

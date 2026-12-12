package dev.onyxium.proxy.api.plugin;

import module java.base;

/// Metadata read from a plugin JAR's root `onyxium.json` resource to identify its
/// entry class, authors, and startup order. Proxy internals can also register this
/// record alongside an already constructed [Plugin].
///
/// Dependencies are required plugin IDs. Their load and enable callbacks run before
/// this plugin's corresponding callbacks, and their cleanup runs afterward. Missing
/// dependencies or dependency cycles prevent startup before any callback is invoked.
/// The dependency list is copied so callers cannot change the registered graph later.
///
/// @param id case-sensitive identity used for lookups and dependency declarations
/// @param version descriptive plugin version; no version constraints are evaluated
/// @param main FQN of the entry class, such as `dev.onyxium.plugin.WelcomePlugin`
/// @param authors names of the plugin's authors; at least one nonblank name is required
/// @param dependencies required plugin IDs, empty when omitted
/// @param optionalDependencies available plugins to load first and share classes with.
/// Missing entries and edges that would introduce a cycle are ignored. Check
/// [PluginService#isEnabled(String)] before using optional integrations.
public record PluginManifest(String id, String version, String main, List<String> authors, List<String> dependencies,
		List<String> optionalDependencies) {

	public static final String RESOURCE_NAME = "onyxium.json";

	public PluginManifest(String id, String version, String main, List<String> authors) {
		this(id, version, main, authors, List.of());
	}

	public PluginManifest(String id, String version, String main, List<String> authors, List<String> dependencies) {
		this(id, version, main, authors, dependencies, List.of());
	}

	public PluginManifest {
		requireText(id, "id");
		requireDirectoryName(id);
		requireText(version, "version");
		requireText(main, "main");
		if (authors == null || authors.isEmpty()) {
			throw new IllegalArgumentException("Plugin author must contain at least one name");
		}
		for (var name : authors) {
			requireText(name, "author name");
		}
		authors = List.copyOf(authors);
		dependencies = dependencies == null ? List.of() : List.copyOf(dependencies);
		optionalDependencies = optionalDependencies == null ? List.of() : List.copyOf(optionalDependencies);
		var all = Stream.concat(dependencies.stream(), optionalDependencies.stream()).toList();
		for (var dependency : all) {
			requireText(dependency, "dependency");
		}
		if (all.contains(id)) {
			throw new IllegalArgumentException("Plugin '" + id + "' cannot depend on itself");
		}
		if (all.stream().distinct().count() != all.size()) {
			throw new IllegalArgumentException("Plugin '" + id + "' has duplicate dependencies");
		}
	}

	/// IDs also name data directories, so they must not resolve outside the plugins directory.
	static void requireDirectoryName(String id) {
		if (!isDirectoryName(id)) {
			throw new IllegalArgumentException("Plugin id must be a single directory name");
		}
	}

	static boolean isDirectoryName(String id) {
		var path = Path.of(id);
		return path.getRoot() == null && path.getNameCount() == 1 && !id.equals(".") && !id.equals("..") && !id.contains("/") && !id.contains("\\");
	}

	static void requireText(String value, String field) {
		if (value == null || value.isBlank() || !value.equals(value.strip())) {
			throw new IllegalArgumentException("Plugin " + field + " must be nonblank without surrounding whitespace");
		}
	}

}

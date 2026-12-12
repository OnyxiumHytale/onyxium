# Writing proxy plugins

A plugin adds behavior to Onyxium, such as commands, event handlers, or integration with another service. It extends `Plugin` and receives `ProxyServer` through its constructor. That proxy instance gives it access to commands, events, players, networking, the console, and other plugins.

On startup, Onyxium creates the `plugins` directory if needed and scans its top level for JAR files. It reads each JAR's manifest, checks dependencies, and constructs and starts the plugins before opening the network listener. Each JAR gets its own class loader. Data subdirectories and non-JAR files are ignored; there is no runtime rescan or hot reload.

## Installing a plugin

Run `./gradlew :onyxium-example-plugin:jar` to package the example in `onyxium-example-plugin/build/libs/`. The optional `task run:proxy` shortcut starts the local proxy with both the example and permissions plugins.

1. Extend `Plugin` with a public entry class and a public constructor accepting `ProxyServer`. The proxy supplies its API instance when constructing the plugin.
2. Put `onyxium.json` in the JAR root, usually by placing it in `src/main/resources` in your project.
3. Compile against the Onyxium API as a provided dependency. Bundle private libraries into the plugin JAR; JAR manifest `Class-Path` entries are unsupported.
4. Place the JAR in the proxy's `plugins` directory and start the proxy. The manifest ID determines identity and the data-directory name, independently of the JAR filename.

For example, `plugins/welcome.jar` with ID `welcome` is constructed using its manifest's `main` class, receives `plugins/welcome` as its data directory, then has its load and enable callbacks invoked. A missing or invalid manifest stops startup with an error naming the JAR.

## What each part does

| Type | Responsibility |
| --- | --- |
| `Plugin` | The base class for a plugin's behavior. Its callbacks prepare, activate, and clean up that behavior. |
| `PluginManifest` | Identifies the plugin, its authors, its entry class, and the plugins it requires. |
| `PluginService` | The public API for querying loaded plugins and requesting enable or disable operations. Obtain it from `ProxyServer.pluginService()`. |
| `PluginManager` | The proxy's internal implementation of `PluginService` and `Lifecycle`. It discovers JARs, resolves dependencies, constructs plugins, invokes callbacks, and closes their loaders after cleanup. |

## What the lifecycle callbacks are for

The proxy controls when a plugin becomes active. Override its callbacks to prepare state, expose behavior, and release resources:

| Callback | What to put here | When it runs |
| --- | --- | --- |
| `load()` | Prepare state needed for activation: validate configuration, construct handlers, or check prerequisites. | Once during startup, after dependencies load and before any plugin enables. |
| `enable()` | Activate behavior: register commands or handlers, start tasks, or open an integration. | After all plugins load and this plugin's dependencies enable. It runs again when a disabled plugin is re-enabled. |
| `disable()` | Close connections and files, and release references to players. | On runtime disable, shutdown, or cleanup after a failed load or enable. |

Every callback runs synchronously on the calling thread. During initial startup, the network listener has not started yet, even inside `enable()`. Register behavior there so it is ready when connections arrive. During shutdown, the listener stops before plugin cleanup begins.

The manager owns the lifecycle; the plugin owns the resources it creates. Calling `plugin.disable()` directly only executes the callback. It bypasses state tracking and dependency checks. Use `proxyServer().pluginService().disable(id)` for a runtime transition instead.

## Register a command

Register handlers in `enable()` so they return when the plugin starts again.

```java
@Override
public void enable() {
    registerCommands(new WelcomeCommands());
}
```

The equivalent full call is `proxyServer().commandDispatcher().registerHandler(this, new WelcomeCommands())`. Onyxium removes the plugin’s commands, argument converters, listeners, services and permission provider on disable. It also cancels scheduled tasks. Close your own resources in `disable()`, even after a partial start.

See the [command guide](commands.md) for handler examples.

## Storing plugin data

Every registered plugin has a data directory named after its manifest ID under the proxy's `plugins` directory. For a plugin with ID `core`, the layout is:

```text
plugins/
  core.jar
  core/
    config.yml
```

The ID determines the directory name; renaming the JAR does not change the data path. The manager keeps that path in its registration and creates the directory before invoking `load()`. `Plugin.dataDirectory()` retrieves it through the read-only `PluginService.dataDirectory(plugin)` query and returns its absolute, normalized `Path`, so a plugin can locate its files without knowing the proxy's working directory:

```java
var configurationPath = dataDirectory().resolve("config.yml");
```

Use this directory for configuration and persistent plugin state. The manager creates the directory itself; the plugin creates its files and any subdirectories it needs. Disabling, re-enabling, or shutting down leaves the directory and its contents in place. It is available during lifecycle callbacks, but not in the plugin's constructor, which runs before registration.

## Logging

Use `Plugin.logger()` to write to the proxy's SLF4J logging backend. The manager assigns a logger named after the manifest ID, so messages from the `core` plugin appear under `core` regardless of its JAR filename or entry-class name. The proxy's logging configuration controls its output and levels.

```java
logger().info("Loaded configuration from {}", dataDirectory());
logger().warn("Backend {} is unavailable", backendName);
```

The logger is available in `load()`, `enable()`, and `disable()`. It remains assigned across disable, re-enable, and shutdown. As with the data directory, the plugin constructor runs before registration and cannot access it. Host code can retrieve the same logger through `PluginService.logger(plugin)`.

## What “loaded” and “enabled” mean

A plugin is **loaded** after its `load()` callback returns successfully. It is **enabled** after its `enable()` callback also returns successfully. An enabled plugin is always loaded, but a loaded plugin may be inactive.

| Point in the lifecycle | `isLoaded(id)` | `isEnabled(id)` | Available through `plugin(id)`? |
| --- | --- | --- | --- |
| Registered, before its load finishes | `false` | `false` | No |
| Load finished, before enable finishes | `true` | `false` | Yes |
| Enable finished | `true` | `true` | Yes |
| Disabled at runtime | `true` | `false` | Yes |
| Proxy shutdown or startup rollback finished | `false` | `false` | No |

The enabled flag is cleared before `disable()` runs, including when that callback throws. Runtime disabling keeps the instance available so it can be enabled again. Shutdown removes it from loaded-plugin queries; its registered data path remains accessible. Individual-plugin unloading and reloading are not implemented.

## Using `PluginService`

Obtain the service from `ProxyServer`; plugin code does not need to depend on the internal manager:

```java
var plugins = proxyServer().pluginService();
var welcome = plugins.plugin("welcome");
var metadata = plugins.manifest("welcome");
var loaded = plugins.isLoaded("welcome");
var active = plugins.isEnabled("welcome");
var allLoaded = plugins.plugins();
```

`plugin(id)` and `manifest(id)` return empty optionals when the ID is unknown or its plugin is not loaded. IDs are case sensitive. `plugins()` returns an unmodifiable snapshot of loaded instances in dependency order, including disabled plugins. Later transitions do not change that list's contents.

After startup, an operator action or host code can change activation through the same API:

```java
plugins.disable("welcome");
plugins.enable("welcome");
```

An already disabled or already enabled plugin receives no extra callback. An unknown or unloaded ID is rejected. Enable and disable are unavailable before startup finishes, after shutdown begins, or while another callback is running. Callbacks may query the service, but may not request another transition. Management operations use no synchronization and must not run concurrently.

## Manifest fields and dependencies

The manifest contract is a resource named `onyxium.json` at the root of a plugin JAR, normally placed at `src/main/resources/onyxium.json` in the plugin project:

```json
{
  "id": "welcome",
  "version": "1.0.0",
  "main": "example.WelcomePlugin",
  "authors": ["Oskar", "Contributor"],
  "dependencies": ["shared"]
}
```

| Field | Purpose |
| --- | --- |
| `id` | Unique, case-sensitive identity used by service lookups and other plugins' dependency lists. |
| `version` | Descriptive version of the plugin. Dependency version constraints are not evaluated. |
| `main` | Binary class name of a public entry point extending `Plugin`, with a public constructor accepting `ProxyServer`. The class must come from this JAR. |
| `authors` | Required list of author names as strings, with at least one name. |
| `dependencies` | Required plugin IDs. Defaults to an empty list. |
| `optionalDependencies` | Load these plugins first when available. Missing entries and links that would create a cycle are skipped. |

`id`, `version`, `main`, and `authors` are required. Text values, including author names and dependency IDs, must be nonblank without surrounding whitespace. An ID must be a single directory name: `.` and `..`, absolute paths, and names containing `/` or `\` are invalid because IDs also determine data paths.

Check `isEnabled(id)` before using an optional integration. A plugin cannot depend on itself or list a dependency more than once across both lists. An independent plugin can be described without supplying dependencies:

```java
new PluginManifest("core", "1.0.0", "example.CorePlugin", List.of("Oskar"));
```

Declaring `"dependencies": ["shared"]` means a plugin with ID `shared` must be present. Its load and enable callbacks run before Welcome's corresponding callbacks, and it stays enabled until Welcome is disabled. Welcome can also resolve classes and resources from Shared's JAR and its declared dependencies. The dependency declaration refers to the manifest ID, not the JAR filename.

For `welcome` depending on `shared`, the proxy invokes:

```text
Startup:
  shared.load()
  welcome.load()
  shared.enable()
  welcome.enable()
  start the network listener

Shutdown:
  stop the network listener
  welcome.disable()
  shared.disable()
```

All plugins finish loading before any plugin enables. JAR filename order does not override dependency ordering. Every manifest and the complete dependency graph are validated before entry classes are constructed. Missing required dependencies, cycles, or duplicate IDs stop startup. Host code can also register constructed instances before startup; those participate in lifecycle ordering but do not export a JAR class path to dependents.

Runtime transitions follow the same dependency rules. To stop both plugins, disable `welcome` before `shared`. To start them again, enable `shared` before `welcome`. The service rejects disabling a dependency with enabled dependents or enabling a plugin whose dependencies are disabled; it does not cascade these operations automatically.

## Class and resource visibility

Each JAR has its own loader with the proxy's class loader as its parent. Java's normal parent delegation shares the host's existing classes, including the proxy API, without a package allowlist. Host-provided classes take precedence over bundled copies. Classes absent from the host belong to the plugin's loader, so unrelated plugins can bundle different versions of those private libraries without sharing classes or static state.

After the parent cannot resolve a class, the loader searches its own JAR, then declared dependencies in manifest order. Resources are searched in the plugin's own JAR, then declared dependencies, then the parent. Unrelated plugin JARs are outside the search path. Declaring a dependency shares the provider's actual classes; it does not copy them into the dependent's loader.

Constructors and lifecycle callbacks execute with the plugin's loader as the thread context class loader, so service discovery can find the plugin's packaged providers. The previous context loader is restored afterward, including when a callback throws.

Disabling a plugin keeps its loader open for later re-enabling. Shutdown and startup rollback close loaders after cleanup callbacks, in reverse dependency order, so a dependent can still use its dependencies during cleanup. Closing releases JAR handles; already loaded classes can still be referenced, as specified by [Java's URLClassLoader](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/net/URLClassLoader.html#close()). Plugins must cancel their own tasks and release registrations during `disable()`.

## When a callback fails

A failed constructor, load, or enable callback aborts plugin startup, so the proxy does not start its listener. The manager calls `disable()` in reverse dependency order for every instance whose load was attempted, including the failing instance and plugins that loaded but never enabled. A failed constructor has no completed instance to disable, but its loader is still closed. If the listener itself fails to start after plugins enable, the proxy also shuts down those plugins.

A failed runtime `enable(id)` invokes that plugin's `disable()` callback for cleanup. It remains loaded but disabled, allowing another enable attempt once the underlying problem is fixed.

A failed `disable()` callback leaves the plugin marked disabled. Cleanup is attempted once for that activation and is not retried automatically, including on later shutdown. During shutdown or startup rollback, cleanup continues for the remaining plugins even if one throws. The manager reports failures through unchecked exceptions and keeps additional cleanup failures as suppressed exceptions.

Shutdown removes all plugins from loaded-plugin queries. Repeated shutdown does not repeat callbacks, and a stopped manager cannot restart.

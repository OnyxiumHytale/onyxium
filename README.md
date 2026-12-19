<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset=".github/assets/onyxium-banner-dark.svg">
    <source media="(prefers-color-scheme: light)" srcset=".github/assets/onyxium-banner-light.svg">
    <img src=".github/assets/onyxium-banner-light.svg" alt="Onyxium" width="100%">
  </picture>
</p>

<p align="center">
  <strong>A modern, lightweight proxy for Hytale.</strong>
</p>

<p align="center">
  <a href="https://docs.onyxium.dev/setting-up/"><img alt="Hytale 0.8.1" src="https://img.shields.io/badge/Hytale-0.8.1-c2410c?style=for-the-badge&amp;labelColor=27272a"></a>
  <a href="build.gradle.kts"><img alt="Java 25" src="https://img.shields.io/badge/Java-25-c2410c?style=for-the-badge&amp;logo=openjdk&amp;logoColor=white&amp;labelColor=27272a"></a>
  <a href="gradle/wrapper/gradle-wrapper.properties"><img alt="Gradle 9.7.0" src="https://img.shields.io/badge/Gradle-9.7.0-c2410c?style=for-the-badge&amp;logo=gradle&amp;logoColor=white&amp;labelColor=27272a"></a>
  <a href="https://repo.onyxium.dev/snapshots/dev/onyxium/onyxium-api/"><img alt="Latest Onyxium API snapshot" src="https://img.shields.io/badge/dynamic/xml?url=https%3A%2F%2Frepo.onyxium.dev%2Fsnapshots%2Fdev%2Fonyxium%2Fonyxium-api%2Fmaven-metadata.xml&amp;query=%2Fmetadata%2Fversioning%2Flatest&amp;label=API&amp;color=c2410c&amp;style=for-the-badge&amp;logo=apachemaven&amp;logoColor=white&amp;labelColor=27272a"></a>
  <a href="https://github.com/OnyxiumHytale/onyxium/actions/workflows/build.yml"><img alt="Build status" src="https://img.shields.io/github/actions/workflow/status/OnyxiumHytale/onyxium/build.yml?branch=main&amp;style=for-the-badge&amp;label=Build&amp;labelColor=27272a"></a>
  <a href="LICENSE"><img alt="MIT license" src="https://img.shields.io/github/license/OnyxiumHytale/onyxium?style=for-the-badge&amp;color=c2410c&amp;labelColor=27272a"></a>
</p>

<p align="center">
  <a href="https://docs.onyxium.dev/"><strong>Documentation</strong></a>
  &nbsp;&nbsp;&nbsp;
  <a href="https://docs.onyxium.dev/setting-up/">Setup&nbsp;guide</a>
  &nbsp;&nbsp;&nbsp;
  <a href="https://repo.onyxium.dev/">Maven&nbsp;repository</a>
  &nbsp;&nbsp;&nbsp;
  <a href="onyxium-example-plugin/">Example&nbsp;plugin</a>
</p>

## How it works

Players join your network through one address. Onyxium authenticates them with Hytale, tries your servers in the order you choose and forwards each player's verified identity to the backend plugin.

- **Switch servers in game**, even between worlds with different custom models and textures.
- **Recover from outages** by trying another configured server when a backend goes offline.
- **Control access with plugins** that check permissions and can cancel a switch before it starts.

> [!NOTE]
> Onyxium is in early development. Use a matching **Hytale 0.8.1** client, server and assets (protocol build **299**). The plugin API may change between snapshots.

## Getting started

Install **JDK 25** and run the Gradle wrapper from the repository root. On Windows, use `gradlew.bat`.

```sh
./gradlew build
```

Gradle runs the tests and formatting checks and writes each module's JARs to its `build/libs/` directory. To build just the two components needed to run a network, use `./gradlew :onyxium-proxy:shadowJar :onyxium-backend:jar`.

| Component | Gradle artifact | Installation |
| --- | --- | --- |
| [Proxy](onyxium-proxy/) | `onyxium-proxy-<version>.jar` | Run in its own directory |
| [Backend plugin](onyxium-backend/) | `onyxium-backend-<version>.jar` | Each Hytale server's `mods/` directory |
| [Permissions](onyxium-permissions/) | `onyxium-permissions-<version>.jar` | Proxy's `plugins/` directory (optional) |
| [Example](onyxium-example-plugin/) | `onyxium-example-plugin-<version>.jar` | Proxy's `plugins/` directory (optional) |

Find all four JARs on [GitHub Releases](https://github.com/OnyxiumHytale/onyxium/releases). For a development build, open a successful [GitHub Actions run](https://github.com/OnyxiumHytale/onyxium/actions/workflows/build.yml?query=branch%3Amain) and choose the JAR you need under **Artifacts**.

Use the proxy JAR without the `-plain` suffix. Rename it to `onyxium-proxy.jar` and follow the [setup guide from step 2](https://docs.onyxium.dev/setting-up/#2-start-the-proxy-and-sign-in) to sign in and link your Hytale server. Keep the forwarding secret and `onyxium-auth.json` private.

<details>
<summary><strong>Optional local setup with Task</strong></summary>

[Task v3](https://taskfile.dev/installation/) can build and launch one proxy and one Hytale server. `task install` copies all four JARs into `run/` without launching anything. The run commands also build and install the JARs they need.

1. Place `HytaleServer.jar`, `Licenses/` and `Assets.zip` in `run/backend/`.
2. In separate terminals, run `task run:proxy` and `task run:backend`. Complete the proxy login. Once the backend plugin creates its configuration, enter `stop` in the backend console.
3. Copy `forwarding.secret` from `run/proxy/onyxium.yml` to `ForwardingSecret` in `run/backend/mods/Onyxium_ProxyBackend/config.json`.
4. Run `task run:backend` again. Join `127.0.0.1:5520` in Hytale and use `/example` to see the local server and its player count.

</details>

## Hytale Server Discovery

To appear in Hytale's server browser, point your listing at the proxy's public address and UDP port. Sign the proxy in with the Hytale profile that owns the listing. Keep the listing token private and use it only on the proxy.

Set `HYTALE_DISCOVERY_TOKEN` in the proxy's environment, add this top-level setting to `onyxium.yml` and restart the proxy.

```yaml
discovery-token: '${HYTALE_DISCOVERY_TOKEN}'
```

## Checking proxy load

Run `onyxium metrics` in the proxy console to see how the network threads are keeping up. Each event loop runs a timer every 250 ms. The summary shows the longest current delay, the peak since startup and the total number of waiting tasks.

Check the individual loops to see where work is piling up. Connection counts include players logging in and asset editors. Each player's backend connection runs on the same loop and doesn't count twice.

The asset queue is shared across all loops. If the rejection count keeps climbing, the proxy is receiving more asset work than it can handle. Plugins can read the summary through `proxyServer().networkManager().metrics()` and the individual samples through `NetworkMetrics.loops()`.

### Choosing a UDP transport

The startup log shows which transport Onyxium chose and how many event loops it's using. To change the transport, set `transport` under `listener` in `onyxium.yml` and restart the proxy.

| Value | Behaviour |
| --- | --- |
| `auto` (default) | Use epoll on Linux when available. Otherwise use NIO. |
| `nio` | Always use NIO. |
| `epoll` | Require epoll. Startup fails if Netty can't load it. |

The proxy JAR includes epoll for Linux x86-64 and ARM64. If the proxy can't bind its port, startup fails in every mode.

### Choosing the number of event loops

By default, Onyxium uses one event loop per available processor, up to four. To change this, set `event-loops` under `listener` in `onyxium.yml` and restart the proxy.

| Value | Behaviour |
| --- | --- |
| `0` | Choose automatically (default) |
| `1` | Use a single UDP socket and event loop |
| `2` to `64` | Use that many event loops, each with a socket on the same UDP port |

If the system lacks `SO_REUSEPORT` support, Onyxium logs a warning and uses one loop. Run only one proxy per address and port. Compare delays under similar load before increasing the count, as extra threads can add overhead.

## Plugin development

The API and proxy share a version. The example below follows the current snapshot on `main`. For a release, use `https://repo.onyxium.dev/releases` and match the dependency version to your proxy’s `--version` output.

### Your first command

Build an `/online` command that counts players across every server connected to the proxy. Anyone can use it in chat or from the proxy console.

Create a Java 25 project with this `build.gradle.kts`. Onyxium supplies the API and event bus at runtime. The `-parameters` flag preserves argument names for commands.

```kotlin
plugins { java }

repositories {
    mavenCentral()
    maven("https://repo.onyxium.dev/snapshots") {
        content { includeGroup("dev.onyxium") }
    }
}

dependencies {
    compileOnly("dev.onyxium:onyxium-api:0.1.4-SNAPSHOT")
}

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.add("-parameters")
}
```

In `src/main/java/dev/example/OnlinePlugin.java`, register the command when the plugin is enabled. `CommandSource` lets the same method reply to a player or the console.

```java
package dev.example;

import dev.onyxium.proxy.api.ProxyServer;
import dev.onyxium.proxy.api.command.Command;
import dev.onyxium.proxy.api.command.CommandSource;
import dev.onyxium.proxy.api.plugin.Plugin;

public final class OnlinePlugin extends Plugin {
    public OnlinePlugin(ProxyServer proxy) {
        super(proxy);
    }

    @Override
    public void enable() {
        registerCommands(this);
    }

    @Command(name = "online")
    public void online(CommandSource source) {
        var count = proxyServer().players().size();
        source.sendMessage(count + (count == 1 ? " player online" : " players online"));
    }
}
```

Declare the entry point in `src/main/resources/onyxium.json`.

```json
{
  "id": "online",
  "version": "1.0.0",
  "authors": ["YourName"],
  "main": "dev.example.OnlinePlugin"
}
```

Run `./gradlew jar`, copy the JAR from `build/libs/` into the proxy's `plugins/` directory and restart the proxy. Try `/online` in game or `online` in the console.

In-game autocomplete includes proxy commands alongside backend commands. Players see only the proxy paths they can use. Onyxium suggests backend IDs for `/onyxium server`, player names for `/onyxium kick` and `Player` parameters, and values for boolean and enum parameters. If your plugin changes permissions or registers commands while players are online, call `player.refreshCommands()` for affected players. The bundled permissions plugin does this automatically.

The proxy registers `BackendIds` and `PlayerNames` once. Any plugin can use them directly with `@Suggest`. All three types live in `dev.onyxium.proxy.api.command`.

```java
@Command(name = "visit")
public void visit(Player player, @Suggest(BackendIds.class) String destination) {
    player.switchBackend(destination);
}
```

For custom suggestions, register the provider before its handlers, just as you would register an argument converter. A provider type can be a class or a functional interface extending `SuggestionProvider`. All handlers using the type share the registration. The proxy filters results by prefix and removes the registration when the owning plugin disables.

```java
public interface Channels extends SuggestionProvider {}

@Override
public void enable() {
    registerSuggestionProvider(Channels.class, source -> List.of("local", "global"));
    registerCommands(this);
}

@Command(name = "channel")
public void channel(CommandSource source, @Suggest(Channels.class) String name) {
    source.sendMessage("Selected channel " + name);
}
```

For a larger example, see how the [server directory plugin](onyxium-example-plugin/README.md) combines [travel commands](onyxium-example-plugin/src/main/java/dev/onyxium/example/ExamplePlugin.java) with [event listeners](onyxium-example-plugin/src/main/java/dev/onyxium/example/TravelHistory.java) to take players back to their previous server.

## Contributing

Use `./gradlew spotlessApply` to format the code, `./gradlew test` to run tests and `./gradlew build` for the full build. Run `./gradlew tasks` to explore the available tasks.

Onyxium is licensed under the [MIT License](LICENSE).

# Working on Onyxium

Onyxium is a Java 25 proxy for Hytale. Players authenticate once and keep their client connection while moving between named backends. Each Hytale server runs the Onyxium backend plugin and owns its world and gameplay.

## References

- Start with [README.md](README.md) for the current build, local setup and plugin example. The public [documentation](https://docs.onyxium.dev/) and [setup guide](https://docs.onyxium.dev/setting-up/) are aimed at operators and plugin authors. Check examples against the current source when docs lag behind.
- The current target is Hytale **0.8.1**, protocol build **299**, CRC **2063586476**. For upgrades, check `gradle/libs.versions.toml`, `ProtocolVersion.CURRENT`, packet codecs, switching logic and the backend's runtime CRC check together. Keep the client, server JAR and assets aligned.

## Project layout

| Module | Responsibility |
| --- | --- |
| `onyxium-proxy` | Netty QUIC listener, Hytale authentication, routing, switching, recovery, plugin host and built-in commands |
| `onyxium-backend` | Hytale server plugin that verifies forwarded connections through native packet adapters |
| `onyxium-forwarding` | Shared forwarding tokens and backend acknowledgement |
| `onyxium-api` | Public plugin contracts for players, backends, commands, permissions, events, scheduling and services |
| `onyxium-eventbus` | Synchronous event dispatch and listener registration, exposed transitively by the API |
| `onyxium-permissions` | Console-managed permissions stored by player UUID |
| `onyxium-example-plugin` | [Working example](onyxium-example-plugin/README.md) of server switching, travel history and shared services |
| `build-logic` | Gradle convention plugins for build metadata and Maven publishing |

## Development workflow

- Use JDK 25 and the checked-in Gradle wrapper. Document Gradle commands first. Keep build, verification and publishing logic in Gradle. [Taskfile.yml](Taskfile.yml) offers optional shortcuts for one local proxy and one Hytale server.
- Keep changes focused. Prefer simple implementations, avoid speculative abstractions and add synchronization only for a concrete concurrency requirement.
- Use `var` for locals and explicit imports. Document public API behaviour with `///`. Inside the implementation, comment only when the reason for a decision or the consequence of changing it would be hard to see from the code.
- Apply Spotless with `./gradlew spotlessApply` and check with `./gradlew lint`. Avoid middle dots and em dashes as separators.
- Match verification to the change. Use focused checks for the affected behaviour. Add regression tests where they provide real coverage. `./gradlew test` runs the suite and `./gradlew build` builds all modules, checks formatting and runs tests.
- Preserve unrelated work, including untracked files. Keep work in progress uncommitted until requested. When committing, follow `git log --oneline` and use one concise, lower-case Conventional Commit per logical change.
- Keep module `bin/` and `build/` outputs, local runtime data, credentials, Hytale binaries and assets out of Git. Preserve existing worlds, mods and configuration under `run/`.

## Configuration and authentication

- Use Okaeri Configs directly for `onyxium.yml`, including validation and environment placeholders such as `${NAME}` and `${NAME:default}`. Use Hytale's native configuration and codecs for the backend plugin.
- The proxy handles device login and session refresh. Session tokens, identity tokens and the audience belong to runtime authentication. Keep them out of YAML. Treat `onyxium-auth.json`, forwarding secrets and publishing credentials as private.
- The proxy generates `forwarding.secret` on first launch. Each backend plugin reads the same value from `ForwardingSecret` in its own `config.json`. Keep offline backends reachable only from the proxy network. Invalid forwarding configuration must reject connections.
- Keep the transport boundary clear. The proxy uses Netty QUIC. The backend uses Hytale's `PacketAdapters` and native connection APIs. Keep forwarding handshakes dedicated to authentication.
- Resolve `listener.transport` once. The default `auto` uses epoll on Linux when available and NIO otherwise. Use the same transport for the event loop group, listener sockets, backend connections and availability probes. Check both NIO and epoll on Linux when changing this path.
- Each listener event loop owns a UDP socket. When sharing a port, use one `QuicCodecDispatcher` across sockets and keep each player's backend channels on the client's loop. Check both a single loop and a shared port when changing this path.

## Switching and recovery

- Resolve backend IDs from the configured registry. `initial-servers` controls login order and recovery. Skip the failed address and avoid duplicate attempts. Preserve explicit kicks and proxy shutdown.
- `BackendConnector` owns the session handoff. Keep the old backend playable while `SwitchSetup` prepares the destination. A failed or cancelled switch before handoff should leave the player on the original server.
- Preserve the client connection stage. Avoid replaying setup-only packets during gameplay. `CommonAssets` compares paths and hashes, and `BackendAssets` tracks complete registry updates. Handle differences generically across servers and live editor changes.
- Keep client chunk and map streams open across switches. Wait for the client's fade acknowledgement before clearing terrain and applying updates. Preserve the terrain tick barrier before releasing new chunks when definitions change. Report success only after gameplay readiness.
- When changing this path, check a round trip between backends with different assets. Verify hover prompts, held models, previously placed blocks and the fade before terrain clears. Check backend loss separately from an explicit kick.

## Plugin API

- Change proxy decisions only during synchronous event delivery on the dispatch thread. Keep blocking shutdown and plugin lifecycle calls off network event loops.
- Use the public API in commands and examples. Avoid casts to `ProxyPlayer`. `Player.switchBackend` reports results silently. The calling command owns progress, success, failure and cancellation messages.
- Fire `BackendPreConnectEvent` before connecting. Cancellation skips the candidate during login or recovery and leaves the player in place during a manual switch.
- Plugins extend `Plugin`, receive `ProxyServer` and declare `onyxium.json` at the JAR root. Respect `dependencies` and `optionalDependencies`. Keep registrations, services and scheduled tasks scoped to their owning plugin and clean them up on disable.
- External plugins use `compileOnly("dev.onyxium:onyxium-api:<version>")` and Java's `-parameters` flag. The proxy supplies the API and event bus at runtime. Commands live under `dev.onyxium.proxy.api.command`.

## Local network

- Build with `./gradlew :onyxium-proxy:shadowJar :onyxium-backend:jar`. Use the runnable proxy JAR without the `-plain` suffix. See the [setup guide](https://docs.onyxium.dev/setting-up/) for starting the proxy and linking a backend.
- The [optional Task workflow](README.md#getting-started) uses `run/proxy/` on UDP 5520 and `run/backend/` on UDP 5521. `task install` copies all four JARs. Run `task run:proxy` and `task run:backend` in separate terminals. Join `127.0.0.1:5520` and use `/example` to check the server list.
- For switching or recovery tests, start another backend separately and configure its name, address and forwarding secret. Grant an online player access with `perms grant <username> onyxium.server` in the proxy console. Try `/onyxium server <id>` and `/example back` in game.

## Publishing

- `onyxium.publishing` configures the Maven repository and POM. The proxy publishes its runnable `shadowJar` and the backend publishes its bundled `jar`. The event bus and API use `onyxium.library` to publish the Java component, sources, Javadoc and Gradle module metadata.
- Keep the version in root `gradle.properties`. Versions ending in `-SNAPSHOT` go to `/snapshots`, others to `/releases`. Keep snapshot coordinates stable. The `onyxium.build-info` convention embeds the shared version, commit and dirty flag in `META-INF/<module>/git.properties`. The proxy's `BuildInfo` reads its own copy for `--version`.
- Verify locally with `./gradlew publishToMavenLocal` and a standalone plugin using `mavenLocal()`. Use `./gradlew publish --dry-run` to check task order. Only run `./gradlew publish` when a remote upload is requested.
- Keep `reposiliteUsername` and `reposilitePassword` in `~/.gradle/gradle.properties` or supply the matching `ORG_GRADLE_PROJECT_` environment variables. Never print their values.
- [Build](.github/workflows/build.yml) runs Gradle and uploads each of the four installable JARs as a separate download. Only a successful push build on `main` publishes a snapshot. Pull requests and manual builds never publish.
- [Release](.github/workflows/release.yml) takes its version from a tag such as `v0.1.0`. It builds and tests with `-Pversion=0.1.0`, publishes both libraries, the proxy and the backend to Maven, then attaches the proxy and three plugins to the GitHub release. After a release, bump `gradle.properties` and the README example to the next snapshot.
- Both GitHub environments use `REPOSILITE_USERNAME` and `REPOSILITE_PASSWORD` as environment secrets. Restrict `snapshots` to the `main` branch and `releases` to version tags. Give each environment its own token scoped to its Maven repository.

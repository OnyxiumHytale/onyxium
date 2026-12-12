# Local test environment

Build with JDK 25 and `./gradlew build`. Follow [backend setup](forwarding.md#build-and-configure) to run the JARs directly. The optional [Task v3](https://taskfile.dev/installation/) shortcuts below prepare one proxy and one Hytale 0.8.1 server under the Git-ignored `run/` directory.

| Component | Address | Configuration |
| --- | --- | --- |
| Proxy | `127.0.0.1:5520` | `run/proxy/onyxium.yml` |
| Backend | `127.0.0.1:5521` | `run/backend/config.json` |
| Forwarding plugin | | `run/backend/mods/Onyxium_ProxyBackend/config.json` |

The proxy generates a forwarding secret on first start. Copy it to the backend plugin's configuration before joining.

Copy the server files from the matching release. Updating the launcher won’t update the copies under `run/`.

## Start

Run the shortcuts from the repository root. On a fresh checkout, copy `Server/HytaleServer.jar`, `Server/Licenses/` and `Assets.zip` from the matching game installation into `run/backend/`. Follow [backend setup](forwarding.md#build-and-configure) to set the same forwarding secret on both hosts.

In the first terminal, start Hytale with the forwarding plugin installed.

```sh
task run:backend
```

In a second terminal, start Onyxium with the example and permissions plugins installed.

```sh
task run:proxy
```

`task run:example` is an alias for `task run:proxy`. Pass host arguments after `--`, for example `task run:proxy -- --config custom.yml`. Relative paths resolve from `run/proxy/` or `run/backend/` respectively.

Complete the proxy's device login once, then connect the matching release client to `127.0.0.1:5520`. Later launches restore the login from `onyxium-auth.json` beside the proxy config. The backend runs offline and trusts identities signed with the shared forwarding secret; it needs no Hytale login.

Enter `stop` in the backend console to save and exit. Use `onyxium stop` in the proxy console or Ctrl+C to stop the proxy.

## Update local builds

Stop the affected host and repeat its run command to rebuild and restart it. To refresh all four JARs without launching either host, stop both and run `task install`.

| Artifact | Local destination |
| --- | --- |
| Runnable proxy with dependencies and native QUIC libraries | `run/proxy/onyxium-proxy.jar` |
| Example plugin | `run/proxy/plugins/onyxium-example-plugin.jar` |
| Permissions plugin | `run/proxy/plugins/onyxium-permissions.jar` |
| Forwarding plugin | `run/backend/mods/onyxium-backend.jar` |

Task copies only these jars. Configurations, credentials, worlds and other plugins stay in place. Avoid keeping a second copy of the same plugin under another filename.

When updating Hytale, keep the server jar, assets, client and proxy protocol compatible.

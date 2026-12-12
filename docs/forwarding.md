# Backend forwarding

## Compatibility

Use Hytale **0.8.1** release builds for the client, assets and backend. The proxy expects protocol build `299` with CRC `2063586476`. Negotiating ALPN `hytale/3` alone does not establish packet compatibility.

The proxy stores the unsigned CRC as a Java `long` and writes four little-endian bytes in `Connect`. In this release, `ServerMessage` carries a chat type byte followed immediately by a required formatted message. When changing the backend API dependency, check the proxy's packet implementations against the same release.

The plugin uses the running server's `ProtocolSettings.validateCrc()` so a constant from its compile dependency cannot silently select the wrong protocol. Its manifest permits loading across server versions; this does not guarantee compatibility with future server API changes. An API dependency can be selected with `-PhytaleServerVersion=<published-version>` when building.

Hygradle generates `manifest.json` from `onyxium-backend/build.gradle.kts` and includes it at the root of the plugin jar.

Hytale 0.8.1 uses `QUICHE` by default on supported platforms. It invokes the plugin's inbound forwarding filter through `PacketHandler.handle`.

## Build and configure

These steps work for one or more backends. For a single local backend, you can also use the [optional Task shortcuts](local-testing.md#start).

1. Run `./gradlew build`. This runs Spotless checks and tests, builds the backend plugin, and creates the runnable proxy jar.
2. Copy `onyxium-backend/build/libs/onyxium-backend-0.0.1-SNAPSHOT.jar` into each backend server's `mods/` directory. The jar includes the shared forwarding implementation. Backend configuration uses Hytale's native `Config<T>` and `BuilderCodec`.
3. Start each backend on its own UDP port. For example:

   ```sh
   java --enable-native-access=ALL-UNNAMED -jar HytaleServer.jar \
     --assets Assets.zip --bind 127.0.0.1:5521 --auth-mode offline
   ```

   The proxy handles Hytale authentication. The backend runs offline and requires the plugin's signed forwarding proof. The plugin creates `config.json` in its Hytale plugin data directory and rejects connections until the shared secret is set. Its startup log identifies the configuration path.
4. Copy `onyxium-proxy/build/libs/onyxium-proxy-0.0.1-SNAPSHOT.jar` to the proxy directory and run `java -jar onyxium-proxy-0.0.1-SNAPSHOT.jar`. It includes all runtime dependencies. The proxy creates a commented `onyxium.yml` in the working directory, including a random forwarding secret. Append `--config /path/to/proxy.yml` to choose another file.
5. Copy the proxy's `forwarding.secret` into `ForwardingSecret` in each backend plugin's `config.json`, configure the backend addresses, then restart the affected processes. Keep the secret private: it authorizes forwarded player identities.
6. On the first launch, complete the Hytale device login shown in the proxy console. If the account has several game profiles, select one by entering its number. The listener opens after authentication succeeds.
7. Connect a matching Hytale client to the **proxy's** address. Restrict backend listeners to the proxy network when running on separate machines.

### Proxy YAML

The generated file contains one backend named `lobby`. Add named backends as needed:

```yaml
listener:
  host: 0.0.0.0
  port: 5520
  password: ''

backends:
  lobby:
    host: 127.0.0.1
    port: 5521
  survival:
    host: 127.0.0.1
    port: 5522

initial-servers:
  - lobby
  - survival

forwarding:
  secret: 'COPY THE GENERATED SECRET HERE'
```

`initial-servers` lists backends in initial connection order. The proxy tries the next entry if a connection or forwarding proof fails, allowing up to 15 seconds per attempt. If a backend goes offline during gameplay, the proxy tries the configured fallback addresses, skipping the failed address. An explicit kick disconnects the player.

Backend names must use 1–64 letters, digits, underscores or hyphens. Every initial server name must exist in `backends`, without duplicates. The configuration allows up to 128 named backends and 16 initial choices. UDP ports must be between 1 and 65535, and hosts must resolve at startup. An empty listener password disables the proxy password challenge; backend password challenges are bypassed for verified forwarded players.

### Backend JSON

Each backend uses Hytale's native config file, with PascalCase codec keys:

```json
{
  "ForwardingSecret": "COPY THE GENERATED SECRET HERE"
}
```

The secret must be Base64 encoding of at least 32 random bytes. The proxy generates it only when creating a new configuration file. An existing file with a missing or invalid secret fails startup. The backend plugin remains enabled with its rejecting filter installed if configuration cannot be loaded, so direct clients cannot bypass forwarding verification on the supported transport.

### Environment placeholders

The proxy uses [Okaeri Configs](https://github.com/OkaeriPoland/okaeri-configs) and [Okaeri Validator](https://github.com/OkaeriPoland/okaeri-configs/tree/master/validator-okaeri). Proxy YAML values can refer to deployment variables. The backend uses native Hytale JSON and does not expand these placeholders:

```yaml
listener:
  host: '${PROXY_HOST:0.0.0.0}'
  port: '${PROXY_PORT:5520}'
  password: '${PROXY_PASSWORD:}'

forwarding:
  secret: '${ONYXIUM_FORWARDING_SECRET}'
```

`${NAME}` requires a value; `${NAME:default}` supplies a fallback. JVM system properties take precedence over environment variables. `$${NAME}` produces a literal `${NAME}`. Numeric values are converted and validated after replacement. Existing proxy files are loaded without rewriting comments or substituting secrets into the file. Restart to apply changes.

### Hytale authentication

Session tokens, identity tokens, and audiences are runtime authentication state, not YAML settings. The proxy obtains its game session through Hytale's device authorization flow and generates a fresh audience for each run. Its authentication service refreshes the game session while running.

The proxy stores the OAuth refresh token and selected profile in `onyxium-auth.json` beside the YAML config. Subsequent launches refresh the OAuth login and create a new game session without another browser login or profile prompt. A rotated refresh token is saved before further requests, so a later session-service failure does not lose it. Session tokens, identity tokens, access tokens, and audiences are not written to this file.

The credential file is JSON with owner-only read/write permissions on POSIX filesystems and atomic replacement. On other filesystems, temporary files inherit the directory's access controls. It is excluded from Git. Keep this file when updating the proxy jar. To switch accounts or forget the saved login, stop the proxy and remove it; the next launch requests device login again.

An expired or revoked refresh token (`invalid_grant`) falls back to device login. Temporary HTTP/network failures stop startup while preserving the saved login for a later attempt. A malformed credential file also triggers device login and is replaced after successful authorization. If a saved profile is no longer available, the proxy selects the only remaining profile or prompts for one.

Console authentication commands are not implemented. The backend needs no Hytale login: the shared secret authenticates forwarding from the proxy.

## Connection flow

1. The proxy completes Hytale mutual authentication and its optional password challenge. Player identity comes from validated Hytale claims.
2. The proxy opens an upstream QUIC connection and sends a `Connect` packet with an Onyxium token in `identityToken`. It does not forward the player's Hytale identity or access token.
3. The backend filter checks the protocol, HMAC signature, expiry, replay nonce, both TLS certificate fingerprints and a digest of the rest of the `Connect` payload. It restores the verified UUID, username, skin and original IP/port, while preserving referral fields and language.
4. The backend returns an HMAC acknowledgement using `AuthGrant`, then installs Hytale's normal `SetupPacketHandler`. Server readiness, capacity, skin validation and normal setup events still apply. The proxy consumes this acknowledgement before relaying setup packets to the client.
5. Setup and gameplay packets flow through the proxy. Unknown frames remain opaque, preserving compression. Server streams for chunks/world maps and client auxiliary streams are relayed separately. Receiver backpressure pauses sender reads. If a backend drops during gameplay, the proxy can try another server while keeping the client connected.

The forwarding format is versioned as `onyxium-v1`. Tokens expire after 30 seconds, allow up to five seconds of future clock skew, and are consumed once by a bounded replay cache. Keep the hosts' clocks synchronized. Backend TLS certificates are self-signed; the certificate bindings and HMAC acknowledgement establish trust using the shared secret.

The optional local Task setup starts one backend. To try switching, run a second server separately, configure its address and forwarding secret, and use `/onyxium server <id>` with the `onyxium.server` permission.

## Verification and troubleshooting

`./gradlew build` includes tests for proxy YAML validation, native Hytale config codecs, environment replacement, device login, initial backend fallback, token tampering, wrong secrets, certificate and metadata binding, expiry, replay, backend proof, proxy/Hytale serializer compatibility, forwarded addresses and real QUIC forwarding. The QUIC test uses a simulated backend and authentication service; it does not replace a real Hytale client joining a loaded world.

- **Protocol versions differ:** compare the backend's runtime CRC with the proxy's `ProtocolVersion.CURRENT`. Updating only the plugin manifest cannot fix a packet-schema mismatch.
- **Backend disconnected during login:** check that the plugin loaded, both secrets match, the clocks agree and the backend uses the default QUICHE transport.
- **Backend did not accept Onyxium forwarding:** the backend sent an unexpected or invalid acknowledgement; confirm that it runs this plugin version.
- **Could not connect / timed out:** check each backend host, UDP port and listener. Connection and verification are bounded to 15 seconds per initial backend.
- **Authentication fails before forwarding:** complete the proxy's device login and check access to Hytale's OAuth, account-data and session services. Backend forwarding begins only after player authentication succeeds.

Transport implementation reference: [Netty QUIC channel API](https://netty.io/4.2/api/io/netty/handler/codec/quic/QuicChannel.html). Hytale integration points are `PacketAdapters`, `InitialPacketHandler`, `SetupPacketHandler`, `ChannelConnection`, and `QuicheChannel.setupAuxiliaryChannels` in the Hytale server.

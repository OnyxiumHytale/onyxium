# Server directory example

[ExamplePlugin](src/main/java/dev/onyxium/example/ExamplePlugin.java) uses the public Onyxium API to list backends and switch between them. [TravelHistory](src/main/java/dev/onyxium/example/TravelHistory.java) remembers the previous server for each player session.

## Try it

Run `task run:proxy` with two configured backends running. The task builds and installs the example and permissions plugins. To build only the example JAR, run `task build:example`.

1. Join the proxy and run `/example`. Players and the console can see registered server names and player counts. The list marks your current server.
2. From the proxy console, run `perms grant <username> onyxium.server` for an online player. Both travel commands use the same permission as `/onyxium server`.
3. Run `/example join survival` using a name from the list. A scheduled task shows progress after two seconds if the switch is still pending. The command displays the outcome, including any cancellation reason.
4. Run `/example back` to return. Only confirmed connections update history, so a failed switch leaves the previous destination intact. Disconnecting clears the session's history.

## Use the history service

Compile against the example JAR with `compileOnly` and add `"dependencies": ["example"]` to your plugin's `onyxium.json`. This lets both plugins use the same `dev.onyxium.example.TravelHistory` class. Inside a player command you can look up the service and read the previous destination.

```java
proxyServer().services().get(TravelHistory.class)
    .flatMap(history -> history.previous(player))
    .ifPresent(server -> player.sendMessage("Previous server: " + server.name()));
```

When adapting the example, change the manifest ID, entry class and command root. Keep the proxy API on the compile classpath and enable Java's `-parameters` flag so Onyxium can read command argument names.

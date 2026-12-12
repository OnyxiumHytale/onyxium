# Server directory example

[ExamplePlugin](src/main/java/dev/onyxium/example/ExamplePlugin.java) uses the public Onyxium API to list backends and switch between them. [TravelHistory](src/main/java/dev/onyxium/example/TravelHistory.java) remembers the previous server for each player session.

## Try it

Build the example with `./gradlew :onyxium-example-plugin:jar` and copy the JAR from `onyxium-example-plugin/build/libs/` into the proxy's `plugins/` directory. The optional `task run:proxy` shortcut installs both the example and permissions plugins.

One backend is enough to try the server directory. For the travel commands, run a second backend separately and add it to `onyxium.yml` before starting the proxy.

1. Join the proxy and run `/example`. Players and the console can see registered server names and player counts. The list marks your current server.
2. With the permissions plugin installed, run `perms grant <username> onyxium.server` in the proxy console for an online player. Both travel commands use the same permission as `/onyxium server`.
3. Run `/example join <server>` using a name from the list. A scheduled task shows progress after two seconds if the switch is still pending. The command displays the outcome, including any cancellation reason.
4. Run `/example back` to return. Only confirmed connections update history, so a failed switch leaves the previous destination intact. Disconnecting clears the session's history.

## Show a custom HUD

The example loads [Transition.ui](src/main/resources/Common/UI/Custom/Onyxium/Example/Transition.ui) from the plugin JAR. Each call to `set` returns a new HUD, so players can share the layout and see different destinations.

```java
var transition = CustomHud.fromFile("Onyxium/Example/Transition.ui", 1000);
event.setTransitionHud(transition.set("#Destination.Text", event.backend().name()));
```

Onyxium hides the built-in HUD while the world changes and restores the destination's chosen components when gameplay resumes. Leave the transition HUD unset to keep Hytale's usual fade.

For a separate HUD you can show and remove yourself, give the layer a unique ID.

```java
player.showHud("example.status", new CustomHud("""
    Label #Status {
      Anchor: (Top: 24, Height: 32);
      Text: "Waiting for players";
      Style: (FontSize: 20, Alignment: Center);
    }
    """));

player.updateHud("example.status", "#Status.Text", "Starting in 5 seconds");

// When the game starts
player.removeHud("example.status");
```

### Bundle a layout and its images

Paths passed to `CustomHud.fromFile` are relative to `src/main/resources/Common/UI/Custom/`. Inside a `.ui` file, image paths are relative to that file. The example keeps [Transition.png](src/main/resources/Common/UI/Custom/Onyxium/Example/Transition.png) beside the layout.

```text
Background: (TexturePath: "Transition.png");
```

Onyxium discovers these resources in the plugin JAR at startup. The client downloads missing files when it joins the proxy and keeps them across server switches. Use a unique folder for your plugin and keep private files out of this directory. Neither backend needs a copy.

## Use the history service

Compile against the example JAR with `compileOnly` and add `"dependencies": ["example"]` to your plugin's `onyxium.json`. This lets both plugins use the same `dev.onyxium.example.TravelHistory` class. Inside a player command you can look up the service and read the previous destination.

```java
proxyServer().services().get(TravelHistory.class)
    .flatMap(history -> history.previous(player))
    .ifPresent(server -> player.sendMessage("Previous server: " + server.name()));
```

When adapting the example, change the manifest ID, entry class and command root. Keep the proxy API on the compile classpath and enable Java's `-parameters` flag so Onyxium can read command argument names.

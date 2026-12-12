# Commands

`onyxium-api` includes the annotation-based command framework: registration, reflected argument metadata, argument conversion, and synchronous execution. The proxy uses it for console input and player slash commands. Client completion packets are not implemented yet.

## Setup

In this repository, use `compileOnly(project(":onyxium-api"))` for proxy plugins. For external plugins, use the [published API](https://docs.onyxium.dev/developers/first-plugin/).

Handlers require Java 25 and compilation with `-parameters`, because Java parameter names become command argument names. The root build already enables this for repository modules. External consumers must enable it in their own builds.

## Declaring commands

Use public instance methods returning `void` on a public, accessible handler class. The first parameter is `CommandSource` or a subtype; remaining parameters declare positional arguments.

Use the proxy API's `ConsoleSource` and `Player` types to restrict where commands can run. Handler bodies below are omitted.

```java
import module java.base;
import dev.onyxium.proxy.api.command.Command;
import dev.onyxium.proxy.api.command.CommandSource;
import dev.onyxium.proxy.api.command.Greedy;
import dev.onyxium.proxy.api.command.ConsoleSource;
import dev.onyxium.proxy.api.player.Player;

public final class AdminCommands {

    @Command(name = "foo bar", permission = "onyxium.kick", aliases = { "barfoo" })
    public void kick(CommandSource source, String player, @Greedy Optional<String> reason) {
    }

    @Command(name = "reload", permission = "onyxium.reload")
    public void reload(ConsoleSource source) {
    }

    @Command(name = "where")
    public void where(Player source) {
    }
}
```

The first method declares `/foo bar <player> [reason...]`. Its alias is `/foo barfoo`, replacing only the final path segment. Aliases contain one segment, so `aliases = { "foo barfoo" }` is invalid.

Names and aliases are normalized to lowercase. Each segment starts with an ASCII letter or digit and can then contain letters, digits, underscores, or hyphens. A registered parent command's aliases also expose its descendants. Duplicate paths and aliases that conflict with existing command paths, including implicit parent groups, are rejected.

The annotation also accepts `description`, which is included in command metadata.

## Sources and permissions

The framework owns `CommandSource`, with `hasPermission(String permission)` and `sendMessage` overloads for `String` and `FormattedMessage`. The host implements permission policy and message delivery for each source. A narrower handler parameter restricts its eligible sources:

| Parameter type in the example | Eligible sources |
| --- | --- |
| `CommandSource` | All command sources |
| `ConsoleSource` | Console only |
| `Player` | Players only |

Players receive replies in chat and the console logs them. The console passes permission checks. Players need a proxy permission provider for named permissions. Commands without a permission are open to all eligible sources.

Command handlers can send formatted replies through the same source parameter:

```java
source.sendMessage(FormattedMessage.builder()
        .text("Welcome ").color("#aaaaaa")
        .append(name -> name.text("Oskar").bold().color("#55ff55"))
        .build());
```

Import `dev.onyxium.proxy.api.message.FormattedMessage`. Every source implements `sendMessage(FormattedMessage)`. The default `sendMessage(String)` overload wraps the text in a `FormattedMessage` and uses that same delivery path. Players receive the complete formatted message. `ProxyConsole` converts it to plain text, concatenating the raw text of the message and all children in order. Colors, styles, links, and images are discarded for console output. A translation node without raw text prints its translation key; the proxy does not resolve translations or substitute parameters for console output.

Commands and message types live in `onyxium-api`. Command types use `dev.onyxium.proxy.api.command`, and messages use `dev.onyxium.proxy.api.message`.

```java
var dispatcher = proxyServer().commandDispatcher();
var registration = dispatcher.registerHandler(this, new AdminCommands());
```

Register the handler in `Plugin.enable()`. The short form is `registerCommands(new AdminCommands())`. Both register the plugin as the owner.

`dispatcher.commands()` returns all registered definitions. `dispatcher.commands(source)` filters definitions by source type and permission. An empty permission skips the permission check; otherwise the dispatcher calls `source.hasPermission(permission)`, including for console sources. The same checks are enforced before parsing arguments or invoking a handler.

## Execution and proxy routing

`dispatcher.dispatch(source, input)` fires `CommandExecuteEvent` before parsing. A cancellation or listener failure consumes the command. Otherwise the dispatcher returns `false` for an unknown root, letting the proxy forward the command to the backend.

The proxy handles recognised commands locally, even when the caller lacks permission, enters invalid arguments or the handler fails.

Console input uses the same dispatcher, with or without `/`. Unknown roots produce an error locally. The bootstrap keeps the profile-selection reader for command input so buffered lines are preserved; EOF stops console input without shutting down the proxy.

Player commands run on virtual threads in order for each player. The console and other players can call the same handler concurrently. Protect shared state accordingly.

Programmatic console execution is available through the API:

```java
proxy.commandDispatcher().dispatch(proxy.console(), "onyxium players");
```

For the current built-in commands, see the [proxy source](../onyxium-proxy/src/main/java/dev/onyxium/proxy/command/).

## Arguments

Argument names come from method parameter names, and types select their converters. There are no per-argument naming annotations or `--name=value` flags. The tokenizer treats `--foo=bar` as an ordinary positional token.

- Required arguments precede optional arguments.
- `Optional<T>` declares an optional argument. `T` must be a concrete class; raw `Optional`, wildcards, and nested generic types are rejected.
- `@Greedy` is valid only on the final `String` or `Optional<String>` argument. It consumes the original remaining text, preserving quotes, escapes, and internal and trailing whitespace.
- Ordinary tokens support single or double quotes and backslash escapes. An apostrophe inside a word stays literal. Unclosed quotes and incomplete escapes are rejected when tokenizing; a greedy tail bypasses that parsing.
- Varargs are not supported.

`CommandDefinition.usage()` uses `<name>` for required arguments, `[name]` for optional arguments, and `...` for a greedy tail. Definitions also expose the canonical name, aliases, permission, description, source type, and argument metadata.

## Argument conversion

`ArgumentParser` supports `String`, primitive types and their boxed equivalents, `UUID`, and enums. Booleans accept only `true` and `false`, ignoring case. Enum names also ignore case. Characters require one Java `char`, and floating-point values must be finite.

```java
var parser = new ArgumentParser();

int amount = parser.parse("12", int.class,
        () -> new IllegalArgumentException("Invalid amount."));
```

Import `dev.onyxium.proxy.api.command.ArgumentParser` for this snippet.

The exception supplier runs only for invalid input or an unsupported target. The two-argument overload supplies an `IllegalArgumentException` automatically. A primitive target still produces a boxed value, which Java unboxes when assigned to a primitive variable.

Register custom converters before registering handlers that use their target types:

```java
record BackendName(String value) {
}

parser.register(BackendName.class, BackendName::new);
var backend = parser.parse("lobby", BackendName.class);
```

Use `dispatcher.argumentParser()` when configuring converters for a dispatcher. Custom converters report invalid input with `IllegalArgumentException`; unexpected exceptions propagate. Returning `null` is a converter error. Existing converters, including built-ins, cannot be replaced.

`parser.suggestions(type)` returns boolean literals or enum names, and an empty list for other types. It does not send client completion packets.

## Registration lifecycle

`registerHandler` scans annotated methods declared directly on the handler class; inherited methods are ignored. It validates the complete handler before updating registration, so a failure leaves existing commands intact.

Onyxium removes plugin-owned registrations on disable. Keep the returned `CommandRegistration` if you need to call `unregister()` earlier. An in-progress dispatch can still finish with the old handler.

## Verification

```sh
./gradlew spotlessApply
./gradlew clean build
```

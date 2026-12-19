package dev.onyxium.proxy.backend;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;

import dev.onyxium.proxy.api.ProxyServer;
import dev.onyxium.proxy.api.command.ArgumentDefinition;
import dev.onyxium.proxy.api.command.CommandDefinition;
import dev.onyxium.proxy.api.command.CommandSegment.Argument;
import dev.onyxium.proxy.api.command.CommandSegment.Literal;
import dev.onyxium.proxy.api.command.CommandSource;

final class CommandCompletions {

	final Node root = new Node("", "");

	final Map<String, Supplier<Collection<String>>> values = new HashMap<>();

	static CommandCompletions build(ProxyServer proxy, CommandSource source) {
		var tree = new CommandCompletions();
		var commands = proxy.commandDispatcher().commands();
		for (var command : commands) {
			if (command.sourceType().isInstance(source)
					&& (command.permission().isEmpty() || source.hasPermission(command.permission()))) {
				tree.add(proxy, source, command);
			}
		}
		// Aliases name the whole branch even when its parent handler is unavailable.
		for (var command : commands) {
			if (!command.aliases().isEmpty()) {
				tree.addAliases(command);
			}
		}
		return tree;
	}

	private void addAliases(CommandDefinition command) {
		var node = root;
		var positional = false;
		for (var segment : command.path()) {
			if (segment instanceof Literal(String text)) {
				node = node.children.get(text);
				if (positional || node == null) {
					return;
				}
			}
			else {
				positional = true;
			}
		}
		node.aliases.addAll(command.aliases());
	}

	private void add(ProxyServer proxy, CommandSource source, CommandDefinition command) {
		var node = root;
		var path = command.path();
		var index = 0;
		while (index < path.size() && path.get(index) instanceof Literal(String text)) {
			node = node.child(text);
			index++;
		}
		// Hytale has one positional argument list per entry. Prefer the longest usage.
		if (node.arguments.size() > path.size() - index) {
			return;
		}
		node.description = command.description();
		node.hint = command.usage().substring(node.prefix.length()).stripLeading();
		node.arguments.clear();
		for (; index < path.size(); index++) {
			if (path.get(index) instanceof Argument(ArgumentDefinition definition)) {
				var id = typeId(proxy, source, definition);
				node.arguments.add(new Parameter(definition.name(), id));
			}
			else if (path.get(index) instanceof Literal(String text)) {
				node.arguments.add(new Parameter(text, register(() -> List.of(text))));
			}
		}
	}

	// A new type ID prevents the client from reusing cached values across permission
	// changes.
	private String register(Supplier<Collection<String>> choices) {
		var id = "onyxium:" + UUID.randomUUID();
		values.put(id, choices);
		return id;
	}

	private String typeId(ProxyServer proxy, CommandSource source, ArgumentDefinition argument) {
		var provider = proxy.commandDispatcher().suggestionProvider(source, argument);
		if (provider.isPresent()) {
			return register(provider.get());
		}
		var choices = proxy.commandDispatcher().argumentParser().suggestions(argument.type());
		return choices.isEmpty() ? null : register(() -> choices);
	}

	record Parameter(String name, String typeId) {
	}

	static final class Node {

		final String name;

		final String prefix;

		final Set<String> aliases = new TreeSet<>();

		final Map<String, Node> children = new TreeMap<>();

		final List<Parameter> arguments = new ArrayList<>();

		String description = "";

		String hint = "";

		Node(String name, String prefix) {
			this.name = name;
			this.prefix = prefix;
		}

		Node child(String word) {
			return children.computeIfAbsent(word, key -> new Node(key, prefix + (name.isEmpty() ? "/" : " ") + key));
		}

		String hint() {
			return children.isEmpty() ? hint : " ...";
		}

	}

}

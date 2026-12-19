package dev.onyxium.proxy.api.command;

import java.util.Collection;

/// Supplies completion candidates for a parameter annotated with [Suggest].
///
/// All handlers referencing the registered type share one instance.
/// The proxy invokes it off the network thread, potentially concurrently for
/// different players. Suggestions do not restrict accepted argument values.
@FunctionalInterface
public interface SuggestionProvider {

	/// {@return candidates for this source, before the proxy filters by prefix}
	Collection<String> suggest(CommandSource source);

}

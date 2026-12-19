package dev.onyxium.proxy.api.command;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Overrides type-based completions for one command argument.
///
/// Register the provider in [CommandDispatcher#suggestionProviders()] before
/// registering the handler. [BackendIds] and [PlayerNames] are already registered by the proxy.
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface Suggest {

	/// {@return the provider class}
	Class<? extends SuggestionProvider> value();

}

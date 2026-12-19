package dev.onyxium.proxy.api.plugin;

import module java.base;
import org.jetbrains.annotations.ApiStatus;
import org.slf4j.Logger;

import dev.onyxium.eventbus.RegistrationScope;
import dev.onyxium.proxy.api.ProxyServer;
import dev.onyxium.proxy.api.command.CommandRegistration;
import dev.onyxium.proxy.api.command.SuggestionProvider;
import dev.onyxium.proxy.api.permission.PermissionProvider;
import dev.onyxium.proxy.api.permission.PermissionService;
import dev.onyxium.proxy.api.scheduler.TaskScheduler;
import dev.onyxium.proxy.api.service.ServiceRegistry;

/// Base class for code that adds behavior to the proxy. The supplied [ProxyServer]
/// provides access to commands, events, players, networking, and other plugins.
///
/// The proxy calls [#load()] once during startup, then [#enable()] to activate the
/// plugin. Disabling and re-enabling a loaded plugin repeats the activation callbacks
/// without loading it again. Use [PluginService] to request these transitions; calling
/// the callbacks directly does not update the manager's state or check dependencies.
///
/// Lifecycle callbacks run on the caller's thread. Registrations made during
/// load and enable belong to this activation. Use the registration helpers
/// outside those callbacks to associate resources with the plugin.
///
/// See [ProxyServer] for the ordering of commands, events and scheduled tasks.
public abstract class Plugin implements RegistrationScope.Owner {

	private volatile RegistrationScope scope;

	@ApiStatus.Internal
	public static RegistrationScope beginActivation(Plugin plugin) {
		plugin.scope = new RegistrationScope(plugin);
		return plugin.scope;
	}

	@ApiStatus.Internal
	@Override
	public final RegistrationScope registrationScope() {
		var current = scope;
		if (current == null)
			throw new IllegalStateException("Plugin has not been loaded");
		return current;
	}

	/// Binds implicit registrations to the current lifecycle callback only.
	private static final ScopedValue<Plugin> LIFECYCLE_OWNER = ScopedValue.newInstance();

	@ApiStatus.Internal
	public static Plugin registrationOwner() {
		return LIFECYCLE_OWNER.isBound() ? LIFECYCLE_OWNER.get() : null;
	}

	@ApiStatus.Internal
	public static void runLifecycle(Plugin owner, Runnable callback) {
		owner.scope.run(() -> ScopedValue.where(LIFECYCLE_OWNER, owner).run(callback));
	}

	private final ProxyServer proxyServer;

	protected Plugin(ProxyServer proxyServer) {
		this.proxyServer = Objects.requireNonNull(proxyServer, "proxyServer");
	}

	/// The same proxy supplied at construction, so plugins do not need to obtain
	/// individual services separately. Its listener has not started during startup callbacks.
	public final ProxyServer proxyServer() {
		return proxyServer;
	}

	/// Registers this plugin's event listeners until disable.
	protected final void registerListener(Object listener) {
		proxyServer.eventBus().registerHandler(this, listener);
	}

	/// Registers annotated commands until disable or explicit unregistration.
	protected final CommandRegistration registerCommands(Object handler) {
		return proxyServer.commandDispatcher().registerHandler(this, handler);
	}

	/// Register before the commands that use this type.
	protected final <T> void registerArgument(Class<T> type, Function<String, T> converter) {
		proxyServer.commandDispatcher().argumentParser().register(this, type, converter);
	}

	/// Registers a shared suggestion provider before its handlers, until plugin disable.
	protected final <T extends SuggestionProvider> void registerSuggestionProvider(Class<T> type, T provider) {
		proxyServer.commandDispatcher().suggestionProviders().register(this, type, provider);
	}

	/// Installs the proxy's single active provider until disable or explicit removal.
	protected final PermissionService.Registration registerPermissionProvider(PermissionProvider provider) {
		return proxyServer.permissionService().register(this, provider);
	}

	/// Publishes an implementation under a type shared with consuming plugins.
	protected final <T> ServiceRegistry.Registration registerService(Class<T> type, T service) {
		return proxyServer.services().register(this, type, service);
	}

	/// Available during enable and while enabled. Disable cancels all tasks,
	/// including those started during a failed activation.
	public final TaskScheduler scheduler() {
		return proxyServer.pluginService().scheduler(this);
	}

	/// The plugin's persistent storage directory, named after its manifest ID under
	/// the proxy's plugins directory. Registration assigns the path, and startup creates
	/// the directory before [#load()] runs. Disable and shutdown leave its contents intact.
	///
	/// @return the absolute, normalized directory path
	/// @throws IllegalStateException if called before the plugin has been registered
	public final Path dataDirectory() {
		return proxyServer.pluginService().dataDirectory(this);
	}

	/// Logs under this plugin's manifest ID using the proxy's logging configuration.
	/// Available during lifecycle callbacks and retained across disable, re-enable,
	/// and shutdown. The constructor runs before registration, so use this from [#load()] onward.
	///
	/// @throws IllegalStateException if called before the plugin has been registered
	public final Logger logger() {
		return proxyServer.pluginService().logger(this);
	}

	/// Prepare state needed for activation, such as validating configuration or building
	/// command handlers. The manager marks the plugin loaded only after this callback returns.
	///
	/// Dependencies have finished loading, but no plugin has been enabled yet. Defer work
	/// that needs an active dependency to [#enable()]. This callback runs once; subsequent
	/// re-enables reuse the loaded state. If it fails, [#disable()] still runs for cleanup.
	public void load() { }

	/// Activate the plugin's behavior, for example by registering commands or starting
	/// tasks. All plugins have loaded and this plugin's declared dependencies are enabled.
	/// On initial startup, the network listener starts only after every plugin enables.
	///
	/// A plugin becomes enabled only after this callback returns successfully. This
	/// callback can run again after a runtime disable, so resources created here must
	/// be released by [#disable()]. An activation failure also invokes that cleanup callback.
	public void enable() { }

	/// Release resources such as files and connections. Before calling this method
	/// the proxy closes registration and cancels scheduled tasks. Running callbacks
	/// can still finish. Avoid closing resources while a callback is using them.
	///
	/// After this method returns or throws, the proxy removes owned registrations.
	/// Register them in [#enable()] so they return on re-enable. An old listener,
	/// command or scheduled task cannot register into the next activation.
	///
	/// This callback also runs after a partially completed load or enable, so tolerate
	/// resources that were never created. The manager clears the enabled flag before
	/// calling it. Runtime disabling keeps the instance loaded for later re-enabling.
	///
	/// During proxy shutdown the listener stops first, then dependents are disabled
	/// before their dependencies. Each activation receives one cleanup attempt, even
	/// if cleanup throws.
	public void disable() { }

}

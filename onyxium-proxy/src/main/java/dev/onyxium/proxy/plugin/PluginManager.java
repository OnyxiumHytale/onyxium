package dev.onyxium.proxy.plugin;

import module java.base;
import org.jetbrains.annotations.ApiStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.onyxium.eventbus.RegistrationScope;
import dev.onyxium.proxy.api.ProxyServer;
import dev.onyxium.proxy.api.plugin.Plugin;
import dev.onyxium.proxy.api.plugin.PluginManifest;
import dev.onyxium.proxy.api.plugin.PluginService;
import dev.onyxium.proxy.api.scheduler.TaskScheduler;
import dev.onyxium.proxy.api.service.ServiceRegistry;
import dev.onyxium.proxy.io.NettyNetworkManager;
import dev.onyxium.proxy.lifecycle.Lifecycle;
import dev.onyxium.proxy.lifecycle.LifecycleException;

@ApiStatus.Internal
public final class PluginManager implements PluginService, Lifecycle {

	ProxyServer proxy;

	Path pluginsDirectory;

	Map<String, Registration> registrations = new LinkedHashMap<>();

	List<Registration> loadOrder = List.of();

	// Lifecycle callbacks and dependency checks share one monitor. Queries never wait for callbacks.
	Phase phase = Phase.REGISTERING;

	private final PluginServices services = new PluginServices(this);

	public PluginManager(ProxyServer proxy) {
		this(proxy, Path.of("plugins"));
	}

	public PluginManager(ProxyServer proxy, Path pluginsDirectory) {
		this.proxy = Objects.requireNonNull(proxy, "proxy");
		this.pluginsDirectory = Objects.requireNonNull(pluginsDirectory, "pluginsDirectory").toAbsolutePath().normalize();
	}

	/// Adds an instance and its metadata to the pending startup set without invoking
	/// callbacks. It is not visible through loaded-plugin queries until its load succeeds.
	/// Registration closes when startup begins. IDs and instance identities must be unique.
	///
	/// Dependencies may be registered afterward: the complete graph is checked at startup,
	/// so registration order does not determine callback order.
	/// The plugin's data path is assigned here; the directory is created before its load callback.
	public synchronized void register(PluginManifest manifest, Plugin plugin) {
		requirePhase(Phase.REGISTERING);
		Objects.requireNonNull(manifest, "manifest");
		Objects.requireNonNull(plugin, "plugin");
		if (registrations.containsKey(manifest.id())) {
			throw new IllegalArgumentException("Duplicate plugin ID '" + manifest.id() + "'");
		}
		if (registrations.values().stream().anyMatch(registration -> registration.plugin == plugin)) {
			throw new IllegalArgumentException("Plugin instance is already registered");
		}
		var dataDirectory = pluginsDirectory.resolve(manifest.id());
		registrations.put(manifest.id(), new Registration(manifest, plugin, dataDirectory));
	}

	public ServiceRegistry services() {
		return services;
	}

	@Override
	public Optional<Plugin> plugin(String id) {
		return loadedRegistration(id).map(registration -> registration.plugin);
	}

	@Override
	public List<Plugin> plugins() {
		return loadOrder.stream().filter(registration -> registration.loaded).map(registration -> registration.plugin).toList();
	}

	/// Only scan JARs loaded by the proxy. Embedded plugins can share the proxy's
	/// class path and must not publish unrelated resources from it.
	public static List<Path> pluginJars(PluginService service) {
		return service.plugins().stream()
			.map(plugin -> plugin.getClass().getClassLoader())
			.filter(PluginClassLoader.class::isInstance)
			.map(loader -> ((PluginClassLoader) loader).jar.path())
			.toList();
	}

	@Override
	public Optional<PluginManifest> manifest(String id) {
		return loadedRegistration(id).map(registration -> registration.manifest);
	}

	@Override
	public Path dataDirectory(Plugin plugin) {
		return requireRegistered(plugin).dataDirectory;
	}

	@Override
	public Logger logger(Plugin plugin) {
		return requireRegistered(plugin).logger;
	}

	@Override
	public TaskScheduler scheduler(Plugin plugin) {
		var scheduler = requireRegistered(plugin).scheduler;
		RegistrationScope.of(plugin).checkOpen();
		if (scheduler == null)
			throw new IllegalStateException("Plugin has no active scheduler");
		return scheduler;
	}

	@Override
	public boolean isLoaded(String id) {
		return loadedRegistration(id).isPresent();
	}

	@Override
	public boolean isEnabled(String id) {
		return loadedRegistration(id).filter(registration -> registration.enabled).isPresent();
	}

	/// Discovers JAR manifests in the plugins directory, validates dependencies, and
	/// constructs entry classes with the proxy API using one loader per JAR. Calls every
	/// load callback in dependency order, then
	/// enables every plugin in that order. No enable callback runs before all loads finish.
	/// The proxy starts its network listener only after this method succeeds.
	///
	/// A callback failure aborts startup and triggers reverse-order cleanup, including
	/// the failing instance and loaded instances that were never enabled. Cleanup errors
	/// are retained alongside the startup failure, and the manager becomes stopped.
	///
	/// @throws LifecycleException if required dependencies are missing, form a cycle, or a callback fails
	/// @throws IllegalStateException if startup has already begun or the manager has stopped
	@Override
	public synchronized void start() {
		requirePhase(Phase.REGISTERING);
		phase = Phase.TRANSITIONING;
		try {
			discover();
			loadOrder = resolveOrder();
			for (var registration : loadOrder) {
				load(registration);
			}
			for (var registration : loadOrder) {
				enable(registration);
			}
			phase = Phase.RUNNING;
		}
		catch (RuntimeException | Error failure) {
			var startupFailure = new LifecycleException("Plugin startup failed: " + failure.getMessage(), failure);
			try {
				stopAll();
			}
			catch (LifecycleException cleanupFailure) {
				startupFailure.addSuppressed(cleanupFailure);
			}
			phase = Phase.STOPPED;
			throw startupFailure;
		}
	}

	void discover() {
		List<PluginJar> jars;
		try {
			Files.createDirectories(pluginsDirectory);
			try (var paths = Files.list(pluginsDirectory)) {
				jars = paths.filter(Files::isRegularFile).filter(PluginManager::isJar).sorted().map(PluginJar::read).toList();
			}
		}
		catch (IOException | UncheckedIOException failure) {
			throw new LifecycleException("Could not discover plugins in " + pluginsDirectory, failure);
		}
		var ids = new HashSet<>(registrations.keySet());
		for (var jar : jars) {
			var added = ids.add(jar.manifest().id());
			if (!added) {
				throw new LifecycleException("Duplicate plugin ID '" + jar.manifest().id() + "' in " + jar.path());
			}
		}
		for (var jar : jars) {
			registrations.put(jar.manifest().id(), new Registration(jar, pluginsDirectory.resolve(jar.manifest().id())));
		}
	}

	static boolean isJar(Path path) {
		return path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar");
	}

	@Override
	public void enable(String id) {
		NettyNetworkManager.requireOffEventLoop(proxy);
		enablePlugin(id);
	}

	private synchronized void enablePlugin(String id) {
		requirePhase(Phase.RUNNING);
		var registration = requireLoaded(id);
		if (registration.enabled) {
			return;
		}
		requireEnabledDependencies(registration);
		phase = Phase.TRANSITIONING;
		try {
			enable(registration);
		}
		catch (RuntimeException | Error failure) {
			var enableFailure = new LifecycleException("Could not enable plugin '" + id + "'", failure);
			try {
				disable(registration);
			}
			catch (RuntimeException | Error cleanupFailure) {
				enableFailure.addSuppressed(cleanupFailure);
			}
			throw enableFailure;
		}
		finally {
			phase = Phase.RUNNING;
		}
	}

	@Override
	public void disable(String id) {
		NettyNetworkManager.requireOffEventLoop(proxy);
		disablePlugin(id);
	}

	private synchronized void disablePlugin(String id) {
		requirePhase(Phase.RUNNING);
		var registration = requireLoaded(id);
		if (!registration.enabled) {
			return;
		}
		var dependents = loadOrder.stream()
			.filter(dependent -> dependent.enabled)
			.filter(dependent -> dependent.manifest.dependencies().contains(id))
			.map(dependent -> dependent.manifest.id())
			.toList();
		if (!dependents.isEmpty()) {
			throw new IllegalStateException("Plugin '" + id + "' is required by enabled plugins " + dependents);
		}
		phase = Phase.TRANSITIONING;
		try {
			disable(registration);
		}
		catch (RuntimeException | Error failure) {
			throw new LifecycleException("Could not disable plugin '" + id + "'", failure);
		}
		finally {
			phase = Phase.RUNNING;
		}
	}

	/// Cleans up in reverse dependency order and removes instances from loaded-plugin queries.
	/// The proxy stops its network listener before invoking this method. Cleanup includes
	/// loaded instances that never enabled, but skips an activation already cleaned up.
	///
	/// One plugin's cleanup failure does not prevent other plugins from being disabled.
	/// Failures are collected as suppressed exceptions. A stopped manager cannot restart;
	/// calling shutdown again does not repeat callbacks.
	///
	/// @throws LifecycleException if any cleanup callback fails
	/// @throws IllegalStateException if called during another lifecycle transition
	@Override
	public synchronized void shutdown() {
		if (phase == Phase.STOPPED) {
			return;
		}
		if (phase == Phase.TRANSITIONING) {
			throw new IllegalStateException("A plugin lifecycle transition is already running");
		}
		phase = Phase.TRANSITIONING;
		try {
			stopAll();
		}
		finally {
			phase = Phase.STOPPED;
		}
	}

	List<Registration> resolveOrder() {
		// Required edges always win. Add optional edges only when both startup
		// order and class-loader delegation can remain acyclic.
		for (var plugin : registrations.values()) {
			for (var id : plugin.manifest.optionalDependencies()) {
				if (registrations.containsKey(id) && !dependsOn(id, plugin.manifest.id(), new HashSet<>()))
					plugin.loadDependencies.add(id);
			}
		}
		var ordered = new ArrayList<Registration>();
		var visiting = new LinkedHashSet<String>();
		var visited = new HashSet<String>();
		for (var registration : registrations.values()) {
			visit(registration, visiting, visited, ordered);
		}
		return List.copyOf(ordered);
	}

	private boolean dependsOn(String id, String target, Set<String> seen) {
		if (id.equals(target))
			return true;
		var registration = registrations.get(id);
		return registration != null && seen.add(id) && registration.loadDependencies.stream()
			.anyMatch(dependency -> dependsOn(dependency, target, seen));
	}

	void visit(Registration registration, Set<String> visiting, Set<String> visited, List<Registration> ordered) {
		var id = registration.manifest.id();
		if (visited.contains(id)) {
			return;
		}
		if (visiting.contains(id)) {
			throw new LifecycleException("Plugin dependency cycle: " + visiting + " -> " + id);
		}
		visiting.add(id);
		for (var dependencyId : registration.loadDependencies) {
			var dependency = registrations.get(dependencyId);
			if (dependency == null) {
				throw new LifecycleException("Plugin '" + id + "' requires missing plugin '" + dependencyId + "'");
			}
			visit(dependency, visiting, visited, ordered);
		}
		visiting.remove(id);
		visited.add(id);
		ordered.add(registration);
	}

	void load(Registration registration) {
		try {
			Files.createDirectories(registration.dataDirectory);
			if (registration.jar != null) {
				var dependencies = registration.loadDependencies.stream()
					.map(id -> registrations.get(id).classLoader).filter(Objects::nonNull).toList();
				registration.classLoader = new PluginClassLoader(registration.jar, dependencies);
				registration.plugin = registration.classLoader.instantiate(proxy);
			}
			registration.scope = Plugin.beginActivation(registration.plugin);
			invoke(registration, registration.plugin::load);
			registration.loaded = true;
		}
		catch (IOException failure) {
			throw new LifecycleException("Could not create data directory for plugin '" + registration.manifest.id() + "'", failure);
		}
		catch (RuntimeException | Error failure) {
			throw new LifecycleException("Could not load plugin '" + registration.manifest.id() + "'", failure);
		}
	}

	void enable(Registration registration) {
		if (registration.scope == null)
			registration.scope = Plugin.beginActivation(registration.plugin);
		registration.scheduler = new PluginScheduler(registration.plugin, registration.scope);
		try {
			invoke(registration, registration.plugin::enable);
			registration.enabled = true;
		}
		catch (RuntimeException | Error failure) {
			throw new LifecycleException("Could not enable plugin '" + registration.manifest.id() + "'", failure);
		}
	}

	void requireEnabledDependencies(Registration registration) {
		var dependencies = registration.manifest.dependencies().stream().filter(id -> !isEnabled(id)).toList();
		if (!dependencies.isEmpty()) {
			throw new IllegalStateException("Plugin '" + registration.manifest.id() + "' requires enabled plugins " + dependencies);
		}
	}

	void disable(Registration registration) {
		registration.enabled = false;
		if (registration.scope == null) {
			return;
		}
		registration.scope.close();
		if (registration.scheduler != null) {
			registration.scheduler.close();
			registration.scheduler = null;
		}
		try {
			invoke(registration, registration.plugin::disable);
		}
		finally {
			var events = proxy.eventBus();
			if (events != null) {
				events.unregister(registration.plugin);
			}

			var commands = proxy.commandDispatcher();
			var permissions = proxy.permissionService();

			if (commands != null) {
				commands.unregister(registration.plugin);
			}

			if (permissions != null) {
				permissions.unregister(registration.plugin);
			}
			registration.scope = null;
			services.unregister(registration.plugin);
		}
	}

	/// Plugin SPI discovery must use its own loader, and a callback must not leave
	/// the caller's thread attached to that loader after returning or throwing.
	void invoke(Registration registration, Runnable callback) {
		var thread = Thread.currentThread();
		var previous = thread.getContextClassLoader();
		if (registration.classLoader != null) {
			thread.setContextClassLoader(registration.classLoader);
		}
		try {
			var events = proxy.eventBus();
			Plugin.runLifecycle(registration.plugin, () -> {
				if (events == null)
					callback.run();
				else
					events.withOwner(registration.plugin, callback);
			});
		}
		finally {
			thread.setContextClassLoader(previous);
		}
	}

	void stopAll() {
		var shutdownFailure = new LifecycleException("One or more plugins failed to disable");
		for (var registration : loadOrder.reversed()) {
			try {
				disable(registration);
			}
			catch (RuntimeException | Error failure) {
				shutdownFailure.addSuppressed(new LifecycleException("Could not disable plugin '" + registration.manifest.id() + "'", failure));
			}
			finally {
				registration.loaded = false;
				closeLoader(registration, shutdownFailure);
			}
		}
		if (shutdownFailure.getSuppressed().length != 0) {
			throw shutdownFailure;
		}
	}

	void closeLoader(Registration registration, LifecycleException shutdownFailure) {
		if (registration.classLoader == null) {
			return;
		}
		try {
			registration.classLoader.close();
		}
		catch (IOException failure) {
			shutdownFailure.addSuppressed(new LifecycleException("Could not close class loader for plugin '" + registration.manifest.id() + "'", failure));
		}
	}

	Optional<Registration> loadedRegistration(String id) {
		return Optional.ofNullable(registrations.get(Objects.requireNonNull(id, "id"))).filter(registration -> registration.loaded);
	}

	Registration requireLoaded(String id) {
		return loadedRegistration(id).orElseThrow(() -> new IllegalArgumentException("Plugin '" + id + "' is not loaded"));
	}

	Registration requireRegistered(Plugin plugin) {
		Objects.requireNonNull(plugin, "plugin");
		return registrations.values().stream()
			.filter(registration -> registration.plugin == plugin)
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("Plugin has not been registered"));
	}

	void requirePhase(Phase expected) {
		if (phase != expected) {
			throw new IllegalStateException("Plugin manager is " + phase);
		}
	}

	enum Phase {
		REGISTERING, TRANSITIONING, RUNNING, STOPPED
	}

	static final class Registration {

		PluginManifest manifest;

		final List<String> loadDependencies;

		Plugin plugin;

		Path dataDirectory;

		Logger logger;

		PluginJar jar;

		PluginClassLoader classLoader;

		volatile boolean loaded;

		volatile boolean enabled;

		volatile PluginScheduler scheduler;

		RegistrationScope scope;

		Registration(PluginManifest manifest, Plugin plugin, Path dataDirectory) {
			this.manifest = manifest;
			this.loadDependencies = new ArrayList<>(manifest.dependencies());
			this.plugin = plugin;
			this.dataDirectory = dataDirectory;
			this.logger = LoggerFactory.getLogger(manifest.id());
		}

		Registration(PluginJar jar, Path dataDirectory) {
			this(jar.manifest(), null, dataDirectory);
			this.jar = jar;
		}

	}

}

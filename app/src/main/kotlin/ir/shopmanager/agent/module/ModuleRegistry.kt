package ir.shopmanager.agent.module

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.registry.ToolManifest
import ir.shopmanager.agent.registry.ToolRegistry
import ir.shopmanager.core.common.AppError
import ir.shopmanager.core.common.AppLogger
import ir.shopmanager.core.common.Outcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject

/** Lifecycle state of one module as the registry and the UI see it. */
enum class ModuleLifecycleState {
    Registered,
    Started,
    Stopped,
    Failed,
    Disabled,
}

/** One module as the UI sees it: its manifest plus the runtime state. */
data class ModuleRecord(
    val manifest: ModuleManifest,
    val state: ModuleLifecycleState,
    val lastHealth: ModuleHealth? = null,
    val errorFa: String? = null,
)

/**
 * In-memory [EventBus] that replays the last [replaySize] events to new subscribers.
 *
 * Each subscriber first receives the kept history (oldest first) and then live events, so
 * there is no gap between replay and live delivery. [publish] is non-suspending: the event
 * is appended to the bounded history and offered to the live flow.
 */
class InMemoryEventBus(private val replaySize: Int = 100) : EventBus {
    private val lock = Any()
    private val history = ArrayDeque<ModuleEvent>()
    private val live = MutableSharedFlow<ModuleEvent>(extraBufferCapacity = 64)

    override fun publish(event: ModuleEvent) {
        synchronized(lock) {
            history.addLast(event)
            while (history.size > replaySize) history.removeFirst()
        }
        live.tryEmit(event)
    }

    override fun subscribe(moduleId: String?): Flow<ModuleEvent> {
        val matches: (ModuleEvent) -> Boolean = { moduleId == null || it.moduleId == moduleId }
        return flow {
            val replayed = synchronized(lock) { history.toList() }
            replayed.filter(matches).forEach { emit(it) }
            live.asSharedFlow().filter(matches).collect { emit(it) }
        }
    }
}

/**
 * Lifecycle and dependency management for [ModuleApi]s.
 *
 * Modules are compiled-in Kotlin classes (no dynamic loading, no network). The registry
 * validates the manifest, resolves dependencies and tracks state in a [StateFlow] the UI
 * can observe. Lifecycle calls are serialized by a mutex.
 *
 * Tool registration is delegated to [ToolRegistry] through a small owner-bound context so a
 * module can only touch tools it owns (same rule as the plugin host).
 */
class ModuleRegistry(
    private val toolRegistry: ToolRegistry,
    private val logger: AppLogger? = null,
    val eventBus: EventBus = InMemoryEventBus(),
    /** Version of the module API this runtime implements; modules declare a compat range against it. */
    private val runtimeApiVersion: String = "1.0.0",
    private val allowedPermissions: Set<String> = DEFAULT_PERMISSIONS,
    private val approvalHandler: (suspend (moduleId: String, reason: String) -> Boolean)? = null,
    /** Compiled-in modules registered at construction, for the composition root. */
    modules: List<ModuleApi> = emptyList(),
) {
    private val mutex = Mutex()
    private val modules = LinkedHashMap<String, ModuleApi>()
    private val states = LinkedHashMap<String, ModuleLifecycleState>()
    private val errors = LinkedHashMap<String, String?>()
    private val health = LinkedHashMap<String, ModuleHealth?>()
    private val settings = LinkedHashMap<String, ModuleSettings>()
    private val previousVersions = LinkedHashMap<String, ModuleApi>()

    private val _records = MutableStateFlow<List<ModuleRecord>>(emptyList())
    val records: StateFlow<List<ModuleRecord>> = _records.asStateFlow()

    init {
        // Pre-register compiled-in modules. Validation happens in register(); we keep the
        // constructor non-suspending and surface invalid manifests as Failed records.
        for (module in modules) {
            val manifest = module.manifest
            val manifestErrors = manifest.validate()
            val unknown = manifest.permissions.filterNot { it in allowedPermissions }
            when {
                manifestErrors.isNotEmpty() -> {
                    this.modules[manifest.id] = module
                    markFailed(manifest.id, "ثبت ماژول «${manifest.name.ifBlank { manifest.id }}» ممکن نشد: ${manifestErrors.joinToString(" ")}")
                }
                unknown.isNotEmpty() -> {
                    this.modules[manifest.id] = module
                    markFailed(manifest.id, "ماژول «${manifest.name}» مجوزهای ناشناخته درخواست کرده است: ${unknown.joinToString("، ")}")
                }
                !compatibleWithRuntime(manifest) -> {
                    this.modules[manifest.id] = module
                    markFailed(manifest.id, "ماژول «${manifest.name}» با نسخهٔ فعلی برنامه سازگار نیست (نیاز: ${compatRangeLabel(manifest)}، فعلی: $runtimeApiVersion).")
                }
                this.modules.containsKey(manifest.id) -> {
                    logger?.w(TAG, "duplicate module id ${manifest.id}; ignoring")
                }
                else -> {
                    this.modules[manifest.id] = module
                    states[manifest.id] = ModuleLifecycleState.Registered
                    errors[manifest.id] = null
                    health[manifest.id] = null
                    settings[manifest.id] = MapModuleSettings()
                }
            }
        }
        publishSnapshot()
    }

    /**
     * Registers [module] in the [ModuleLifecycleState.Registered] state.
     *
     * Duplicate ids are rejected. The manifest is validated on registration so a broken
     * manifest is caught before any lifecycle method runs.
     */
    suspend fun register(module: ModuleApi): Outcome<Unit> = mutex.withLock {
        val manifest = module.manifest
        val manifestErrors = manifest.validate()
        if (manifestErrors.isNotEmpty()) {
            return@withLock failure(
                "ثبت ماژول «${manifest.name.ifBlank { manifest.id }}» ممکن نشد: ${manifestErrors.joinToString(" ")}",
            )
        }
        if (modules.containsKey(manifest.id)) {
            return@withLock failure("ماژول «${manifest.id}» قبلاً ثبت شده است.")
        }
        val unknown = manifest.permissions.filterNot { it in allowedPermissions }
        if (unknown.isNotEmpty()) {
            return@withLock failure(
                "ماژول «${manifest.name}» مجوزهای ناشناخته درخواست کرده است: ${unknown.joinToString("، ")}",
            )
        }
        if (!compatibleWithRuntime(manifest)) {
            return@withLock failure(
                "ماژول «${manifest.name}» با نسخهٔ فعلی برنامه سازگار نیست (نیاز: ${compatRangeLabel(manifest)}، فعلی: $runtimeApiVersion).",
            )
        }
        modules[manifest.id] = module
        states[manifest.id] = ModuleLifecycleState.Registered
        errors[manifest.id] = null
        health[manifest.id] = null
        settings.putIfAbsent(manifest.id, MapModuleSettings())
        publishSnapshot()
        logger?.i(TAG, "registered module ${manifest.id} ${manifest.version}")
        Outcome.Ok(Unit)
    }

    /**
     * Starts [id] and, if needed, its transitive dependencies in dependency order.
     *
     * - A missing dependency fails the start with a Persian error.
     * - A cycle is detected and reported.
     * - A dependency that is [ModuleLifecycleState.Failed] or [ModuleLifecycleState.Disabled]
     *   blocks the dependent.
     * - Starting an already started module is idempotent.
     */
    suspend fun start(id: String): Outcome<Unit> = mutex.withLock {
        val module = modules[id] ?: return@withLock failure("ماژول «$id» پیدا نشد.")
        val state = states[id] ?: ModuleLifecycleState.Registered
        if (state == ModuleLifecycleState.Started) return@withLock Outcome.Ok(Unit)
        if (state == ModuleLifecycleState.Disabled) {
            return@withLock failure("ماژول «${module.manifest.name}» غیرفعال است؛ ابتدا آن را فعال کنید.")
        }

        val order = resolveStartOrder(id) ?: return@withLock failure(lastResolutionError ?: "حل وابستگی‌های ماژول «$id» ممکن نشد.")

        for (depId in order) {
            val depState = states[depId] ?: ModuleLifecycleState.Registered
            if (depState == ModuleLifecycleState.Started) continue
            if (depState == ModuleLifecycleState.Disabled) {
                val name = modules[depId]?.manifest?.name ?: depId
                markFailed(id, "وابستگی «$name» غیرفعال است و نمی‌توان ماژول «${module.manifest.name}» را راه‌اندازی کرد.")
                publishSnapshot()
                return@withLock failure(errors[id] ?: "وابستگی غیرفعال است.")
            }
            if (depState == ModuleLifecycleState.Failed) {
                val name = modules[depId]?.manifest?.name ?: depId
                markFailed(id, "وابستگی «$name» در وضعیت خطا قرار دارد و نمی‌توان ماژول «${module.manifest.name}» را راه‌اندازی کرد.")
                publishSnapshot()
                return@withLock failure(errors[id] ?: "وابستگی خراب است.")
            }
            val dep = modules[depId] ?: run {
                markFailed(id, "وابستگی «$depId» پیدا نشد؛ راه‌اندازی ماژول «${module.manifest.name}» ممکن نیست.")
                publishSnapshot()
                return@withLock failure(errors[id] ?: "وابستگی پیدا نشد.")
            }
            val result = startOne(dep)
            if (result is Outcome.Err) {
                // If a dependency failed, mark the originally requested module as failed too
                // (unless it is the one that failed).
                if (depId != id) {
                    markFailed(id, "راه‌اندازی وابستگی «${dep.manifest.name}» ناموفق بود؛ ماژول «${module.manifest.name}» شروع نشد.")
                }
                publishSnapshot()
                return@withLock result
            }
        }
        publishSnapshot()
        Outcome.Ok(Unit)
    }

    /** Stops [id] without touching other modules. Stopping a non-started module is safe. */
    suspend fun stop(id: String): Outcome<Unit> = mutex.withLock {
        val module = modules[id] ?: return@withLock failure("ماژول «$id» پیدا نشد.")
        stopOne(module)
        publishSnapshot()
        Outcome.Ok(Unit)
    }

    /** Disables [id]: stops it (if started) and prevents future starts until [enable]d. */
    suspend fun disable(id: String): Outcome<Unit> = mutex.withLock {
        val module = modules[id] ?: return@withLock failure("ماژول «$id» پیدا نشد.")
        if (states[id] == ModuleLifecycleState.Started) {
            stopOne(module)
        }
        states[id] = ModuleLifecycleState.Disabled
        errors[id] = null
        publishSnapshot()
        logger?.i(TAG, "disabled module $id")
        Outcome.Ok(Unit)
    }

    /** Re-enables a disabled module (moves it to [ModuleLifecycleState.Stopped]). */
    suspend fun enable(id: String): Outcome<Unit> = mutex.withLock {
        if (!modules.containsKey(id)) return@withLock failure("ماژول «$id» پیدا نشد.")
        val state = states[id]
        if (state != ModuleLifecycleState.Disabled) return@withLock Outcome.Ok(Unit)
        states[id] = ModuleLifecycleState.Stopped
        errors[id] = null
        publishSnapshot()
        logger?.i(TAG, "enabled module $id")
        Outcome.Ok(Unit)
    }

    /**
     * Replaces the module registered under [id] with [newModule] (same id).
     *
     * The current instance is stopped, kept for [rollback], then the new one is registered
     * and started. If the new one fails to start, the registry reports the failure but keeps
     * the old version available for [rollback].
     */
    suspend fun update(id: String, newModule: ModuleApi): Outcome<Unit> = mutex.withLock {
        val current = modules[id] ?: return@withLock failure("ماژول «$id» پیدا نشد.")
        if (newModule.manifest.id != id) {
            return@withLock failure("شناسهٔ ماژول جدید با «$id» هم‌خوانی ندارد.")
        }
        val manifestErrors = newModule.manifest.validate()
        if (manifestErrors.isNotEmpty()) {
            return@withLock failure(
                "به‌روزرسانی ماژول «$id» ممکن نشد: ${manifestErrors.joinToString(" ")}",
            )
        }
        val unknown = newModule.manifest.permissions.filterNot { it in allowedPermissions }
        if (unknown.isNotEmpty()) {
            return@withLock failure(
                "ماژول «${newModule.manifest.name}» مجوزهای ناشناخته درخواست کرده است: ${unknown.joinToString("، ")}",
            )
        }

        if (states[id] == ModuleLifecycleState.Started) {
            stopOne(current)
        }
        previousVersions[id] = current
        modules[id] = newModule
        states[id] = ModuleLifecycleState.Registered
        errors[id] = null
        health[id] = null
        settings.putIfAbsent(id, MapModuleSettings())
        logger?.i(TAG, "updated module $id to ${newModule.manifest.version} (previous kept for rollback)")

        val result = startOne(newModule)
        if (result is Outcome.Err) {
            // Keep the failed new version registered but signal failure; rollback is possible.
            publishSnapshot()
            return@withLock result
        }
        publishSnapshot()
        Outcome.Ok(Unit)
    }

    /**
     * Rolls [id] back to the version that was active before the last [update].
     *
     * Fails when there is no previous version. The rolled-back version is started.
     */
    suspend fun rollback(id: String): Outcome<Unit> = mutex.withLock {
        val previous = previousVersions[id]
            ?: return@withLock failure("نسخهٔ قبلی برای ماژول «$id» در دسترس نیست.")
        val current = modules[id]
        if (current != null && states[id] == ModuleLifecycleState.Started) {
            stopOne(current)
        }
        modules[id] = previous
        states[id] = ModuleLifecycleState.Registered
        errors[id] = null
        health[id] = null
        previousVersions.remove(id)
        logger?.i(TAG, "rolling back module $id to ${previous.manifest.version}")
        val result = startOne(previous)
        publishSnapshot()
        result
    }

    /** Runs [ModuleApi.healthCheck] for [id] and updates the stored health/state. */
    suspend fun health(id: String): Outcome<ModuleHealth> = mutex.withLock {
        val module = modules[id] ?: return@withLock failureHealth("ماژول «$id» پیدا نشد.")
        val result = runCatching { module.healthCheck() }
        val report = result.getOrElse { e ->
            if (e is CancellationException) throw e
            logger?.e(TAG, "health check threw for $id", e)
            ModuleHealth.Unhealthy("بررسی سلامت ماژول «${module.manifest.name}» با خطا مواجه شد: ${e.message ?: "خطای نامشخص"}")
        }
        health[id] = report
        if (report is ModuleHealth.Unhealthy && states[id] == ModuleLifecycleState.Started) {
            // A started module that reports unhealthy is marked failed and its tools are removed.
            unregisterOwnedTools(id)
            runCatching { module.stop() }
            states[id] = ModuleLifecycleState.Failed
            errors[id] = report.messageFa
            logger?.w(TAG, "module $id became unhealthy: ${report.messageFa}")
        }
        publishSnapshot()
        Outcome.Ok(report)
    }

    /** Snapshot of every registered module in registration order. */
    fun list(): List<ModuleRecord> = _records.value

    /** Returns the current record for [id], or null. */
    fun get(id: String): ModuleRecord? = _records.value.firstOrNull { it.manifest.id == id }

    /** True when [id] is registered and currently started. */
    fun isStarted(id: String): Boolean = get(id)?.state == ModuleLifecycleState.Started

    // ---- internal ----

    private var lastResolutionError: String? = null

    /**
     * Resolves the start order for [targetId] (dependencies first, target last).
     * Returns null on cycle or missing dependency and sets [lastResolutionError].
     */
    private fun resolveStartOrder(targetId: String): List<String>? {
        lastResolutionError = null
        val visited = LinkedHashSet<String>()
        val visiting = LinkedHashSet<String>()
        val order = mutableListOf<String>()

        fun visit(id: String): Boolean {
            if (visited.contains(id)) return true
            if (visiting.contains(id)) {
                val cycle = (visiting.dropWhile { it != id } + id).joinToString(" -> ")
                lastResolutionError = "وابستگی چرخه‌ای شناسایی شد: $cycle"
                return false
            }
            val module = modules[id]
            if (module == null) {
                lastResolutionError = "وابستگی «$id» پیدا نشد."
                return false
            }
            visiting.add(id)
            for (dep in module.manifest.dependencies) {
                if (!visit(dep)) return false
            }
            visiting.remove(id)
            visited.add(id)
            order.add(id)
            return true
        }

        return if (visit(targetId)) order else null
    }

    /** Starts a single module (caller holds [mutex], dependencies already satisfied). */
    private suspend fun startOne(module: ModuleApi): Outcome<Unit> {
        val id = module.manifest.id
        val state = states[id] ?: ModuleLifecycleState.Registered
        if (state == ModuleLifecycleState.Started) return Outcome.Ok(Unit)
        if (state == ModuleLifecycleState.Disabled) {
            return failure("ماژول «${module.manifest.name}» غیرفعال است.")
        }
        // A dependency that failed or is missing blocks this module.
        for (depId in module.manifest.dependencies) {
            val depState = states[depId]
            if (depState != ModuleLifecycleState.Started) {
                val depName = modules[depId]?.manifest?.name ?: depId
                val reason = when (depState) {
                    ModuleLifecycleState.Failed -> "وابستگی «$depName» در وضعیت خطا قرار دارد و نمی‌توان ماژول «${module.manifest.name}» را راه‌اندازی کرد."
                    ModuleLifecycleState.Disabled -> "وابستگی «$depName» غیرفعال است و نمی‌توان ماژول «${module.manifest.name}» را راه‌اندازی کرد."
                    null -> "وابستگی «$depName» پیدا نشد؛ راه‌اندازی ماژول «${module.manifest.name}» ممکن نیست."
                    else -> "وابستگی «$depName» هنوز راه‌اندازی نشده است؛ راه‌اندازی ماژول «${module.manifest.name}» ممکن نیست."
                }
                markFailed(id, reason)
                return failure(reason)
            }
        }

        val ctx = BoundModuleContext(
            moduleId = id,
            toolRegistry = toolRegistry,
            logger = logger,
            bus = eventBus,
            settings = settings.getOrPut(id) { MapModuleSettings() },
            grantedPermissions = module.manifest.permissions.toSet(),
            approvalHandler = { reason -> approvalHandler?.invoke(id, reason) ?: false },
        )
        val before = ownedToolIds(id)
        return try {
            module.start(ctx)
            states[id] = ModuleLifecycleState.Started
            errors[id] = null
            health[id] = ModuleHealth.Healthy
            logger?.i(TAG, "started module $id")
            Outcome.Ok(Unit)
        } catch (e: CancellationException) {
            rollbackTools(id, before)
            throw e
        } catch (e: Exception) {
            rollbackTools(id, before)
            val reason = "راه‌اندازی ماژول «${module.manifest.name}» با خطا مواجه شد: ${e.message ?: "خطای نامشخص"}"
            logger?.e(TAG, "start failed for $id", e)
            markFailed(id, reason)
            failure(reason)
        }
    }

    /** Stops a single module (caller holds [mutex]). */
    private suspend fun stopOne(module: ModuleApi) {
        val id = module.manifest.id
        val state = states[id] ?: ModuleLifecycleState.Registered
        if (state != ModuleLifecycleState.Started) {
            // Nothing is running: only a fresh module moves to Stopped; a failed one keeps
            // its error until it is explicitly restarted, so the UI can still show why.
            if (state == ModuleLifecycleState.Registered) {
                states[id] = ModuleLifecycleState.Stopped
            }
            return
        }
        unregisterOwnedTools(id)
        try {
            module.stop()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger?.e(TAG, "stop failed for $id", e)
        }
        states[id] = ModuleLifecycleState.Stopped
        errors[id] = null
        logger?.i(TAG, "stopped module $id")
    }

    private fun markFailed(id: String, reason: String) {
        states[id] = ModuleLifecycleState.Failed
        errors[id] = reason
        health[id] = ModuleHealth.Unhealthy(reason)
    }

    private fun ownedToolIds(moduleId: String): Set<String> =
        toolRegistry.list().asSequence()
            .filter { it.manifest.source == moduleId }
            .map { it.manifest.id }
            .toSet()

    private fun unregisterOwnedTools(moduleId: String) {
        val ids = ownedToolIds(moduleId)
        ids.forEach { toolRegistry.unregister(it) }
        if (ids.isNotEmpty()) logger?.i(TAG, "unregistered ${ids.size} tool(s) of $moduleId")
    }

    private fun rollbackTools(moduleId: String, keep: Set<String>) {
        val added = ownedToolIds(moduleId) - keep
        added.forEach { toolRegistry.unregister(it) }
        if (added.isNotEmpty()) logger?.w(TAG, "rolled back ${added.size} tool(s) of $moduleId: ${added.joinToString()}")
    }

    private fun publishSnapshot() {
        _records.value = modules.values.map { module ->
            val id = module.manifest.id
            ModuleRecord(
                manifest = module.manifest,
                state = states[id] ?: ModuleLifecycleState.Registered,
                lastHealth = health[id],
                errorFa = errors[id],
            )
        }
    }

    private fun failure(message: String): Outcome<Unit> = Outcome.Err(AppError.Unknown(message))
    private fun failureHealth(message: String): Outcome<ModuleHealth> = Outcome.Err(AppError.Unknown(message))

    /**
     * A module declares the API it was written against with [ModuleManifest.apiVersion] and
     * optionally the highest API it is compatible with via [ModuleManifest.compatRange].
     * The runtime accepts it when its own API version lies in `[apiVersion, compatRange]`
     * (or is at least [ModuleManifest.apiVersion] when no upper bound is declared).
     */
    private fun compatibleWithRuntime(manifest: ModuleManifest): Boolean {
        val min = manifest.apiVersion
        if (!Semver.atLeast(runtimeApiVersion, min)) return false
        val max = manifest.compatRange
        return max.isBlank() || Semver.compare(runtimeApiVersion, max) <= 0
    }

    private fun compatRangeLabel(manifest: ModuleManifest): String =
        if (manifest.compatRange.isBlank()) manifest.apiVersion else "${manifest.apiVersion}..${manifest.compatRange}"

    companion object {
        private const val TAG = "ModuleRegistry"

        /**
         * Permissions the module runtime knows how to enforce. A module asking for anything
         * else is rejected at registration time.
         */
        val DEFAULT_PERMISSIONS: Set<String> = setOf(
            "tools.register",
            "network.http",
            "storage.read",
            "storage.write",
            "shop.read",
            "shop.write",
            "agent.memory",
            "logger.write",
            "events.publish",
            "settings.read",
            "settings.write",
        )
    }
}

/**
 * [ModuleContext] bound to one module id. It mirrors [ir.shopmanager.agent.plugin.PluginHost]:
 * a module may only register/unregister tools whose source is its own id.
 */
internal class BoundModuleContext(
    override val moduleId: String,
    private val toolRegistry: ToolRegistry,
    private val logger: AppLogger?,
    private val bus: EventBus,
    private val settings: ModuleSettings,
    private val grantedPermissions: Set<String>,
    private val approvalHandler: suspend (reason: String) -> Boolean,
) : ModuleContext {

    override fun registerTool(tool: AgentTool, manifest: ToolManifest) {
        if (manifest.source != moduleId) {
            logger?.w(TAG, "module $moduleId tried to register ${manifest.id} as source ${manifest.source}; rejected")
            return
        }
        val existing = toolRegistry.get(manifest.id)
        if (existing != null && existing.manifest.source != manifest.source) {
            logger?.w(TAG, "module $moduleId tried to register ${manifest.id} already owned by ${existing.manifest.source}; rejected")
            return
        }
        toolRegistry.register(tool, manifest)
    }

    override fun unregisterTool(name: String) {
        val existing = toolRegistry.get(name) ?: return
        if (existing.manifest.source != moduleId) {
            logger?.w(TAG, "module $moduleId tried to unregister $name owned by ${existing.manifest.source}; ignored")
            return
        }
        toolRegistry.unregister(name)
    }

    override fun logger(): AppLogger? = logger

    override fun emit(event: ModuleEvent) {
        // Force ownership so a module cannot spoof another module's events.
        val owned = if (event.moduleId == moduleId) event else event.copy(moduleId = moduleId)
        bus.publish(owned)
    }

    override fun events(moduleId: String?): Flow<ModuleEvent> = bus.subscribe(moduleId)

    override fun settings(): ModuleSettings = settings

    override fun permissions(): Set<String> = grantedPermissions

    override suspend fun requestApproval(reason: String): Boolean = approvalHandler(reason)

    private companion object {
        const val TAG = "ModuleContext"
    }
}

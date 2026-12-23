package ir.shopmanager.agent.module

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.registry.ToolManifest
import ir.shopmanager.core.common.AppLogger
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * Declarative metadata every module ships with.
 *
 * Same shape and validation style as [ir.shopmanager.agent.plugin.PluginManifest], extended
 * with what a dependency-aware module system needs:
 * - [dependencies]: ids of modules that must be started before this one;
 * - [provides]: tool ids or capability names this module exposes to others;
 * - [apiVersion]/[compatRange]: the module API the module was written against.
 *
 * The manifest is plain data, so the UI can list modules without starting them.
 */
@Serializable
data class ModuleManifest(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val apiVersion: String = "1.0.0",
    val compatRange: String = "",
    val dependencies: List<String> = emptyList(),
    val permissions: List<String> = emptyList(),
    val provides: List<String> = emptyList(),
) {
    /**
     * Checks the manifest on its own, returning Persian messages for every problem found.
     *
     * An empty list means the manifest is structurally valid. Policy checks (known
     * permissions, dependency resolution, version compatibility against the runtime) are
     * enforced by the registry, because they depend on the running app state.
     */
    fun validate(): List<String> {
        val errors = mutableListOf<String>()

        if (!ID_PATTERN.matches(id)) {
            errors += "شناسهٔ ماژول («$id») معتبر نیست؛ باید با حرف کوچک لاتین شروع شود و فقط شامل حروف کوچک، رقم، نقطه، خط تیره و زیرخط باشد (۳ تا ۶۴ نویسه)."
        }
        if (name.isBlank()) {
            errors += "نام ماژول نمی‌تواند خالی باشد."
        }
        if (description.isBlank()) {
            errors += "توضیح ماژول نمی‌تواند خالی باشد."
        }
        if (!VERSION_PATTERN.matches(version)) {
            errors += "نسخهٔ ماژول («$version») معتبر نیست؛ قالب درست مانند 1.0.0 است (سه بخش عددی)."
        }
        if (apiVersion.isNotBlank() && !VERSION_PATTERN.matches(apiVersion)) {
            errors += "نسخهٔ API ماژول («$apiVersion») معتبر نیست؛ قالب درست مانند 1.0.0 است."
        }
        if (compatRange.isNotBlank() && !VERSION_PATTERN.matches(compatRange)) {
            errors += "بازهٔ سازگاری ماژول («$compatRange») معتبر نیست؛ قالب درست مانند 1.0.0 است."
        }
        if (dependencies.any { it.isBlank() }) {
            errors += "شناسهٔ وابستگی نمی‌تواند خالی باشد."
        }
        if (dependencies.distinct().size != dependencies.size) {
            errors += "وابستگی‌های اعلام‌شده تکراری‌اند."
        }
        if (dependencies.any { it == id }) {
            errors += "ماژول نمی‌تواند به خودش وابسته باشد."
        }
        if (permissions.size > MAX_PERMISSIONS) {
            errors += "تعداد مجوزهای درخواستی (${permissions.size}) بیش از حد مجاز ($MAX_PERMISSIONS) است."
        }
        if (permissions.any { it.isBlank() }) {
            errors += "نام مجوز نمی‌تواند خالی باشد."
        }
        if (permissions.distinct().size != permissions.size) {
            errors += "مجوزهای درخواستی تکراری‌اند."
        }
        if (provides.any { it.isBlank() }) {
            errors += "نام قابلیت اعلام‌شده نمی‌تواند خالی باشد."
        }
        if (provides.distinct().size != provides.size) {
            errors += "قابلیت‌های اعلام‌شده تکراری‌اند."
        }

        return errors
    }

    companion object {
        /** Lowercase id: first char a letter, then letters, digits, dot, dash or underscore. */
        val ID_PATTERN = Regex("[a-z][a-z0-9_.-]{2,63}")

        /** Semver-like: major.minor.patch with an optional pre-release/build segment. */
        val VERSION_PATTERN = Regex("""\d+\.\d+\.\d+(?:[-+][0-9A-Za-z.-]+)?""")

        const val MAX_PERMISSIONS = 50
    }
}

/**
 * Health of a running module, shown to the user and used by the registry to decide
 * whether a module may keep running.
 */
sealed interface ModuleHealth {
    val messageFa: String

    /** Everything is fine. */
    data object Healthy : ModuleHealth {
        override val messageFa: String = "سالم"
    }

    /** The module works but something needs attention. */
    data class Degraded(override val messageFa: String) : ModuleHealth

    /** The module cannot work; the registry stops it and blocks its dependents. */
    data class Unhealthy(override val messageFa: String) : ModuleHealth
}

/**
 * The capabilities a module implements.
 *
 * The host owns the lifecycle: it calls [start] exactly once with a [ModuleContext],
 * and [stop] when the module is stopped or disabled. [healthCheck] may be called at any
 * time and must not throw for ordinary failures; it should return [ModuleHealth] instead.
 */
interface ModuleApi {
    /** Identity and metadata of this module; also the key used by the registry. */
    val manifest: ModuleManifest

    /** Prepares the module and registers its tools through [ctx]. Throwing fails the start. */
    suspend fun start(ctx: ModuleContext)

    /** Releases whatever [start] acquired. The registry unregisters the module's tools. */
    suspend fun stop()

    /** Current health; a non-[ModuleHealth.Healthy] answer is surfaced to the UI. */
    suspend fun healthCheck(): ModuleHealth
}

/**
 * The narrow, host-controlled surface a module may use while running.
 *
 * It is deliberately small: a module can only register tools under its own id, read
 * settings, emit events and ask the host for approval. It never sees the registry itself.
 */
interface ModuleContext {
    /** The module this context belongs to. */
    val moduleId: String

    /** Registers [tool] under `manifest.source == moduleId`; other owners are rejected. */
    fun registerTool(tool: AgentTool, manifest: ToolManifest)

    /** Removes a tool previously registered by this module. */
    fun unregisterTool(name: String)

    /** App logger, or null when logging is not wired (tests, headless runs). */
    fun logger(): AppLogger?

    /** Publishes [event] on the shared event bus, forcing `moduleId` to this module. */
    fun emit(event: ModuleEvent)

    /** Subscribes to events; with no [moduleId] every module's events arrive. */
    fun events(moduleId: String? = null): Flow<ModuleEvent>

    /** Module-scoped settings; persisted by the host when it supports it. */
    fun settings(): ModuleSettings

    /** All permissions granted to this module by its manifest and the host policy. */
    fun permissions(): Set<String>

    /**
     * Asks the host to approve a risky operation (for example before a write tool runs).
     * Returns true when approved; false when denied or when no approver is wired.
     */
    suspend fun requestApproval(reason: String): Boolean
}

/** Small string key/value settings surface handed to a module. */
interface ModuleSettings {
    fun get(key: String): String?
    fun put(key: String, value: String)

    /** Removes [key]. */
    fun remove(key: String)

    /** Snapshot of every stored pair. */
    fun all(): Map<String, String>
}

/** Settings implementation over a plain mutable map; the host decides where it persists. */
class MapModuleSettings(initial: Map<String, String> = emptyMap()) : ModuleSettings {
    private val values = LinkedHashMap<String, String>(initial)

    @Synchronized
    override fun get(key: String): String? = values[key]

    @Synchronized
    override fun put(key: String, value: String) {
        values[key] = value
    }

    @Synchronized
    override fun remove(key: String) {
        values.remove(key)
    }

    @Synchronized
    override fun all(): Map<String, String> = values.toMap()
}

/**
 * An event published on the [EventBus].
 *
 * [payload] is a [JsonElement] so the bus stays agnostic about the content shape and the
 * event can be persisted or shown in a UI without a per-type schema.
 */
@Serializable
data class ModuleEvent(
    val id: String,
    val moduleId: String,
    val timestamp: Long,
    val payload: JsonElement,
)

/**
 * Publish/subscribe bus for [ModuleEvent]s.
 *
 * [subscribe] with a null [moduleId] receives every event; with an id only that module's
 * events. Implementations must be safe to call from several coroutines.
 */
interface EventBus {
    fun publish(event: ModuleEvent)

    fun subscribe(moduleId: String? = null): Flow<ModuleEvent>
}

/**
 * Minimal Semver comparison of `major.minor.patch` strings, no external dependency.
 *
 * Pre-release/build suffixes are ignored when comparing; missing segments count as 0.
 */
object Semver {

    /** Returns -1, 0 or 1 as [a] is older than, equal to or newer than [b]. */
    fun compare(a: String, b: String): Int {
        val pa = parts(a)
        val pb = parts(b)
        for (i in 0..2) {
            if (pa[i] != pb[i]) return if (pa[i] < pb[i]) -1 else 1
        }
        return 0
    }

    /** True when [version] lies within the inclusive `[min]..[max]` range. */
    fun inRange(version: String, min: String, max: String): Boolean =
        compare(version, min) >= 0 && compare(version, max) <= 0

    /** True when [version] is at least [min]. */
    fun atLeast(version: String, min: String): Boolean = compare(version, min) >= 0

    private fun parts(version: String): IntArray {
        val core = version.substringBefore('-').substringBefore('+')
        val segments = core.split('.')
        return IntArray(3) { index -> segments.getOrNull(index)?.trim()?.toIntOrNull() ?: 0 }
    }
}

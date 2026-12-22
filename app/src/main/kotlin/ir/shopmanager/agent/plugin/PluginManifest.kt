package ir.shopmanager.agent.plugin

import kotlinx.serialization.Serializable

/**
 * Declarative metadata every plugin ships with.
 *
 * A plugin is a compiled-in Kotlin class (no dynamic code loading, no network install): this
 * manifest is the contract the host validates before any of its code is allowed to touch the
 * [ir.shopmanager.agent.registry.ToolRegistry]. The fields are deliberately plain data so the
 * manifest can be persisted as JSON and shown in the UI without loading the plugin itself.
 *
 * `id` is the stable identity used for install/enable/disable and as the tool `source` prefix,
 * so it must be unique, lowercase and filesystem/JSON friendly.
 */
@Serializable
data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val author: String = "",
    val minAppVersion: Int = 1,
    val permissions: List<String> = emptyList(),
    val tools: List<String> = emptyList(),
    val enabledByDefault: Boolean = false,
) {
    /**
     * Checks the manifest on its own, returning Persian messages for every problem found.
     *
     * An empty list means the manifest is structurally valid. Permission policy (which
     * permissions actually exist) is enforced by the registry, not here, because it depends on
     * the running app version.
     */
    fun validate(): List<String> {
        val errors = mutableListOf<String>()

        if (!ID_PATTERN.matches(id)) {
            errors += "شناسهٔ افزونه («$id») معتبر نیست؛ باید با حرف کوچک لاتین شروع شود و فقط شامل حروف کوچک، رقم، نقطه، خط تیره و زیرخط باشد (۳ تا ۶۴ نویسه)."
        }
        if (name.isBlank()) {
            errors += "نام افزونه نمی‌تواند خالی باشد."
        }
        if (description.isBlank()) {
            errors += "توضیح افزونه نمی‌تواند خالی باشد."
        }
        if (!VERSION_PATTERN.matches(version)) {
            errors += "نسخهٔ افزونه («$version») معتبر نیست؛ قالب درست مانند 1.0.0 است (سه بخش عددی، بخش چهارم اختیاری)."
        }
        if (minAppVersion < 1) {
            errors += "کمترین نسخهٔ اپ (مین‌اپ‌ورژن) باید حداقل ۱ باشد."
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
        if (tools.size > MAX_TOOLS) {
            errors += "تعداد ابزارهای اعلام‌شده (${tools.size}) بیش از حد مجاز ($MAX_TOOLS) است."
        }
        if (tools.any { it.isBlank() }) {
            errors += "نام ابزار نمی‌تواند خالی باشد."
        }
        if (tools.distinct().size != tools.size) {
            errors += "ابزارهای اعلام‌شده تکراری‌اند."
        }

        return errors
    }

    companion object {
        /** Lowercase id: first char a letter, then letters, digits, dot, dash or underscore. */
        val ID_PATTERN = Regex("[a-z][a-z0-9_.-]{2,63}")

        /** Semver-like: major.minor.patch with an optional pre-release/build segment. */
        val VERSION_PATTERN = Regex("""\d+\.\d+\.\d+(?:[-+][0-9A-Za-z.-]+)?""")

        const val MAX_PERMISSIONS = 50
        const val MAX_TOOLS = 50
    }
}

package ir.shopmanager.agent.skill

import kotlinx.serialization.Serializable

/**
 * Catalog entry of a skill: everything the model needs to decide whether loading it is worth it.
 *
 * [requiresTools] names the tools a skill assumes; it is advisory metadata only and never grants
 * access, because the executor checks permissions independently of the model and the catalog.
 */
@Serializable
data class SkillMeta(
    val id: String,
    val name: String,
    val description: String,
    val version: String,
    val tags: List<String> = emptyList(),
    val requiresTools: List<String> = emptyList(),
)

/**
 * A reusable instruction package: metadata plus the full guidance text loaded on demand.
 *
 * Instructions are guidance data for the model, not policy. Loading a skill never changes the
 * risk level of a tool, skips an approval, or relaxes a permission.
 */
@Serializable
data class Skill(
    val meta: SkillMeta,
    val instructions: String,
) {
    /**
     * Returns every problem with this skill, in Persian, or an empty list when it is valid.
     * Collecting all errors at once lets the editor show them together instead of one by one.
     */
    fun validate(): List<String> {
        val errors = mutableListOf<String>()
        if (!ID_PATTERN.matches(meta.id)) {
            errors += "شناسهٔ مهارت نامعتبر است («${meta.id}»): باید با حرف کوچک لاتین شروع شود و فقط حرف کوچک، رقم و خط تیره داشته باشد (حداکثر ۶۴ نویسه)."
        }
        if (meta.name.isBlank()) errors += "نام مهارت خالی است."
        if (meta.description.isBlank()) errors += "توضیح مهارت خالی است."
        if (instructions.isBlank()) {
            errors += "متن راهنمای مهارت خالی است."
        } else if (instructions.length > MAX_INSTRUCTION_CHARS) {
            errors += "متن راهنمای مهارت بیش از حد بلند است (${instructions.length} نویسه؛ حداکثر $MAX_INSTRUCTION_CHARS)."
        }
        return errors
    }

    companion object {
        /** Upper bound on the guidance text so one skill cannot flood the model context. */
        const val MAX_INSTRUCTION_CHARS = 20_000

        /** Lowercase slug: starts with a letter, then letters, digits or dashes. */
        val ID_PATTERN = Regex("^[a-z][a-z0-9-]{0,63}$")
    }
}

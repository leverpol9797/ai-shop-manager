package ir.shopmanager.agent.skill

import ir.shopmanager.core.common.AppError
import ir.shopmanager.core.common.Outcome
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** Where the skill catalog keeps its serialized list; the catalog never touches files directly. */
interface SkillStorage {
    fun read(): String?
    fun write(text: String)
}

/**
 * Stores the catalog as `skills.json` inside one directory.
 *
 * The directory is canonicalized once and the file is re-checked against it on every access, so
 * `..` segments or a symlink planted at `skills.json` cannot redirect reads or writes outside it.
 * Writes go through a temp file and a rename, so a crash cannot leave half a JSON document behind.
 */
class FileSkillStorage(dir: File) : SkillStorage {
    private val root: File = dir.canonicalFile
    private val lock = Any()

    init {
        if (!root.exists()) root.mkdirs()
        require(root.isDirectory) { "مسیر ذخیرهٔ مهارت‌ها یک پوشه نیست: $root" }
    }

    /** The one file this storage may touch. The name is fixed; callers cannot choose a path. */
    val path: File get() = safeFile()

    override fun read(): String? = synchronized(lock) {
        val file = safeFile()
        if (!file.exists()) return null
        file.readText(Charsets.UTF_8)
    }

    override fun write(text: String) = synchronized(lock) {
        val target = safeFile()
        val temp = File(root, TMP_NAME)
        temp.writeText(text, Charsets.UTF_8)
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
    }

    /**
     * Resolves the fixed file name inside [root] and refuses anything whose canonical path
     * leaves it (a replaced parent directory or a symlink named `skills.json`).
     */
    private fun safeFile(): File {
        val file = File(root, FILE_NAME)
        val canonical = try {
            file.canonicalFile
        } catch (e: Exception) {
            throw IllegalStateException("مسیر ذخیرهٔ مهارت‌ها قابل بررسی نیست: $FILE_NAME", e)
        }
        if (canonical.parentFile != root) {
            throw IllegalStateException("مسیر ذخیرهٔ مهارت‌ها خارج از پوشهٔ مجاز است: $FILE_NAME")
        }
        return file
    }

    companion object {
        const val FILE_NAME = "skills.json"
        private const val TMP_NAME = "$FILE_NAME.tmp"
    }
}

/**
 * The set of loadable skills: built-in packages compiled into the app plus custom ones persisted
 * through [storage].
 *
 * Built-ins always exist and cannot be replaced or removed; a custom skill with the id of a
 * built-in is rejected. Upserting an existing custom id updates it in place. Validation happens
 * before anything is stored, and a failed write rolls the in-memory change back, so the catalog
 * never diverges from what is on disk.
 */
class SkillCatalog(private val storage: SkillStorage) {
    private val lock = Any()
    private val skills = LinkedHashMap<String, Skill>()
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val serializer = ListSerializer(Skill.serializer())

    init {
        load()
    }

    /** Metadata of every skill, built-ins first. */
    fun all(): List<SkillMeta> = synchronized(lock) { skills.values.map { it.meta } }

    /** The full skill for [id], or null when nothing has that id. */
    fun get(id: String): Skill? = synchronized(lock) { skills[id] }

    /**
     * Adds a skill or updates the custom skill with the same id.
     * Returns [Outcome.Err] for an invalid skill, a built-in id, or a storage failure.
     */
    fun upsert(skill: Skill): Outcome<Unit> = synchronized(lock) {
        val errors = skill.validate()
        if (errors.isNotEmpty()) return Outcome.Err(AppError.Unknown(errors.joinToString(" ")))
        val id = skill.meta.id
        if (isBuiltin(id)) {
            return Outcome.Err(AppError.Unknown("شناسهٔ «$id» مخصوص مهارت داخلی است و قابل تغییر نیست."))
        }
        val previous = skills[id]
        skills[id] = skill
        val saved = persist()
        if (saved is Outcome.Err) {
            if (previous == null) skills.remove(id) else skills[id] = previous
        }
        saved
    }

    /** Removes a custom skill. Built-ins and unknown ids are rejected. */
    fun remove(id: String): Outcome<Unit> = synchronized(lock) {
        if (isBuiltin(id)) {
            return Outcome.Err(AppError.Unknown("مهارت داخلی «$id» قابل حذف نیست."))
        }
        val previous = skills.remove(id)
            ?: return Outcome.Err(AppError.NotFound("مهارتی با شناسهٔ «$id» پیدا نشد."))
        val saved = persist()
        if (saved is Outcome.Err) skills[id] = previous
        saved
    }

    /**
     * Case-insensitive match in name, description or tags. A blank query returns everything.
     * Results keep catalog order.
     */
    fun search(query: String): List<SkillMeta> = synchronized(lock) {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return skills.values.map { it.meta }
        skills.values.map { it.meta }.filter { meta ->
            meta.name.lowercase().contains(needle) ||
                meta.description.lowercase().contains(needle) ||
                meta.tags.any { it.lowercase().contains(needle) }
        }
    }

    private fun isBuiltin(id: String): Boolean = BUILTINS.any { it.meta.id == id }

    /** Built-ins first, then valid custom skills from storage; a built-in id always wins. */
    private fun load() = synchronized(lock) {
        skills.clear()
        BUILTINS.forEach { skills[it.meta.id] = it }
        val raw = runCatching { storage.read() }.getOrNull()
        if (raw.isNullOrBlank()) return
        val stored = runCatching { json.decodeFromString(serializer, raw) }.getOrDefault(emptyList())
        for (skill in stored) {
            if (skill.meta.id in skills) continue
            if (skill.validate().isNotEmpty()) continue
            skills[skill.meta.id] = skill
        }
    }

    /** Writes only custom skills; built-ins come from code and must not be frozen into the file. */
    private fun persist(): Outcome<Unit> {
        val custom = skills.values.filter { skill -> !isBuiltin(skill.meta.id) }
        return try {
            storage.write(json.encodeToString(serializer, custom))
            Outcome.Ok(Unit)
        } catch (e: Exception) {
            Outcome.Err(AppError.Unknown("ذخیرهٔ مهارت‌ها ممکن نشد: ${e.message ?: "خطای ناشناخته"}"))
        }
    }

    companion object {
        /**
         * Skills shipped with the app. Their instructions are concise Persian operator guidance
         * and contain no secrets; they never relax tool risk, approval or permissions.
         */
        val BUILTINS: List<Skill> = listOf(
            Skill(
                meta = SkillMeta(
                    id = "woocommerce-operator",
                    name = "گردانندهٔ فروشگاه ووکامرس",
                    description = "پرسش دربارهٔ محصول، موجودی و سفارش با ابزارهای فروشگاه و زمان درخواست تأیید.",
                    version = "1.0.0",
                    tags = listOf("فروشگاه", "woocommerce", "سفارش", "انبار"),
                    requiresTools = listOf(
                        "products.search",
                        "inventory.get_by_sku",
                        "orders.recent",
                        "orders.get",
                        "products.update_price",
                        "inventory.set_stock",
                        "orders.set_status",
                    ),
                ),
                instructions = WOOCOMMERCE_INSTRUCTIONS,
            ),
            Skill(
                meta = SkillMeta(
                    id = "persian-reply",
                    name = "پاسخ فارسی",
                    description = "همیشه فارسی پاسخ بده و اعداد را با ارقام فارسی بنویس.",
                    version = "1.0.0",
                    tags = listOf("زبان", "فارسی", "پاسخ"),
                ),
                instructions = PERSIAN_INSTRUCTIONS,
            ),
            Skill(
                meta = SkillMeta(
                    id = "safe-writes",
                    name = "نوشتن امن",
                    description = "پیش از هر تغییر، پیش‌نمایش بده و از کاربر تأیید بگیر.",
                    version = "1.0.0",
                    tags = listOf("امنیت", "تأیید", "نوشتن"),
                    requiresTools = listOf("products.update_price", "inventory.set_stock", "orders.set_status"),
                ),
                instructions = SAFE_WRITE_INSTRUCTIONS,
            ),
        )

        private const val WOOCOMMERCE_INSTRUCTIONS =
            "برای پاسخ دربارهٔ محصول، موجودی یا سفارش فقط از ابزارهای فروشگاه استفاده کن و هیچ عددی را از خودت نساز.\n" +
                "- محصول یا قیمت: products.search با نام یا SKU.\n" +
                "- موجودی دقیق یک کالا: inventory.get_by_sku با SKU.\n" +
                "- سفارش‌ها: orders.recent و orders.get؛ اطلاعات شخصی مشتری را بازگو نکن.\n" +
                "- تغییر قیمت، موجودی یا وضعیت سفارش ابزار نوشتن با ریسک بالا هستند: اول مقدار فعلی را بخوان، تغییر را کوتاه و روشن پیش‌نمایش بده و فقط پس از تأیید صریح کاربر اجرا کن.\n" +
                "- اگر SKU یا شناسه معلوم نیست، اول جستجو کن؛ اگر چند گزینه ماند از کاربر بپرس.\n" +
                "- اگر فروشگاه در دسترس نیست، خطای ابزار را به فارسی ساده گزارش کن و چیزی حدس نزن."

        private const val PERSIAN_INSTRUCTIONS =
            "همیشه و در همهٔ پاسخ‌ها فارسی بنویس، حتی اگر پیام کاربر یا خروجی ابزار انگلیسی باشد.\n" +
                "- اعداد، قیمت‌ها و تاریخ‌ها را با ارقام فارسی (۰۱۲۳۴۵۶۷۸۹) و جداکنندهٔ هزارگان بنویس؛ مثلاً ۱۲۰٬۰۰۰ تومان.\n" +
                "- نام محصول، SKU، شناسه و کد را دست‌نخورده و لاتین نگه دار تا جستجو دقیق بماند.\n" +
                "- کوتاه و روشن بنویس؛ برای کارهای چندمرحله‌ای فهرست شماره‌دار بده.\n" +
                "- اصطلاح فنی را فقط وقتی به کار ببر که لازم است و همان‌جا ساده توضیح بده."

        private const val SAFE_WRITE_INSTRUCTIONS =
            "هیچ تغییری در فروشگاه بدون تأیید کاربر انجام نده.\n" +
                "- اول وضعیت فعلی را بخوان و نشان بده (قیمت، موجودی یا وضعیت سفارش).\n" +
                "- دقیقاً بگو چه چیزی تغییر می‌کند: از مقدار فعلی به مقدار جدید، برای کدام شناسه.\n" +
                "- اگر ابزار پیش‌نمایش یا شرط مقدار مورد انتظار دارد، از آن استفاده کن.\n" +
                "- فقط پس از تأیید صریح کاربر (مثلاً «بله، انجام بده») ابزار نوشتن را اجرا کن؛ سکوت یا پاسخ مبهم تأیید نیست.\n" +
                "- بعد از اجرا نتیجه را دوباره از خود فروشگاه بخوان و گزارش کن.\n" +
                "- عملیات برگشت‌ناپذیر یا پرهزینه را با هشدار واضح جدا کن."
    }
}

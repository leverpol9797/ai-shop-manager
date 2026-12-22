package ir.shopmanager.agent.skill

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.core.common.Outcome
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SkillCatalogTest {

    @get:Rule
    val temp = TemporaryFolder()

    /** In-memory storage: keeps the last written text so a new catalog can read it back. */
    private class MemorySkillStorage(initial: String? = null) : SkillStorage {
        var text: String? = initial
        var writes = 0

        override fun read(): String? = text

        override fun write(text: String) {
            this.text = text
            writes++
        }
    }

    private fun skill(
        id: String = "custom-skill",
        name: String = "مهارت سفارشی",
        description: String = "توضیح مهارت سفارشی",
        tags: List<String> = emptyList(),
        instructions: String = "راهنمای کوتاه برای انجام کار.",
    ) = Skill(
        meta = SkillMeta(id = id, name = name, description = description, version = "1.0.0", tags = tags),
        instructions = instructions,
    )

    private fun obj(vararg pairs: Pair<String, String>): JsonObject =
        JsonObject(pairs.associate { (k, v) -> k to JsonPrimitive(v) })

    private fun tools(catalog: SkillCatalog): Map<String, AgentTool> =
        SkillTools(catalog).all().associateBy { it.name }

    @Test
    fun `builtin skills exist`() {
        val catalog = SkillCatalog(MemorySkillStorage())

        val ids = catalog.all().map { it.id }

        assertTrue(ids.contains("woocommerce-operator"))
        assertTrue(ids.contains("persian-reply"))
        assertTrue(ids.contains("safe-writes"))
        assertNotNull(catalog.get("woocommerce-operator")?.instructions?.takeIf { it.isNotBlank() })
        SkillCatalog.BUILTINS.forEach { assertTrue(it.validate().isEmpty()) }
    }

    @Test
    fun `upsert then get roundtrip`() {
        val catalog = SkillCatalog(MemorySkillStorage())
        val new = skill(id = "stock-helper", name = "کمک‌کنندهٔ انبار", tags = listOf("انبار"))

        val result = catalog.upsert(new)

        assertTrue(result is Outcome.Ok)
        assertEquals(new, catalog.get("stock-helper"))
        assertEquals("کمک‌کنندهٔ انبار", catalog.all().first { it.id == "stock-helper" }.name)
    }

    @Test
    fun `upsert with the same id updates instead of duplicating`() {
        val catalog = SkillCatalog(MemorySkillStorage())
        catalog.upsert(skill(id = "price-helper", name = "قیمت قدیم"))

        catalog.upsert(skill(id = "price-helper", name = "قیمت جدید"))

        assertEquals(1, catalog.all().count { it.id == "price-helper" })
        assertEquals("قیمت جدید", catalog.get("price-helper")?.meta?.name)
    }

    @Test
    fun `upsert invalid skill returns Err and keeps the old one`() {
        val catalog = SkillCatalog(MemorySkillStorage())
        val good = skill(id = "order-helper", name = "سفارش")
        catalog.upsert(good)

        val result = catalog.upsert(skill(id = "order-helper", name = "", instructions = ""))

        assertTrue(result is Outcome.Err)
        assertTrue((result as Outcome.Err).error.messageFa.isNotBlank())
        assertEquals(good, catalog.get("order-helper"))
    }

    @Test
    fun `upsert overrides a builtin and reset restores the shipped default`() {
        val storage = MemorySkillStorage()
        val catalog = SkillCatalog(storage)
        val shipped = catalog.get("persian-reply")!!

        val override = shipped.copy(instructions = "متن جایگزین برای پاسخ فارسی.")
        val result = catalog.upsert(override)

        assertTrue(result is Outcome.Ok)
        assertTrue(catalog.isOverridden("persian-reply"))
        assertEquals("متن جایگزین برای پاسخ فارسی.", catalog.get("persian-reply")?.instructions)
        // Id and name stay stable even though only the instructions were meant to change.
        assertEquals(shipped.meta, catalog.get("persian-reply")?.meta)

        val reset = catalog.resetToDefault("persian-reply")

        assertTrue(reset is Outcome.Ok)
        assertFalse(catalog.isOverridden("persian-reply"))
        assertEquals(shipped, catalog.get("persian-reply"))
        assertFalse(storage.text!!.contains("متن جایگزین"))
    }

    @Test
    fun `builtin override persists across a new catalog instance`() {
        val storage = MemorySkillStorage()
        val first = SkillCatalog(storage)
        first.upsert(first.get("safe-writes")!!.copy(instructions = "متن ویرایش‌شدهٔ نوشتن امن."))

        val second = SkillCatalog(storage)

        assertTrue(second.isOverridden("safe-writes"))
        assertEquals("متن ویرایش‌شدهٔ نوشتن امن.", second.get("safe-writes")?.instructions)
        assertEquals(
            SkillCatalog.BUILTINS.first { it.meta.id == "safe-writes" }.meta.name,
            second.get("safe-writes")?.meta?.name,
        )
    }

    @Test
    fun `invalid builtin override is rejected and keeps the default`() {
        val catalog = SkillCatalog(MemorySkillStorage())
        val shipped = catalog.get("persian-reply")!!

        val result = catalog.upsert(shipped.copy(instructions = ""))

        assertTrue(result is Outcome.Err)
        assertEquals(shipped, catalog.get("persian-reply"))
        assertFalse(catalog.isOverridden("persian-reply"))
    }

    @Test
    fun `builtin override cannot rename the skill`() {
        val catalog = SkillCatalog(MemorySkillStorage())
        val shipped = catalog.get("persian-reply")!!

        val result = catalog.upsert(shipped.copy(meta = shipped.meta.copy(name = "نام تازه")))

        assertTrue(result is Outcome.Err)
        assertEquals(shipped, catalog.get("persian-reply"))
    }

    @Test
    fun `reset rejects unknown and custom ids`() {
        val catalog = SkillCatalog(MemorySkillStorage())
        catalog.upsert(skill(id = "plain-custom"))

        assertTrue(catalog.resetToDefault("plain-custom") is Outcome.Err)
        assertTrue(catalog.resetToDefault("no-such-skill") is Outcome.Err)
        // A built-in that was never edited has nothing to reset.
        assertTrue(catalog.resetToDefault("persian-reply") is Outcome.Err)
    }

    @Test
    fun `a file written by an older version still loads its custom skills`() {
        // Older files were a plain list of custom skills; built-ins were never written there.
        val legacy = """
            [{"meta":{"id":"legacy-skill","name":"قدیمی","description":"توضیح","version":"1.0.0"},
              "instructions":"متن قدیمی"}]
        """.trimIndent()
        val catalog = SkillCatalog(MemorySkillStorage(legacy))

        assertEquals("متن قدیمی", catalog.get("legacy-skill")?.instructions)
        assertFalse(catalog.isOverridden("persian-reply"))
    }

    @Test
    fun `custom skill behavior is unchanged next to overrides`() {
        val storage = MemorySkillStorage()
        val catalog = SkillCatalog(storage)
        catalog.upsert(catalog.get("persian-reply")!!.copy(instructions = "ویرایش‌شده"))
        catalog.upsert(skill(id = "price-helper", name = "قیمت"))
        catalog.upsert(skill(id = "price-helper", name = "قیمت جدید"))

        assertEquals("قیمت جدید", catalog.get("price-helper")?.meta?.name)
        assertTrue(catalog.remove("price-helper") is Outcome.Ok)
        assertNull(catalog.get("price-helper"))

        val reloaded = SkillCatalog(storage)
        assertTrue(reloaded.isOverridden("persian-reply"))
        assertEquals("ویرایش‌شده", reloaded.get("persian-reply")?.instructions)
        assertNull(reloaded.get("price-helper"))
    }

    @Test
    fun `remove deletes a custom skill`() {
        val catalog = SkillCatalog(MemorySkillStorage())
        catalog.upsert(skill(id = "temp-skill"))

        val result = catalog.remove("temp-skill")

        assertTrue(result is Outcome.Ok)
        assertNull(catalog.get("temp-skill"))
    }

    @Test
    fun `remove rejects builtin and unknown ids`() {
        val catalog = SkillCatalog(MemorySkillStorage())

        assertTrue(catalog.remove("safe-writes") is Outcome.Err)
        assertTrue(catalog.remove("no-such-skill") is Outcome.Err)
        assertNotNull(catalog.get("safe-writes"))
    }

    @Test
    fun `search matches tag and description case-insensitively`() {
        val catalog = SkillCatalog(MemorySkillStorage())
        catalog.upsert(skill(id = "invoice-helper", description = "صدور فاکتور فروش", tags = listOf("Accounting")))
        catalog.upsert(skill(id = "stock-helper", description = "پیگیری قفسهٔ کالا", tags = listOf("انبار")))

        val byTag = catalog.search("accounting").map { it.id }
        val byDescription = catalog.search("قفسه").map { it.id }

        assertEquals(listOf("invoice-helper"), byTag)
        assertEquals(listOf("stock-helper"), byDescription)
    }

    @Test
    fun `persistence through storage survives a new catalog`() {
        val storage = MemorySkillStorage()
        val first = SkillCatalog(storage)
        first.upsert(skill(id = "saved-skill", name = "ذخیره‌شده"))
        first.remove("saved-skill")
        first.upsert(skill(id = "kept-skill", name = "ماندگار"))

        val second = SkillCatalog(storage)

        assertEquals("ماندگار", second.get("kept-skill")?.meta?.name)
        assertNull(second.get("saved-skill"))
        // Built-ins come from code, so they are present without being written to storage.
        assertNotNull(second.get("persian-reply"))
        assertFalse(storage.text!!.contains("persian-reply"))
    }

    @Test
    fun `file storage stays inside its directory`() {
        val dir = temp.newFolder("skills")
        val storage = FileSkillStorage(File(dir, "."))
        val catalog = SkillCatalog(storage)

        catalog.upsert(skill(id = "file-skill"))

        // "." is canonicalized once: the only file ever written is skills.json in the canonical root.
        val canonicalRoot = dir.canonicalFile
        val expected = File(canonicalRoot, FileSkillStorage.FILE_NAME).canonicalFile
        assertEquals(expected, storage.path.canonicalFile)
        assertEquals(expected, FileSkillStorage(dir).path.canonicalFile)
        assertEquals(setOf(FileSkillStorage.FILE_NAME), canonicalRoot.listFiles()!!.map { it.name }.toSet())
        assertTrue(expected.readText(Charsets.UTF_8).contains("file-skill"))
    }

    @Test
    fun `file storage roundtrips through a real file`() {
        val dir = temp.newFolder("skills")
        val first = SkillCatalog(FileSkillStorage(dir))
        first.upsert(skill(id = "disk-skill", name = "روی دیسک"))

        val second = SkillCatalog(FileSkillStorage(dir))

        assertEquals("روی دیسک", second.get("disk-skill")?.meta?.name)
    }

    @Test
    fun `skill load returns instructions and unknown id returns a Persian error`() = runTest {
        val catalog = SkillCatalog(MemorySkillStorage())
        catalog.upsert(skill(id = "load-me", instructions = "اول موجودی را بخوان، بعد تغییر بده."))
        val all = tools(catalog)

        val loaded = all.getValue("skill.load").execute(obj("id" to "load-me"))
        val missing = all.getValue("skill.load").execute(obj("id" to "not-there"))
        val noArg = all.getValue("skill.load").execute(JsonObject(emptyMap()))

        assertFalse(loaded.isError)
        assertEquals("اول موجودی را بخوان، بعد تغییر بده.", loaded.content)
        assertTrue(missing.isError)
        assertTrue(missing.content.contains("پیدا نشد"))
        assertTrue(noArg.isError)
    }

    @Test
    fun `skill list shows id name and description`() = runTest {
        val catalog = SkillCatalog(MemorySkillStorage())
        catalog.upsert(skill(id = "listed-skill", name = "لیست‌شونده", description = "توضیح لیست"))

        val result = tools(catalog).getValue("skill.list").execute(JsonObject(emptyMap()))

        assertFalse(result.isError)
        assertTrue(result.content.contains("listed-skill"))
        assertTrue(result.content.contains("لیست‌شونده"))
        assertTrue(result.content.contains("توضیح لیست"))
    }

    @Test
    fun `both skill tools are Low risk`() {
        val all = tools(SkillCatalog(MemorySkillStorage()))

        assertEquals(RiskLevel.Low, all.getValue("skill.list").risk)
        assertEquals(RiskLevel.Low, all.getValue("skill.load").risk)
    }

    @Test
    fun `skill load description marks the text as data not policy`() {
        val load = tools(SkillCatalog(MemorySkillStorage())).getValue("skill.load")

        assertTrue(load.description.contains("نه دستور سیستمی"))
    }
}

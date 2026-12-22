package ir.shopmanager.agent.dev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedDiffTest {

    private val oldText = "alpha\nbeta\ngamma\ndelta\nepsilon\n"

    @Test
    fun `create parse apply roundtrip reproduces the new text`() {
        val newText = "alpha\nbeta\ngamma changed\ndelta\nepsilon\n"

        val diff = UnifiedDiff.create("notes.txt", oldText, newText)
        val patches = UnifiedDiff.parse(diff).getOrThrow()

        assertEquals(1, patches.size)
        assertEquals("notes.txt", patches[0].path)
        assertEquals(newText, UnifiedDiff.apply(oldText, patches[0]).getOrThrow())
        assertTrue(diff.startsWith("--- a/notes.txt\n+++ b/notes.txt\n@@ -"))
        assertTrue(diff.contains("-gamma\n"))
        assertTrue(diff.contains("+gamma changed\n"))
    }

    @Test
    fun `multiple hunks are kept apart and apply in order`() {
        val old = (1..40).joinToString("\n") { "line $it" } + "\n"
        val new = old.replace("line 3", "line three").replace("line 35", "line thirty-five")

        val diff = UnifiedDiff.create("big.txt", old, new)
        val patch = UnifiedDiff.parse(diff).getOrThrow().single()

        assertEquals(2, patch.hunks.size)
        assertEquals(new, UnifiedDiff.apply(old, patch).getOrThrow())
    }

    @Test
    fun `context mismatch fails without a partial result`() {
        val diff = UnifiedDiff.create("notes.txt", oldText, "alpha\nbeta\ngamma changed\ndelta\nepsilon\n")
        val patch = UnifiedDiff.parse(diff).getOrThrow().single()
        val tampered = "alpha\nbeta\nDIFFERENT\ndelta\nepsilon\n"

        val result = UnifiedDiff.apply(tampered, patch)

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("هم‌خوانی ندارد") == true)
    }

    @Test
    fun `malformed hunk counts are rejected by the parser`() {
        val bad = "--- a/x.txt\n+++ b/x.txt\n@@ -1,3 +1,3 @@\n a\n-b\n+c\n"
        val result = UnifiedDiff.parse(bad)

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("هم‌خوانی ندارد") == true)
    }

    @Test
    fun `empty diff parses to nothing and applies unchanged`() {
        assertTrue(UnifiedDiff.parse("").getOrThrow().isEmpty())
        assertEquals("", UnifiedDiff.create("same.txt", oldText, oldText))
        assertEquals(oldText, UnifiedDiff.apply(oldText, FilePatch("x", emptyList())).getOrThrow())
    }

    @Test
    fun `pure insertion at the start applies`() {
        val diff = UnifiedDiff.create("a.txt", "b\nc\n", "a\nb\nc\n")
        val patch = UnifiedDiff.parse(diff).getOrThrow().single()

        assertEquals("a\nb\nc\n", UnifiedDiff.apply("b\nc\n", patch).getOrThrow())
    }

    @Test
    fun `pure deletion at the end applies`() {
        val diff = UnifiedDiff.create("a.txt", "a\nb\nc\n", "a\nb\n")
        val patch = UnifiedDiff.parse(diff).getOrThrow().single()

        assertEquals("a\nb\n", UnifiedDiff.apply("a\nb\nc\n", patch).getOrThrow())
    }

    @Test
    fun `unknown header lines are ignored`() {
        val diff = """
            diff --git a/x.txt b/x.txt
            index 1111111..2222222 100644
            --- a/x.txt
            +++ b/x.txt
            @@ -1,2 +1,2 @@
             one
            -two
            +TWO
        """.trimIndent() + "\n"

        val patch = UnifiedDiff.parse(diff).getOrThrow().single()

        assertEquals("x.txt", patch.path)
        assertEquals("one\nTWO\n", UnifiedDiff.apply("one\ntwo\n", patch).getOrThrow())
    }

    @Test
    fun `file patch emptiness reflects changes`() {
        val changed = UnifiedDiff.create("x.txt", "a\n", "b\n")
        val patch = UnifiedDiff.parse(changed).getOrThrow().single()

        assertFalse(patch.isEmpty())
        assertTrue(FilePatch("x.txt", emptyList()).isEmpty())
    }
}

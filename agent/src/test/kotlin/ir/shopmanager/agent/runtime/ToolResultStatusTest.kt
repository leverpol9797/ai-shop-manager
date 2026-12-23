package ir.shopmanager.agent.runtime

import cc.noharry.agent.ItemStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM tests for [toolResultSucceeded]: no Android, no runtime, no network. */
class ToolResultStatusTest {

    @Test
    fun `completed status without output counts as success`() {
        assertTrue(toolResultSucceeded(null, ItemStatus.COMPLETED))
        assertTrue(toolResultSucceeded(null, ItemStatus.COMPLETED, """{"content":"نتیجه"}"""))
    }

    @Test
    fun `failed and declined statuses are never success`() {
        assertFalse(toolResultSucceeded(null, ItemStatus.FAILED))
        assertFalse(toolResultSucceeded(null, ItemStatus.DECLINED))
        assertFalse(toolResultSucceeded(null, ItemStatus.IN_PROGRESS))
    }

    @Test
    fun `a runtime error envelope under a completed status is a failure`() {
        assertFalse(toolResultSucceeded(null, ItemStatus.COMPLETED, """{"ok":false,"code":"TOOL_TIMEOUT","message":"timed out"}"""))
        assertFalse(toolResultSucceeded(null, ItemStatus.COMPLETED, """{"ok":false,"code":"APPROVAL_DENIED","message":"Denied by user"}"""))
    }

    @Test
    fun `a nested ok field in ordinary tool output is not an error envelope`() {
        assertTrue(toolResultSucceeded(null, ItemStatus.COMPLETED, """{"content":"{\"ok\":false}"}"""))
        assertTrue(toolResultSucceeded(null, ItemStatus.COMPLETED, """{"ok":true}"""))
    }

    @Test
    fun `non-JSON or blank output does not flip a completed call`() {
        assertTrue(toolResultSucceeded(null, ItemStatus.COMPLETED, "خطای متنی"))
        assertTrue(toolResultSucceeded(null, ItemStatus.COMPLETED, ""))
        assertTrue(toolResultSucceeded(null, ItemStatus.COMPLETED, null))
    }

    @Test
    fun `an explicit provider success flag wins over the status`() {
        assertTrue(toolResultSucceeded(success = true, status = ItemStatus.FAILED))
        assertFalse(toolResultSucceeded(success = false, status = ItemStatus.COMPLETED))
    }
}

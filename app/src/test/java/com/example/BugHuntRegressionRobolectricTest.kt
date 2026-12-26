package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.agent.AgentToolExecutor
import com.example.computeruse.SafFileController
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BugHuntRegressionRobolectricTest {

    @Test
    fun `saf controller blocks root deletion same-path move data loss and unsafe renames`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = SafFileController(context, port = 8082)
        val root = controller.workspaceDir
        root.mkdirs()

        // Write a sentinel file and verify blank / root deletes do not touch it
        val writeRes = JSONObject(controller.writeFile("my folder/note #1.txt", "hello world"))
        assertTrue(writeRes.optBoolean("ok"))
        assertEquals(
            "http://127.0.0.1:8082/preview/my%20folder/note%20%231.txt",
            writeRes.optString("preview_url")
        )

        assertFalse(JSONObject(controller.deleteFile("")).optBoolean("ok"))
        assertFalse(JSONObject(controller.deleteFile("/")).optBoolean("ok"))
        assertFalse(JSONObject(controller.deleteFile(".")).optBoolean("ok"))
        assertTrue(File(root, "my folder/note #1.txt").exists())

        // Same-path move must be a safe no-op without deleting the source file
        val moveRes = JSONObject(controller.moveFile("my folder/note #1.txt", "./my folder/note #1.txt"))
        assertTrue(moveRes.optBoolean("ok"))
        assertTrue(moveRes.optBoolean("noop"))
        assertTrue(File(root, "my folder/note #1.txt").exists())

        // Rename rejects traversal, separators, and existing sibling overwrite
        controller.writeFile("a.txt", "alpha")
        controller.writeFile("b.txt", "beta")
        assertFalse(JSONObject(controller.renameFile("a.txt", "..")).optBoolean("ok"))
        assertFalse(JSONObject(controller.renameFile("a.txt", "sub/x.txt")).optBoolean("ok"))
        assertFalse(JSONObject(controller.renameFile("a.txt", "sub\\x.txt")).optBoolean("ok"))
        assertFalse(JSONObject(controller.renameFile("a.txt", "b.txt")).optBoolean("ok"))
        assertEquals("beta", File(root, "b.txt").readText())

        assertTrue(JSONObject(controller.renameFile("a.txt", "c.txt")).optBoolean("ok"))
        assertTrue(File(root, "c.txt").exists())
        assertFalse(File(root, "a.txt").exists())

        // Oversized readFile is bounded and marked truncated
        val bigContent = "X".repeat(20_000)
        controller.writeFile("big.txt", bigContent)
        val readRes = JSONObject(controller.readFile("big.txt"))
        assertTrue(readRes.optBoolean("ok"))
        assertTrue(readRes.optBoolean("truncated"))
        assertEquals(12_000, readRes.optString("content").length)
    }

    @Test
    fun `agent tool executor deleteWorkspaceFile rejects blank and root without touching index html`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val executor = AgentToolExecutor(context, port = 8082)
        val indexFile = File(executor.workspaceDir, "index.html")
        indexFile.writeText("<h1>Keep Me</h1>")

        assertFalse(executor.deleteWorkspaceFile(""))
        assertFalse(executor.deleteWorkspaceFile("   "))
        assertFalse(executor.deleteWorkspaceFile("/"))
        assertFalse(executor.deleteWorkspaceFile("."))
        assertTrue(indexFile.exists())
        assertEquals("<h1>Keep Me</h1>", indexFile.readText())
    }

    @Test
    fun `trainer extractOpenAiDrillText handles content JSON null and reasoning_content fallback`() {
        val normalJson = """{"choices":[{"message":{"content":"<tool_call>{\"name\":\"files.write\",\"args\":{\"path\":\"index.html\"}}</tool_call>"}}]}"""
        val normal = com.example.agent.trainer.OnlineTrainerScheduler.extractOpenAiDrillText(normalJson)
        assertTrue(normal != null && normal.contains("files.write"))

        val reasoningFallbackJson = """{"choices":[{"message":{"content":null,"reasoning_content":"Check lock state via device.get_screen_state"}}]}"""
        assertEquals(
            "Check lock state via device.get_screen_state",
            com.example.agent.trainer.OnlineTrainerScheduler.extractOpenAiDrillText(reasoningFallbackJson)
        )

        val stringNullJson = """{"choices":[{"message":{"content":"null","reasoning_content":"  "}}]}"""
        assertEquals(null, com.example.agent.trainer.OnlineTrainerScheduler.extractOpenAiDrillText(stringNullJson))

        assertEquals(null, com.example.agent.trainer.OnlineTrainerScheduler.extractOpenAiDrillText(""))
        assertEquals(null, com.example.agent.trainer.OnlineTrainerScheduler.extractOpenAiDrillText("{not-json"))
    }
}

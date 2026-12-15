package com.example

import com.example.agent.AgentConfig
import com.example.agent.AgentSkillsCatalog
import com.example.agent.AgentToolExecutor
import com.example.computeruse.ComputerUseToolRegistry
import com.example.computeruse.TerminalExecutionEngine
import com.example.computeruse.ToolRiskLevel
import com.example.data.local.DefaultRepoSeed
import com.example.data.preferences.RiceConfig
import com.example.data.preferences.RiceWidgetId
import com.example.data.network.SandboxGeminiProvider
import com.example.data.network.SimpleChatTurn
import com.google.firebase.ai.type.FinishReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun preloadedAnimatedWidgetsIncludeCrabLiveCodeLakesideAndNewAsciiArtPack() {
        assertEquals(35, RiceWidgetId.entries.size)
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.CRAB_MASCOT })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.LIVE_CODE })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.LAKESIDE_ASCII })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.DONUT_3D })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.ASCIIQUARIUM })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.BLACK_HOLE })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.NYAN_PULSE })
    }

    @Test
    fun riceConfigDotfilesJsonRoundtripPreservesCustomizations() {
        val original = RiceConfig(
            presetId = "tokyo_night",
            activeWidgetId = RiceWidgetId.LIVE_CODE.id,
            cornerRadiusDp = 4f,
            borderWidthDp = 2f,
            fontScale = 1.1f
        )
        val json = original.toDotfilesJson()
        val parsed = RiceConfig.fromDotfilesJson(json, RiceConfig()).getOrThrow()
        assertEquals("tokyo_night", parsed.presetId)
        assertEquals(RiceWidgetId.LIVE_CODE.id, parsed.activeWidgetId)
        assertEquals(4f, parsed.cornerRadiusDp, 0.01f)
        assertEquals(2f, parsed.borderWidthDp, 0.01f)
        assertEquals(1.1f, parsed.fontScale, 0.01f)
    }

    @Test
    fun defaultRepoSeedIncludesFreeClaudeCodeAndProviders() {
        val bookmark = DefaultRepoSeed.defaultRepoBookmark()
        val providers = DefaultRepoSeed.defaultProviders()
        assertEquals("alishahryar1/free-claude-code", bookmark.id)
        assertTrue(providers.any { it.id == "sandbox_gemini" && it.apiFormat == "FIREBASE_AI" })
        assertTrue(providers.any { it.id == "pollinations" && it.apiFormat == "OPENAI_DIRECT" && it.isFreeTier })
        assertTrue(providers.any { it.id == "openrouter" && it.isFreeTier })
        assertTrue(providers.any { it.id == "nvidia_nim" && it.isFreeTier })
    }

    @Test
    fun agentToolCallParserAndSkillsCatalogWorkAsExpected() {
        val modelOutput = """
            Let me create that website on localhost first.
            <tool_call>{"name":"write_file","args":{"path":"index.html","content":"<h1>Hello</h1>"}}</tool_call>
            Done!
        """.trimIndent()
        val calls = AgentToolExecutor.parseToolCalls(modelOutput)
        assertEquals(1, calls.size)
        assertEquals("write_file", calls[0].name)
        assertTrue(calls[0].argsJson.contains("index.html"))

        val cleaned = AgentToolExecutor.stripToolCalls(modelOutput)
        assertTrue(!cleaned.contains("<tool_call>"))
        assertTrue(cleaned.contains("Done!"))

        val config = AgentConfig()
        assertEquals(6, config.skills.size)
        assertEquals(5, config.mcpServers.size)
        assertTrue(AgentSkillsCatalog.builtInTools().size >= 27)
    }

    @Test
    fun computerUseToolRegistryCoversAll27CanonicalToolsAndRiskLevels() {
        assertEquals(27, ComputerUseToolRegistry.canonicalComputerUseNames.size)
        ComputerUseToolRegistry.canonicalComputerUseNames.forEach { canonical ->
            val spec = ComputerUseToolRegistry.findSpec(canonical)
            assertNotNull("Missing spec for $canonical", spec)
            assertEquals(spec, ComputerUseToolRegistry.findSpec(spec!!.wireName))
            assertTrue(
                "Invalid OpenAI function name ${spec.wireName}",
                spec.wireName.matches(Regex("^[a-zA-Z0-9_-]+$"))
            )
        }

        assertEquals("device.get_info", ComputerUseToolRegistry.resolveCanonicalName("device_status"))
        assertEquals("files.write", ComputerUseToolRegistry.resolveCanonicalName("write_file"))
        assertEquals("browser.get_page_content", ComputerUseToolRegistry.resolveCanonicalName("fetch_url"))

        assertEquals(ToolRiskLevel.CONSEQUENTIAL, ComputerUseToolRegistry.findSpec("terminal.execute")!!.riskLevel)
        assertEquals(ToolRiskLevel.CONSEQUENTIAL, ComputerUseToolRegistry.findSpec("files.delete")!!.riskLevel)
        assertEquals(ToolRiskLevel.SAFE_READ, ComputerUseToolRegistry.findSpec("device.get_info")!!.riskLevel)
    }

    @Test
    fun terminalBlocklistBlocksDestructiveCommandsAndAllowsWorkspaceCommands() {
        assertNotNull(TerminalExecutionEngine.checkSafetyBlocklist("rm -rf /"))
        assertNotNull(TerminalExecutionEngine.checkSafetyBlocklist("su -c id"))
        assertNotNull(TerminalExecutionEngine.checkSafetyBlocklist("dd if=/dev/zero of=/dev/sda"))
        assertNull(TerminalExecutionEngine.checkSafetyBlocklist("ls -la && pwd"))
    }

    @Test
    fun sandboxGeminiBuildsValidToolDeclarationsAndRecoversFromMalformedFunctionCall() {
        val tool = SandboxGeminiProvider.buildFirebaseTool(ComputerUseToolRegistry.allTools)
        assertNotNull(tool)

        assertTrue(SandboxGeminiProvider.isMalformedOrRecoverableReason(FinishReason.MALFORMED_FUNCTION_CALL))
        assertTrue(SandboxGeminiProvider.isMalformedOrRecoverableReason(FinishReason.UNEXPECTED_TOOL_CALL))
        assertFalse(SandboxGeminiProvider.isMalformedOrRecoverableReason(FinishReason.STOP))
        assertTrue(
            SandboxGeminiProvider.isMalformedOrRecoverableStop(
                IllegalStateException("Content generation stopped. Reason: MALFORMED_FUNCTION_CALL")
            )
        )
        assertFalse(SandboxGeminiProvider.isMalformedOrRecoverableStop(IllegalStateException("other error")))

        val turns = listOf(
            SimpleChatTurn("assistant", "Ready."),
            SimpleChatTurn("user", "Check battery"),
            SimpleChatTurn("user", "Also check storage"),
            SimpleChatTurn("assistant", "<tool_call>{\"name\":\"device_get_info\",\"args\":{}}</tool_call>"),
            SimpleChatTurn("user", "<tool_result name=\"device.get_info\">{\"battery\":88}</tool_result>")
        )
        val (history, lastPrompt) = SandboxGeminiProvider.normalizeTurnsForGemini(turns, stripXmlToolSyntax = true)
        assertEquals("user", history.first().role)
        assertEquals("model", history.last().role)
        assertTrue(history.zipWithNext().all { (a, b) -> a.role != b.role })
        assertTrue(lastPrompt.contains("Observed result for device.get_info"))
        assertFalse(lastPrompt.contains("<tool_result"))
    }
}

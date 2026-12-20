package com.example

import com.example.agent.AgentConfig
import com.example.agent.AgentRepository
import com.example.agent.AgentSkill
import com.example.agent.AgentSkillsCatalog
import com.example.agent.AgentToolExecutor
import com.example.computeruse.ComputerUseEngine
import com.example.computeruse.ComputerUseToolRegistry
import com.example.computeruse.HumanGestureMath
import com.example.computeruse.TerminalExecutionEngine
import com.example.computeruse.ToolRiskLevel
import com.example.data.local.DefaultRepoSeed
import com.example.data.preferences.RiceConfig
import com.example.data.preferences.RiceWidgetId
import com.example.data.network.RepoProviderSyncService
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
        assertEquals(47, RiceWidgetId.entries.size)
        assertEquals(12, RiceWidgetId.entries.count { it.category == "Ultra ASCII" })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.CRAB_MASCOT })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.LIVE_CODE })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.LAKESIDE_ASCII })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.DONUT_3D })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.ASCIIQUARIUM })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.BLACK_HOLE })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.NYAN_PULSE })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.MANDELBROT_ZOOM })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.LORENZ_ATTRACTOR })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.RAYMARCH_SPHERE })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.CYBER_CITY_SKYLINE })
    }

    @Test
    fun googleAiStudioPromptTooLongDetectionAndCompactToolsWork() {
        assertTrue(ComputerUseEngine.isPromptTooLongMessage("Prompt is too long: 38400 > 32768"))
        assertTrue(ComputerUseEngine.isPromptTooLongMessage("The input token count exceeds the maximum number of tokens"))
        assertTrue(ComputerUseEngine.isPromptTooLongMessage("Request payload size exceeds limit"))
        assertFalse(ComputerUseEngine.isPromptTooLongMessage("hello world"))
        assertTrue(ComputerUseEngine.GOOGLE_COMPACT_CORE_TOOLS.size in 10..20)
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
        assertTrue(providers.any { it.id == "opencode_zen" && it.baseUrl == "https://opencode.ai/zen/v1" && it.isFreeTier })
        assertTrue(providers.any { it.id == "openrouter" && it.isFreeTier })
        assertTrue(providers.any { it.id == "nvidia_nim" && it.isFreeTier })

        val byId = providers.associateBy { it.id }
        assertTrue(byId.getValue("openrouter").availableModelsCsv.contains("openrouter/free"))
        assertTrue(byId.getValue("openrouter").availableModelsCsv.contains("nvidia/nemotron-3-ultra-550b-a55b:free"))
        assertTrue(byId.getValue("openrouter").availableModelsCsv.contains("google/gemma-4-31b-it:free"))
        assertTrue(byId.getValue("opencode_zen").availableModelsCsv.contains("deepseek-v4.1-flash-free"))
        assertTrue(byId.getValue("groq").availableModelsCsv.contains("openai/gpt-oss-120b"))
        assertTrue(byId.getValue("cerebras").availableModelsCsv.contains("qwen-3.8-27b"))
        assertTrue(byId.getValue("google_aistudio").availableModelsCsv.contains("gemini-3.8-flash"))
        assertTrue(byId.getValue("nvidia_nim").availableModelsCsv.contains("deepseek-ai/deepseek-v4.1-flash"))
        assertTrue(byId.getValue("ollama").availableModelsCsv.contains("qwen3.5:9b"))
        assertFalse(byId.getValue("mistral").isFreeTier)

        val merged = RepoProviderSyncService.mergeModelCsv("a,b,a", "b,c,d", maxItems = 3)
        assertEquals("a,b,c", merged)
        assertTrue(RepoProviderSyncService.isChatCandidateModel("openai/gpt-oss-120b"))
        assertFalse(RepoProviderSyncService.isChatCandidateModel("whisper-large-v3-turbo"))
        assertFalse(RepoProviderSyncService.isChatCandidateModel("meta-llama/llama-prompt-guard-2-22m"))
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
        assertEquals(18, config.skills.size)
        assertEquals(17, config.mcpServers.size)
        assertEquals(18, config.skills.map { it.id }.toSet().size)
        assertEquals(17, config.mcpServers.map { it.id }.toSet().size)
        assertTrue(AgentSkillsCatalog.builtInTools().size >= 40)

        // Every tool claimed by a built-in MCP must exist in ComputerUseToolRegistry
        config.mcpServers.filter { it.isBuiltIn }.forEach { srv ->
            assertTrue("Built-in MCP ${srv.id} has no tools", srv.discoveredTools.isNotEmpty())
            srv.discoveredTools.forEach { toolName ->
                assertNotNull(
                    "Built-in MCP ${srv.id} references unknown tool '$toolName'",
                    ComputerUseToolRegistry.findSpec(toolName)
                )
            }
        }
    }

    @Test
    fun humanGestureMathAndDefaultMergeWorkAsExpected() {
        val ctrl = HumanGestureMath.computeCurveControlPoint(500f, 1500f, 500f, 500f, 20f)
        assertEquals(520f, ctrl.x, 0.5f)
        assertEquals(1000f, ctrl.y, 0.5f)

        val (f1, f2) = HumanGestureMath.computePinchEndpoints(500f, 1000f, 60f, 220f)
        assertTrue(f1.second.x < f1.first.x)
        assertTrue(f2.second.x > f2.first.x)

        val chunks = HumanGestureMath.buildTypingPlan("", "Hello, ArchCode world!", humanLike = true)
        assertTrue(chunks.size > 1)
        assertEquals("Hello, ArchCode world!", chunks.last().cumulativeText)
        assertEquals(0L, chunks.last().delayMs)

        val instant = HumanGestureMath.buildTypingPlan("Hi ", "there", humanLike = false)
        assertEquals(1, instant.size)
        assertEquals("Hi there", instant[0].cumulativeText)

        // Verify new defaults are merged into an older saved config without losing custom skills or toggles
        val legacySkill = AgentSkillsCatalog.defaultSkills().first().copy(isEnabled = false)
        val customSkill = AgentSkill("custom_test", "Custom", "User", "desc", "inst", isEnabled = true)
        val olderConfig = AgentConfig(
            skills = listOf(legacySkill, customSkill),
            mcpServers = listOf(AgentSkillsCatalog.defaultMcpServers().first().copy(isEnabled = false))
        )
        val merged = AgentRepository.mergeMissingDefaults(olderConfig)
        assertEquals(19, merged.skills.size)
        assertEquals(17, merged.mcpServers.size)
        assertFalse(merged.skills.first { it.id == legacySkill.id }.isEnabled)
        assertTrue(merged.skills.any { it.id == "custom_test" })
        assertFalse(merged.mcpServers.first { it.id == "mcp_computer_use" }.isEnabled)
    }

    @Test
    fun extendedPhoneNodeToolsHaveValidSchemasAndRiskLevels() {
        val newTools = listOf(
            "ui.double_tap", "ui.drag", "ui.pinch", "ui.text_action",
            "device.global_action", "device.get_screen_state", "device.keep_awake",
            "device.release_awake", "device.get_audio_state", "device.set_volume",
            "device.media_control", "device.create_alarm_or_timer", "device.compose_draft"
        )
        newTools.forEach { canonical ->
            val spec = ComputerUseToolRegistry.findSpec(canonical)
            assertNotNull("Missing spec for $canonical", spec)
            assertTrue(spec!!.wireName.matches(Regex("^[a-zA-Z0-9_-]+$")))
        }
        assertEquals(ToolRiskLevel.CONSEQUENTIAL, ComputerUseToolRegistry.findSpec("device.compose_draft")!!.riskLevel)
        assertEquals(ToolRiskLevel.SAFE_READ, ComputerUseToolRegistry.findSpec("device.get_screen_state")!!.riskLevel)
        assertEquals(ToolRiskLevel.SAFE_READ, ComputerUseToolRegistry.findSpec("device.get_audio_state")!!.riskLevel)
        assertEquals(ToolRiskLevel.UI_ACTION, ComputerUseToolRegistry.findSpec("ui.drag")!!.riskLevel)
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

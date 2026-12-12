package com.example

import com.example.agent.AgentConfig
import com.example.agent.AgentSkillsCatalog
import com.example.agent.AgentToolExecutor
import com.example.data.local.DefaultRepoSeed
import com.example.data.preferences.RiceConfig
import com.example.data.preferences.RiceWidgetId
import org.junit.Assert.assertEquals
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
        assertEquals(4, config.mcpServers.size)
        assertEquals(12, AgentSkillsCatalog.builtInTools().size)
    }
}

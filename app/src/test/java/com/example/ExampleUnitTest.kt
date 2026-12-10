package com.example

import com.example.data.local.DefaultRepoSeed
import com.example.data.preferences.RiceConfig
import com.example.data.preferences.RiceWidgetId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun preloadedAnimatedWidgetsIncludeCrabLiveCodeAndLakesideAscii() {
        assertEquals(13, RiceWidgetId.entries.size)
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.CRAB_MASCOT })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.LIVE_CODE })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.LAKESIDE_ASCII })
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
}

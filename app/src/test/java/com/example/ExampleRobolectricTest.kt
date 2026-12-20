package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.agent.AgentToolExecutor
import com.example.computeruse.ComputerUseToolRegistry
import com.example.computeruse.SafetyPolicyManager
import com.example.data.local.DefaultRepoSeed
import com.example.data.preferences.RiceConfig
import com.example.data.preferences.RiceWidgetId
import com.example.ui.widgets.PortraitAsciiLoader
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read app name from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("ArchCode", appName)
    }

    @Test
    fun `seventeen curated mythic and portrait ascii widgets are registered and decode cleanly`() {
        assertEquals(17, RiceWidgetId.entries.size)
        assertEquals(3, RiceWidgetId.entries.count { it.category == "Portraits" })
        assertEquals(9, RiceWidgetId.entries.count { it.category == "Mythic ASCII" })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.MYTHIC_SATURN })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.MYTHIC_WAVES })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.MYTHIC_KOI })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.PORTRAIT_REZE_DAISY })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.PORTRAIT_REZE_BUN })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.PORTRAIT_ELLEN_RED })
        assertEquals(RiceWidgetId.MYTHIC_SATURN, RiceWidgetId.fromId("crab_mascot"))
        assertEquals(RiceWidgetId.MYTHIC_SATURN, RiceWidgetId.fromId("mandelbrot_zoom"))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val expected = listOf(
            "reze_daisy.aart" to Pair(212, 132),
            "reze_bun.aart" to Pair(180, 150),
            "ellen_red.aart" to Pair(186, 146)
        )
        expected.forEach { (name, dims) ->
            val bytes = context.assets.open("ascii/$name").use { it.readBytes() }
            val frame = PortraitAsciiLoader.decode(bytes)
            assertEquals("Width mismatch for $name", dims.first, frame.w)
            assertEquals("Height mismatch for $name", dims.second, frame.h)
            assertTrue("Expected ultra-dense glyphs in $name", frame.chars.count { it != ' ' } > 18000)
        }
    }

    @Test
    fun `rice config dotfiles json roundtrip preserves customizations`() {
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
    fun `default repo seed includes free claude code and free providers`() {
        val bookmark = DefaultRepoSeed.defaultRepoBookmark()
        val providers = DefaultRepoSeed.defaultProviders()
        assertEquals("alishahryar1/free-claude-code", bookmark.id)
        assertTrue(providers.any { it.id == "openrouter" && it.isFreeTier })
        assertTrue(providers.any { it.id == "nvidia_nim" && it.isFreeTier })
    }

    @Test
    fun `openai tool schemas validation and native tool_calls parser work`() {
        val openAiTools = ComputerUseToolRegistry.toOpenAiToolsArray()
        assertEquals(ComputerUseToolRegistry.allTools.size, openAiTools.length())

        val launchSpec = ComputerUseToolRegistry.findSpec("device.launch_app")!!
        assertNotNull(ComputerUseToolRegistry.validateArgs(launchSpec, JSONObject()))
        assertNull(ComputerUseToolRegistry.validateArgs(launchSpec, JSONObject().put("app", "Chrome")))

        val messageObj = JSONObject().put(
            "tool_calls",
            JSONArray().put(
                JSONObject()
                    .put("id", "call_abc123")
                    .put("type", "function")
                    .put(
                        "function",
                        JSONObject()
                            .put("name", "device_get_info")
                            .put("arguments", "{}")
                    )
            )
        )
        val parsed = AgentToolExecutor.parseOpenAiToolCalls(messageObj)
        assertEquals(1, parsed.size)
        assertEquals("call_abc123", parsed[0].callId)
        assertEquals("device_get_info", parsed[0].name)

        SafetyPolicyManager.setConfirmationPolicy(true)
        val termSpec = ComputerUseToolRegistry.findSpec("terminal.execute")!!
        val infoSpec = ComputerUseToolRegistry.findSpec("device.get_info")!!
        assertNotNull(SafetyPolicyManager.shouldPromptUser(termSpec, JSONObject().put("command", "ls")))
        assertNull(SafetyPolicyManager.shouldPromptUser(infoSpec, JSONObject()))
    }
}

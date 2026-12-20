package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.agent.AgentToolExecutor
import com.example.computeruse.ComputerUseToolRegistry
import com.example.computeruse.SafetyPolicyManager
import com.example.data.local.DefaultRepoSeed
import com.example.data.preferences.RiceConfig
import com.example.data.preferences.RiceWidgetId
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
    fun `forty-seven preloaded animated widgets are registered`() {
        assertEquals(47, RiceWidgetId.entries.size)
        assertEquals(12, RiceWidgetId.entries.count { it.category == "Ultra ASCII" })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.CRAB_MASCOT })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.LIVE_CODE })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.DONUT_3D })
        assertTrue(RiceWidgetId.entries.any { it == RiceWidgetId.MANDELBROT_ZOOM })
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

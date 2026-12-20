package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.riceDataStore: DataStore<Preferences> by preferencesDataStore(name = "archcode_rice_prefs")

class RicePreferencesRepository(private val context: Context) {

    private object Keys {
        val PRESET_ID = stringPreferencesKey("preset_id")
        val ACTIVE_WIDGET_ID = stringPreferencesKey("active_widget_id")
        val SHOW_WIDGET_DOCK = booleanPreferencesKey("show_widget_dock")
        val BG_HEX = stringPreferencesKey("bg_hex")
        val SURFACE_HEX = stringPreferencesKey("surface_hex")
        val SURFACE_ALT_HEX = stringPreferencesKey("surface_alt_hex")
        val ACCENT_HEX = stringPreferencesKey("accent_hex")
        val SECONDARY_ACCENT_HEX = stringPreferencesKey("secondary_accent_hex")
        val BORDER_HEX = stringPreferencesKey("border_hex")
        val TEXT_PRIMARY_HEX = stringPreferencesKey("text_primary_hex")
        val TEXT_MUTED_HEX = stringPreferencesKey("text_muted_hex")
        val IS_LIGHT_MODE = booleanPreferencesKey("is_light_mode")
        val UI_FONT_ID = stringPreferencesKey("ui_font_id")
        val CODE_FONT_ID = stringPreferencesKey("code_font_id")
        val FONT_SCALE = floatPreferencesKey("font_scale")
        val CORNER_RADIUS_DP = floatPreferencesKey("corner_radius_dp")
        val BORDER_WIDTH_DP = floatPreferencesKey("border_width_dp")
        val DENSITY_ID = stringPreferencesKey("density_id")
        val MESSAGE_STYLE_ID = stringPreferencesKey("message_style_id")
        val NAV_STYLE_ID = stringPreferencesKey("nav_style_id")
        val SHOW_WAYBAR_PING = booleanPreferencesKey("show_waybar_ping")
        val SHOW_WAYBAR_MODEL = booleanPreferencesKey("show_waybar_model")
        val SHOW_WAYBAR_TOKENS = booleanPreferencesKey("show_waybar_tokens")
        val SHOW_WAYBAR_BRANCH = booleanPreferencesKey("show_waybar_branch")
        val PROXY_PORT = intPreferencesKey("proxy_port")
        val USE_EXTERNAL_SERVER = booleanPreferencesKey("use_external_server")
        val EXTERNAL_SERVER_URL = stringPreferencesKey("external_server_url")
        val GITHUB_TOKEN = stringPreferencesKey("github_token")
        val ACTIVE_PROVIDER_ID = stringPreferencesKey("active_provider_id")
        val ACTIVE_MODEL_ID = stringPreferencesKey("active_model_id")
        val RUNTIME_MODE_ID = stringPreferencesKey("runtime_mode_id")
        val OPENCODE_REMOTE_URL = stringPreferencesKey("opencode_remote_url")
    }

    val riceConfigFlow: Flow<RiceConfig> = context.riceDataStore.data.map { prefs ->
        val def = RiceConfig()
        RiceConfig(
            presetId = prefs[Keys.PRESET_ID] ?: def.presetId,
            activeWidgetId = prefs[Keys.ACTIVE_WIDGET_ID] ?: def.activeWidgetId,
            showWidgetDock = prefs[Keys.SHOW_WIDGET_DOCK] ?: def.showWidgetDock,
            backgroundHex = prefs[Keys.BG_HEX] ?: def.backgroundHex,
            surfaceHex = prefs[Keys.SURFACE_HEX] ?: def.surfaceHex,
            surfaceAltHex = prefs[Keys.SURFACE_ALT_HEX] ?: def.surfaceAltHex,
            accentHex = prefs[Keys.ACCENT_HEX] ?: def.accentHex,
            secondaryAccentHex = prefs[Keys.SECONDARY_ACCENT_HEX] ?: def.secondaryAccentHex,
            borderHex = prefs[Keys.BORDER_HEX] ?: def.borderHex,
            textPrimaryHex = prefs[Keys.TEXT_PRIMARY_HEX] ?: def.textPrimaryHex,
            textMutedHex = prefs[Keys.TEXT_MUTED_HEX] ?: def.textMutedHex,
            isLightMode = prefs[Keys.IS_LIGHT_MODE] ?: def.isLightMode,
            uiFontId = prefs[Keys.UI_FONT_ID] ?: def.uiFontId,
            codeFontId = prefs[Keys.CODE_FONT_ID] ?: def.codeFontId,
            fontScale = prefs[Keys.FONT_SCALE] ?: def.fontScale,
            cornerRadiusDp = prefs[Keys.CORNER_RADIUS_DP] ?: def.cornerRadiusDp,
            borderWidthDp = prefs[Keys.BORDER_WIDTH_DP] ?: def.borderWidthDp,
            densityId = prefs[Keys.DENSITY_ID] ?: def.densityId,
            messageStyleId = prefs[Keys.MESSAGE_STYLE_ID] ?: def.messageStyleId,
            navStyleId = prefs[Keys.NAV_STYLE_ID] ?: def.navStyleId,
            showWaybarPing = prefs[Keys.SHOW_WAYBAR_PING] ?: def.showWaybarPing,
            showWaybarModel = prefs[Keys.SHOW_WAYBAR_MODEL] ?: def.showWaybarModel,
            showWaybarTokens = prefs[Keys.SHOW_WAYBAR_TOKENS] ?: def.showWaybarTokens,
            showWaybarBranch = prefs[Keys.SHOW_WAYBAR_BRANCH] ?: def.showWaybarBranch,
            proxyPort = prefs[Keys.PROXY_PORT] ?: def.proxyPort,
            useExternalServer = prefs[Keys.USE_EXTERNAL_SERVER] ?: def.useExternalServer,
            externalServerUrl = prefs[Keys.EXTERNAL_SERVER_URL] ?: def.externalServerUrl,
            githubToken = prefs[Keys.GITHUB_TOKEN] ?: def.githubToken,
            activeProviderId = prefs[Keys.ACTIVE_PROVIDER_ID] ?: def.activeProviderId,
            activeModelId = prefs[Keys.ACTIVE_MODEL_ID] ?: def.activeModelId,
            runtimeModeId = prefs[Keys.RUNTIME_MODE_ID] ?: def.runtimeModeId,
            openCodeRemoteUrl = prefs[Keys.OPENCODE_REMOTE_URL] ?: def.openCodeRemoteUrl
        )
    }

    suspend fun updateConfig(transform: (RiceConfig) -> RiceConfig) {
        context.riceDataStore.edit { prefs ->
            val current = RiceConfig(
                presetId = prefs[Keys.PRESET_ID] ?: "catppuccin_mocha",
                activeWidgetId = prefs[Keys.ACTIVE_WIDGET_ID] ?: RiceWidgetId.MYTHIC_SATURN.id,
                showWidgetDock = prefs[Keys.SHOW_WIDGET_DOCK] ?: true,
                backgroundHex = prefs[Keys.BG_HEX] ?: "#11111B",
                surfaceHex = prefs[Keys.SURFACE_HEX] ?: "#181825",
                surfaceAltHex = prefs[Keys.SURFACE_ALT_HEX] ?: "#1E1E2E",
                accentHex = prefs[Keys.ACCENT_HEX] ?: "#89B4FA",
                secondaryAccentHex = prefs[Keys.SECONDARY_ACCENT_HEX] ?: "#FAB387",
                borderHex = prefs[Keys.BORDER_HEX] ?: "#313244",
                textPrimaryHex = prefs[Keys.TEXT_PRIMARY_HEX] ?: "#CDD6F4",
                textMutedHex = prefs[Keys.TEXT_MUTED_HEX] ?: "#9399B2",
                isLightMode = prefs[Keys.IS_LIGHT_MODE] ?: false,
                uiFontId = prefs[Keys.UI_FONT_ID] ?: RiceFontOption.SPACE_GROTESK.id,
                codeFontId = prefs[Keys.CODE_FONT_ID] ?: RiceFontOption.JETBRAINS_MONO.id,
                fontScale = prefs[Keys.FONT_SCALE] ?: 1.0f,
                cornerRadiusDp = prefs[Keys.CORNER_RADIUS_DP] ?: 10f,
                borderWidthDp = prefs[Keys.BORDER_WIDTH_DP] ?: 1f,
                densityId = prefs[Keys.DENSITY_ID] ?: RiceDensity.BALANCED.id,
                messageStyleId = prefs[Keys.MESSAGE_STYLE_ID] ?: MessageStyle.TILED_TERMINAL.id,
                navStyleId = prefs[Keys.NAV_STYLE_ID] ?: NavDockStyle.FLOATING_DOCK.id,
                showWaybarPing = prefs[Keys.SHOW_WAYBAR_PING] ?: true,
                showWaybarModel = prefs[Keys.SHOW_WAYBAR_MODEL] ?: true,
                showWaybarTokens = prefs[Keys.SHOW_WAYBAR_TOKENS] ?: true,
                showWaybarBranch = prefs[Keys.SHOW_WAYBAR_BRANCH] ?: true,
                proxyPort = prefs[Keys.PROXY_PORT] ?: 8082,
                useExternalServer = prefs[Keys.USE_EXTERNAL_SERVER] ?: false,
                externalServerUrl = prefs[Keys.EXTERNAL_SERVER_URL] ?: "http://127.0.0.1:8082",
                githubToken = prefs[Keys.GITHUB_TOKEN] ?: "",
                activeProviderId = prefs[Keys.ACTIVE_PROVIDER_ID] ?: "sandbox_gemini",
                activeModelId = prefs[Keys.ACTIVE_MODEL_ID] ?: "gemini-4-hydrogen",
                runtimeModeId = prefs[Keys.RUNTIME_MODE_ID] ?: "legacy_archcode",
                openCodeRemoteUrl = prefs[Keys.OPENCODE_REMOTE_URL] ?: "http://127.0.0.1:4096"
            )
            val next = transform(current)
            prefs[Keys.PRESET_ID] = next.presetId
            prefs[Keys.ACTIVE_WIDGET_ID] = next.activeWidgetId
            prefs[Keys.SHOW_WIDGET_DOCK] = next.showWidgetDock
            prefs[Keys.BG_HEX] = next.backgroundHex
            prefs[Keys.SURFACE_HEX] = next.surfaceHex
            prefs[Keys.SURFACE_ALT_HEX] = next.surfaceAltHex
            prefs[Keys.ACCENT_HEX] = next.accentHex
            prefs[Keys.SECONDARY_ACCENT_HEX] = next.secondaryAccentHex
            prefs[Keys.BORDER_HEX] = next.borderHex
            prefs[Keys.TEXT_PRIMARY_HEX] = next.textPrimaryHex
            prefs[Keys.TEXT_MUTED_HEX] = next.textMutedHex
            prefs[Keys.IS_LIGHT_MODE] = next.isLightMode
            prefs[Keys.UI_FONT_ID] = next.uiFontId
            prefs[Keys.CODE_FONT_ID] = next.codeFontId
            prefs[Keys.FONT_SCALE] = next.fontScale
            prefs[Keys.CORNER_RADIUS_DP] = next.cornerRadiusDp
            prefs[Keys.BORDER_WIDTH_DP] = next.borderWidthDp
            prefs[Keys.DENSITY_ID] = next.densityId
            prefs[Keys.MESSAGE_STYLE_ID] = next.messageStyleId
            prefs[Keys.NAV_STYLE_ID] = next.navStyleId
            prefs[Keys.SHOW_WAYBAR_PING] = next.showWaybarPing
            prefs[Keys.SHOW_WAYBAR_MODEL] = next.showWaybarModel
            prefs[Keys.SHOW_WAYBAR_TOKENS] = next.showWaybarTokens
            prefs[Keys.SHOW_WAYBAR_BRANCH] = next.showWaybarBranch
            prefs[Keys.PROXY_PORT] = next.proxyPort
            prefs[Keys.USE_EXTERNAL_SERVER] = next.useExternalServer
            prefs[Keys.EXTERNAL_SERVER_URL] = next.externalServerUrl
            prefs[Keys.GITHUB_TOKEN] = next.githubToken
            prefs[Keys.ACTIVE_PROVIDER_ID] = next.activeProviderId
            prefs[Keys.ACTIVE_MODEL_ID] = next.activeModelId
            prefs[Keys.RUNTIME_MODE_ID] = next.runtimeModeId
            prefs[Keys.OPENCODE_REMOTE_URL] = next.openCodeRemoteUrl
        }
    }

    suspend fun applyPreset(preset: RicePreset) {
        updateConfig { current ->
            current.copy(
                presetId = preset.id,
                backgroundHex = preset.backgroundHex,
                surfaceHex = preset.surfaceHex,
                surfaceAltHex = preset.surfaceAltHex,
                accentHex = preset.accentHex,
                secondaryAccentHex = preset.secondaryAccentHex,
                borderHex = preset.borderHex,
                textPrimaryHex = preset.textPrimaryHex,
                textMutedHex = preset.textMutedHex,
                isLightMode = preset.isLightMode
            )
        }
    }
}

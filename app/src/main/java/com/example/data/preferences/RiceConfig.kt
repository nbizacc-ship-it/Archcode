package com.example.data.preferences

import androidx.compose.ui.graphics.Color
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory

enum class RiceFontOption(val id: String, val label: String) {
    SPACE_GROTESK("space_grotesk", "Space Grotesk"),
    INTER("inter", "Inter"),
    JETBRAINS_MONO("jetbrains_mono", "JetBrains Mono"),
    IBM_PLEX_MONO("ibm_plex_mono", "IBM Plex Mono");

    companion object {
        fun fromId(id: String): RiceFontOption = entries.firstOrNull { it.id == id } ?: INTER
    }
}

enum class RiceDensity(val id: String, val label: String, val paddingMultiplier: Float) {
    COMPACT("compact", "Compact Tiled", 0.78f),
    BALANCED("balanced", "Balanced", 1.0f),
    SPACIOUS("spacious", "Spacious", 1.25f);

    companion object {
        fun fromId(id: String): RiceDensity = entries.firstOrNull { it.id == id } ?: BALANCED
    }
}

enum class MessageStyle(val id: String, val label: String) {
    TILED_TERMINAL("tiled_terminal", "Tiled Terminal"),
    MINIMAL_STREAM("minimal_stream", "Minimal Stream"),
    EDITORIAL_CARD("editorial_card", "Editorial Cards");

    companion object {
        fun fromId(id: String): MessageStyle = entries.firstOrNull { it.id == id } ?: TILED_TERMINAL
    }
}

enum class NavDockStyle(val id: String, val label: String) {
    TILED_BAR("tiled_bar", "Tiled WM Bar"),
    FLOATING_DOCK("floating_dock", "Floating Pill Dock");

    companion object {
        fun fromId(id: String): NavDockStyle = entries.firstOrNull { it.id == id } ?: FLOATING_DOCK
    }
}

enum class RiceWidgetId(
    val id: String,
    val title: String,
    val subtitle: String,
    val category: String
) {
    PORTRAIT_REZE_DAISY("portrait_reze_daisy", "Reze · Daisy Rain", "212×132 (~28K ch) soft rain, sway & petals", "Portraits"),
    PORTRAIT_REZE_BUN("portrait_reze_bun", "Reze · Nocturne", "180×150 (~27K cell) halo arcs, sway & motes", "Portraits"),
    PORTRAIT_ELLEN_RED("portrait_ellen_red", "Ellen · Crimson", "186×146 (~27K ch) crimson sheen, sway & embers", "Portraits"),
    MYTHIC_SATURN("mythic_saturn", "Saturn Phosphor", "Tilted glowing ring planet & Cassini shadow gap", "Mythic ASCII"),
    MYTHIC_WAVES("mythic_waves", "Surf Waves + Code", "Diagonal luminous ASCII surf & live waves.py", "Mythic ASCII"),
    MYTHIC_KOI("mythic_koi", "Phosphor Koi", "Glowing white, gold & crimson swimming koi school", "Mythic ASCII"),
    MYTHIC_TORII_MOON("mythic_torii_moon", "Blood Moon Torii", "Shrine gate silhouette, crimson moon & petals", "Mythic ASCII"),
    MYTHIC_PHOENIX_ASH("mythic_phoenix_ash", "Phoenix Ash", "Sweeping solar-fire wings & rising embers", "Mythic ASCII"),
    MYTHIC_DRAGON_COIL("mythic_dragon_coil", "Celestial Dragon", "Jade-gold eastern dragon weaving through mist", "Mythic ASCII"),
    MYTHIC_KATANA_SLASH("mythic_katana_slash", "Katana Crescent", "Diagonal iaijutsu blade arc cutting rain", "Mythic ASCII"),
    MYTHIC_JELLYFISH("mythic_jellyfish", "Abyssal Medusa", "Bioluminescent pulsing bell & glowing ribbons", "Mythic ASCII"),
    MYTHIC_SWORD_SHRINE("mythic_sword_shrine", "Coiled Blade", "Planted greatsword inside roaring bonfire ash", "Mythic ASCII"),
    LAKESIDE_ASCII("lakeside_ascii", "Lakeside ASCII", "Seasonal willow swing, lake & live code", "Scenic"),
    LIVE_CODE("live_code", "Live Code Stream", "Typewriter syntax-highlighted buffer", "Code"),
    ARCH_FETCH("arch_fetch", "ArchFetch Info", "Neofetch crest & live phone telemetry", "System"),
    POMODORO_RING("pomodoro_ring", "Focus Timer", "Interactive 25m coding sprint ring", "Utility"),
    HEX_CLOCK("hex_clock", "Hex Uptime Clock", "Live ISO clock + hex session counter", "System");

    companion object {
        fun fromId(id: String): RiceWidgetId = entries.firstOrNull { it.id == id } ?: MYTHIC_SATURN
    }
}

data class RicePreset(
    val id: String,
    val name: String,
    val backgroundHex: String,
    val surfaceHex: String,
    val surfaceAltHex: String,
    val accentHex: String,
    val secondaryAccentHex: String,
    val borderHex: String,
    val textPrimaryHex: String,
    val textMutedHex: String,
    val isLightMode: Boolean
)

object RicePresets {
    val all: List<RicePreset> = listOf(
        RicePreset(
            id = "catppuccin_mocha",
            name = "Catppuccin Mocha",
            backgroundHex = "#11111B",
            surfaceHex = "#181825",
            surfaceAltHex = "#1E1E2E",
            accentHex = "#89B4FA",
            secondaryAccentHex = "#FAB387",
            borderHex = "#313244",
            textPrimaryHex = "#CDD6F4",
            textMutedHex = "#9399B2",
            isLightMode = false
        ),
        RicePreset(
            id = "tokyo_night",
            name = "Tokyo Night",
            backgroundHex = "#16161E",
            surfaceHex = "#1A1B26",
            surfaceAltHex = "#24283B",
            accentHex = "#7AA2F7",
            secondaryAccentHex = "#BB9AF7",
            borderHex = "#2F3549",
            textPrimaryHex = "#C0CAF5",
            textMutedHex = "#787C99",
            isLightMode = false
        ),
        RicePreset(
            id = "gruvbox_material",
            name = "Gruvbox Material",
            backgroundHex = "#1D2021",
            surfaceHex = "#282828",
            surfaceAltHex = "#32302F",
            accentHex = "#FE8019",
            secondaryAccentHex = "#B8BB26",
            borderHex = "#3C3836",
            textPrimaryHex = "#EBDBB2",
            textMutedHex = "#A89984",
            isLightMode = false
        ),
        RicePreset(
            id = "nord_polar",
            name = "Nord Polar",
            backgroundHex = "#242933",
            surfaceHex = "#2E3440",
            surfaceAltHex = "#3B4252",
            accentHex = "#88C0D0",
            secondaryAccentHex = "#EBCB8B",
            borderHex = "#434C5E",
            textPrimaryHex = "#ECEFF4",
            textMutedHex = "#9AA5B8",
            isLightMode = false
        ),
        RicePreset(
            id = "arch_monochrome",
            name = "Arch Monochrome",
            backgroundHex = "#0A0A0A",
            surfaceHex = "#121212",
            surfaceAltHex = "#1A1A1A",
            accentHex = "#1793D1",
            secondaryAccentHex = "#F5F5F5",
            borderHex = "#2A2A2A",
            textPrimaryHex = "#F2F2F2",
            textMutedHex = "#8C8C8C",
            isLightMode = false
        ),
        RicePreset(
            id = "gruvbox_light",
            name = "Gruvbox Paper",
            backgroundHex = "#FBF1C7",
            surfaceHex = "#F2E5BC",
            surfaceAltHex = "#EBDBB2",
            accentHex = "#076678",
            secondaryAccentHex = "#AF3A03",
            borderHex = "#D5C4A1",
            textPrimaryHex = "#282828",
            textMutedHex = "#665C54",
            isLightMode = true
        )
    )

    fun byId(id: String): RicePreset = all.firstOrNull { it.id == id } ?: all.first()
}

data class RiceDotfilesPayload(
    val presetId: String = "catppuccin_mocha",
    val activeWidgetId: String = RiceWidgetId.MYTHIC_SATURN.id,
    val showWidgetDock: Boolean = true,
    val backgroundHex: String = "#11111B",
    val surfaceHex: String = "#181825",
    val surfaceAltHex: String = "#1E1E2E",
    val accentHex: String = "#89B4FA",
    val secondaryAccentHex: String = "#FAB387",
    val borderHex: String = "#313244",
    val textPrimaryHex: String = "#CDD6F4",
    val textMutedHex: String = "#9399B2",
    val isLightMode: Boolean = false,
    val uiFontId: String = RiceFontOption.SPACE_GROTESK.id,
    val codeFontId: String = RiceFontOption.JETBRAINS_MONO.id,
    val fontScale: Float = 1.0f,
    val cornerRadiusDp: Float = 10f,
    val borderWidthDp: Float = 1f,
    val densityId: String = RiceDensity.BALANCED.id,
    val messageStyleId: String = MessageStyle.TILED_TERMINAL.id,
    val navStyleId: String = NavDockStyle.FLOATING_DOCK.id,
    val showWaybarPing: Boolean = true,
    val showWaybarModel: Boolean = true,
    val showWaybarTokens: Boolean = true,
    val showWaybarBranch: Boolean = true
)

data class RiceConfig(
    val presetId: String = "catppuccin_mocha",
    val activeWidgetId: String = RiceWidgetId.MYTHIC_SATURN.id,
    val showWidgetDock: Boolean = true,
    val backgroundHex: String = "#11111B",
    val surfaceHex: String = "#181825",
    val surfaceAltHex: String = "#1E1E2E",
    val accentHex: String = "#89B4FA",
    val secondaryAccentHex: String = "#FAB387",
    val borderHex: String = "#313244",
    val textPrimaryHex: String = "#CDD6F4",
    val textMutedHex: String = "#9399B2",
    val isLightMode: Boolean = false,
    val uiFontId: String = RiceFontOption.SPACE_GROTESK.id,
    val codeFontId: String = RiceFontOption.JETBRAINS_MONO.id,
    val fontScale: Float = 1.0f,
    val cornerRadiusDp: Float = 10f,
    val borderWidthDp: Float = 1f,
    val densityId: String = RiceDensity.BALANCED.id,
    val messageStyleId: String = MessageStyle.TILED_TERMINAL.id,
    val navStyleId: String = NavDockStyle.FLOATING_DOCK.id,
    val showWaybarPing: Boolean = true,
    val showWaybarModel: Boolean = true,
    val showWaybarTokens: Boolean = true,
    val showWaybarBranch: Boolean = true,
    val proxyPort: Int = 8082,
    val useExternalServer: Boolean = false,
    val externalServerUrl: String = "http://127.0.0.1:8082",
    val githubToken: String = "",
    val activeProviderId: String = "sandbox_gemini",
    val activeModelId: String = "gemini-4-hydrogen",
    val runtimeModeId: String = "legacy_archcode",
    val openCodeRemoteUrl: String = "http://127.0.0.1:4096"
) {
    fun toDotfilesJson(): String {
        val payload = RiceDotfilesPayload(
            presetId = presetId,
            activeWidgetId = activeWidgetId,
            showWidgetDock = showWidgetDock,
            backgroundHex = backgroundHex,
            surfaceHex = surfaceHex,
            surfaceAltHex = surfaceAltHex,
            accentHex = accentHex,
            secondaryAccentHex = secondaryAccentHex,
            borderHex = borderHex,
            textPrimaryHex = textPrimaryHex,
            textMutedHex = textMutedHex,
            isLightMode = isLightMode,
            uiFontId = uiFontId,
            codeFontId = codeFontId,
            fontScale = fontScale,
            cornerRadiusDp = cornerRadiusDp,
            borderWidthDp = borderWidthDp,
            densityId = densityId,
            messageStyleId = messageStyleId,
            navStyleId = navStyleId,
            showWaybarPing = showWaybarPing,
            showWaybarModel = showWaybarModel,
            showWaybarTokens = showWaybarTokens,
            showWaybarBranch = showWaybarBranch
        )
        return moshiAdapter.indent("  ").toJson(payload)
    }

    companion object {
        private val moshiAdapter = Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
            .adapter(RiceDotfilesPayload::class.java)

        fun fromDotfilesJson(raw: String, current: RiceConfig): Result<RiceConfig> = runCatching {
            val dto = moshiAdapter.fromJson(raw) ?: error("Invalid dotfiles JSON")
            current.copy(
                presetId = dto.presetId,
                activeWidgetId = dto.activeWidgetId,
                showWidgetDock = dto.showWidgetDock,
                backgroundHex = sanitizeHex(dto.backgroundHex, current.backgroundHex),
                surfaceHex = sanitizeHex(dto.surfaceHex, current.surfaceHex),
                surfaceAltHex = sanitizeHex(dto.surfaceAltHex, current.surfaceAltHex),
                accentHex = sanitizeHex(dto.accentHex, current.accentHex),
                secondaryAccentHex = sanitizeHex(dto.secondaryAccentHex, current.secondaryAccentHex),
                borderHex = sanitizeHex(dto.borderHex, current.borderHex),
                textPrimaryHex = sanitizeHex(dto.textPrimaryHex, current.textPrimaryHex),
                textMutedHex = sanitizeHex(dto.textMutedHex, current.textMutedHex),
                isLightMode = dto.isLightMode,
                uiFontId = dto.uiFontId,
                codeFontId = dto.codeFontId,
                fontScale = sanitizeFloat(dto.fontScale, current.fontScale, 0.85f, 1.25f),
                cornerRadiusDp = sanitizeFloat(dto.cornerRadiusDp, current.cornerRadiusDp, 0f, 22f),
                borderWidthDp = sanitizeFloat(dto.borderWidthDp, current.borderWidthDp, 0f, 2.5f),
                densityId = dto.densityId,
                messageStyleId = dto.messageStyleId,
                navStyleId = dto.navStyleId,
                showWaybarPing = dto.showWaybarPing,
                showWaybarModel = dto.showWaybarModel,
                showWaybarTokens = dto.showWaybarTokens,
                showWaybarBranch = dto.showWaybarBranch
            )
        }

        internal fun sanitizeFloat(candidate: Float, fallback: Float, min: Float, max: Float): Float {
            val safe = if (candidate.isFinite()) candidate else fallback
            return safe.coerceIn(min, max)
        }

        fun sanitizeHex(candidate: String, fallback: String): String {
            val cleaned = candidate.trim().let { if (it.startsWith("#")) it else "#$it" }
            return if (Regex("^#[0-9A-Fa-f]{6}$").matches(cleaned)) cleaned.uppercase() else fallback
        }
    }
}

private val HEX_6_REGEX = Regex("^[0-9A-Fa-f]{6}$")
private val HEX_8_REGEX = Regex("^[0-9A-Fa-f]{8}$")

fun parseHexColor(hex: String, fallback: Color = Color(0xFF89B4FA)): Color {
    val cleaned = hex.trim().removePrefix("#")
    return when {
        HEX_6_REGEX.matches(cleaned) -> runCatching { Color(("FF$cleaned").toLong(16)) }.getOrDefault(fallback)
        HEX_8_REGEX.matches(cleaned) -> runCatching { Color(cleaned.toLong(16)) }.getOrDefault(fallback)
        else -> fallback
    }
}

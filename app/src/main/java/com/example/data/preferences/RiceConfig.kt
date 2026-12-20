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
    CRAB_MASCOT("crab_mascot", "Claude Crab", "Animated scuttle, blink & code claws", "Mascot"),
    LAKESIDE_ASCII("lakeside_ascii", "Lakeside ASCII", "Seasonal willow swing, lake & live code", "Scenic"),
    DONUT_3D("donut_3d", "3D ASCII Donut", "Spinning toroidal luminance shader", "ASCII"),
    ASCIIQUARIUM("asciiquarium", "Asciiquarium", "Swimming fish, seaweed & rising bubbles", "ASCII"),
    COZY_FIREPLACE("cozy_fireplace", "Cozy Fireplace", "Crackling terminal logs & embers", "ASCII"),
    BONSAI_GROW("bonsai_grow", "Bonsai Tree", "Growing zen cbonsai canopy", "ASCII"),
    NEON_PIPES("neon_pipes", "Neon Pipes", "Multi-colored box-drawing screensaver", "ASCII"),
    CYBER_RAIN("cyber_rain", "Cyber Rain", "Cascading katakana & hex glyph streams", "ASCII"),
    STARFIELD_WARP("starfield_warp", "Starfield Warp", "Hyperspace parallax starfield tunnel", "ASCII"),
    SOLAR_ORBIT("solar_orbit", "Solar Orbit", "Multi-body orbital mechanics in TTY", "ASCII"),
    COFFEE_STEAM("coffee_steam", "Espresso Steam", "Steaming terminal mug & aroma waves", "ASCII"),
    CAT_NAP("cat_nap", "Neko Cat Nap", "Purring ASCII cat & animated tail", "Mascot"),
    GALAXY_DNA("galaxy_dna", "DNA Double Helix", "Rotating base-pair terminal strand", "ASCII"),
    RADAR_SWEEP("radar_sweep", "Sonar Radar", "Spinning 360-degree radar sweep & blips", "ASCII"),
    ROCKET_LAUNCH("rocket_launch", "Rocket Ignition", "Launching ASCII shuttle & thrust plume", "ASCII"),
    OCEAN_WAVES("ocean_waves", "Ocean Waves", "Rolling sinusoidal surf & seafoam", "Scenic"),
    CAMPFIRE_NIGHT("campfire_night", "Midnight Camp", "Pine silhouettes, stars & campfire glow", "Scenic"),
    SNOW_GLOBE("snow_globe", "Alpine Snowglobe", "Drifting winter flakes over twin peaks", "Scenic"),
    LIGHTNING_STORM("lightning_storm", "Thunder Nimbus", "Storm clouds with periodic lightning flashes", "Scenic"),
    VU_SPECTRUM("vu_spectrum", "CAVA Spectrum", "28-band animated block audio visualizer", "Metrics"),
    HEARTBEAT_ECG("heartbeat_ecg", "Heartbeat ECG", "Live medical pulse waveform monitor", "Metrics"),
    DIGITAL_SAKURA("digital_sakura", "Kyoto Sakura", "Drifting spring cherry blossom petals", "Scenic"),
    BLACK_HOLE("black_hole", "Black Hole", "Spinning accretion disk & event horizon", "ASCII"),
    NYAN_PULSE("nyan_pulse", "Nyan Terminal", "Bouncing ASCII pop-tart trail", "Mascot"),
    LIVE_CODE("live_code", "Live Code Stream", "Typewriter syntax-highlighted buffer", "Code"),
    ARCH_FETCH("arch_fetch", "ArchFetch Info", "Neofetch ASCII crest & runtime telemetry", "System"),
    MATRIX_RAIN("matrix_rain", "Matrix Glyphs", "Cascading terminal hex & katakana rain", "Ambient"),
    SSE_PULSE("sse_pulse", "SSE Packet Pulse", "Live token heartbeat & stream wave", "Network"),
    TOKEN_SPARKLINE("token_sparkline", "Token Sparkline", "Throughput curve & ms latency readout", "Metrics"),
    GIT_HEATMAP("git_heatmap", "Git Heatmap", "Pulsing 7x16 commit activity matrix", "Code"),
    CRT_OSCILLOSCOPE("crt_oscilloscope", "CRT Oscilloscope", "Dual-sine vector terminal waveform", "Ambient"),
    PROVIDER_MATRIX("provider_matrix", "Provider Matrix", "Cycling LEDs across free repo providers", "Network"),
    POMODORO_RING("pomodoro_ring", "Focus Timer", "Interactive 25m coding sprint ring", "Utility"),
    HEX_CLOCK("hex_clock", "Hex Uptime Clock", "Live ISO clock + hex session counter", "System"),
    ASCII_BANNER("ascii_banner", "TTY Prompt", "Minimal ~/free-claude-code shell banner", "System"),
    MANDELBROT_ZOOM("mandelbrot_zoom", "Mandelbrot Zoom", "Deep fractal zoom into Seahorse Valley (112×42)", "Ultra ASCII"),
    JULIA_NEBULA("julia_nebula", "Julia Nebula", "Morphing complex-plane filigree shader (112×42)", "Ultra ASCII"),
    METABALL_PLASMA("metaball_plasma", "Liquid Metaballs", "6-body implicit chrome blobs (112×42)", "Ultra ASCII"),
    CYBER_TUNNEL("cyber_tunnel", "Hyper Tunnel", "3D rotating neon warp corridor (112×42)", "Ultra ASCII"),
    VORONOI_CRYSTAL("voronoi_crystal", "Voronoi Caustics", "Shimmering cellular prism lattice (112×42)", "Ultra ASCII"),
    LORENZ_ATTRACTOR("lorenz_attractor", "Lorenz Chaos", "3D z-buffered chaotic butterfly orbit (112×42)", "Ultra ASCII"),
    LISSAJOUS_KNOT("lissajous_knot", "Torus Knot 3D", "Rotating tubular (3,5) ribbon knot (112×42)", "Ultra ASCII"),
    RAYMARCH_SPHERE("raymarch_sphere", "Chronos Planet", "Raymarched ringed exoplanet & stars (112×42)", "Ultra ASCII"),
    FIRE_INFERNO("fire_inferno", "Plasma Inferno", "4-octave turbulent fire & embers (112×42)", "Ultra ASCII"),
    QUANTUM_WAVE("quantum_wave", "Quantum Waves", "3-source coherent interference hologram (112×42)", "Ultra ASCII"),
    SUPERNOVA_BURST("supernova_burst", "Supernova Core", "Expanding shockwaves & spiral ejecta (112×42)", "Ultra ASCII"),
    CYBER_CITY_SKYLINE("cyber_city_skyline", "Neo-Tokyo Rain", "Skyline, searchlights, rain & reflection (112×42)", "Ultra ASCII");

    companion object {
        fun fromId(id: String): RiceWidgetId = entries.firstOrNull { it.id == id } ?: CRAB_MASCOT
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
    val activeWidgetId: String = RiceWidgetId.CRAB_MASCOT.id,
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
    val activeWidgetId: String = RiceWidgetId.CRAB_MASCOT.id,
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
                fontScale = dto.fontScale.coerceIn(0.85f, 1.25f),
                cornerRadiusDp = dto.cornerRadiusDp.coerceIn(0f, 22f),
                borderWidthDp = dto.borderWidthDp.coerceIn(0f, 2.5f),
                densityId = dto.densityId,
                messageStyleId = dto.messageStyleId,
                navStyleId = dto.navStyleId,
                showWaybarPing = dto.showWaybarPing,
                showWaybarModel = dto.showWaybarModel,
                showWaybarTokens = dto.showWaybarTokens,
                showWaybarBranch = dto.showWaybarBranch
            )
        }

        fun sanitizeHex(candidate: String, fallback: String): String {
            val cleaned = candidate.trim().let { if (it.startsWith("#")) it else "#$it" }
            return if (Regex("^#[0-9A-Fa-f]{6}$").matches(cleaned)) cleaned.uppercase() else fallback
        }
    }
}

fun parseHexColor(hex: String, fallback: Color = Color(0xFF89B4FA)): Color {
    return try {
        val cleaned = hex.removePrefix("#")
        Color(("FF$cleaned").toLong(16))
    } catch (_: Exception) {
        fallback
    }
}

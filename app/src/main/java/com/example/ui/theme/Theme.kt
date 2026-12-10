package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.preferences.MessageStyle
import com.example.data.preferences.NavDockStyle
import com.example.data.preferences.RiceConfig
import com.example.data.preferences.RiceDensity
import com.example.data.preferences.RiceFontOption
import com.example.data.preferences.parseHexColor

val SpaceGroteskFontFamily = FontFamily(Font(R.font.space_grotesk, FontWeight.Normal))
val InterFontFamily = FontFamily(Font(R.font.inter, FontWeight.Normal))
val JetBrainsMonoFontFamily = FontFamily(Font(R.font.jetbrains_mono, FontWeight.Normal))
val IbmPlexMonoFontFamily = FontFamily(Font(R.font.ibm_plex_mono, FontWeight.Normal))

fun RiceFontOption.toFontFamily(): FontFamily = when (this) {
    RiceFontOption.SPACE_GROTESK -> SpaceGroteskFontFamily
    RiceFontOption.INTER -> InterFontFamily
    RiceFontOption.JETBRAINS_MONO -> JetBrainsMonoFontFamily
    RiceFontOption.IBM_PLEX_MONO -> IbmPlexMonoFontFamily
}

@Immutable
data class RiceTokens(
    val background: Color,
    val surface: Color,
    val surfaceAlt: Color,
    val accent: Color,
    val secondaryAccent: Color,
    val border: Color,
    val textPrimary: Color,
    val textMuted: Color,
    val statusGreen: Color,
    val statusRed: Color,
    val statusAmber: Color,
    val isLightMode: Boolean,
    val uiFont: FontFamily,
    val codeFont: FontFamily,
    val fontScale: Float,
    val cornerRadius: Dp,
    val borderWidth: Dp,
    val density: RiceDensity,
    val messageStyle: MessageStyle,
    val navStyle: NavDockStyle,
    val config: RiceConfig
) {
    val cardPadding: Dp get() = (14f * density.paddingMultiplier).dp
    val sectionGap: Dp get() = (10f * density.paddingMultiplier).dp
}

val LocalRiceTokens = staticCompositionLocalOf {
    RiceTokens(
        background = Color(0xFF11111B),
        surface = Color(0xFF181825),
        surfaceAlt = Color(0xFF1E1E2E),
        accent = Color(0xFF89B4FA),
        secondaryAccent = Color(0xFFFAB387),
        border = Color(0xFF313244),
        textPrimary = Color(0xFFCDD6F4),
        textMuted = Color(0xFF9399B2),
        statusGreen = Color(0xFFA6E3A1),
        statusRed = Color(0xFFF38BA8),
        statusAmber = Color(0xFFF9E2AF),
        isLightMode = false,
        uiFont = SpaceGroteskFontFamily,
        codeFont = JetBrainsMonoFontFamily,
        fontScale = 1.0f,
        cornerRadius = 10.dp,
        borderWidth = 1.dp,
        density = RiceDensity.BALANCED,
        messageStyle = MessageStyle.TILED_TERMINAL,
        navStyle = NavDockStyle.FLOATING_DOCK,
        config = RiceConfig()
    )
}

@Composable
fun ArchCodeTheme(
    riceConfig: RiceConfig = RiceConfig(),
    content: @Composable () -> Unit
) {
    val bg = parseHexColor(riceConfig.backgroundHex, Color(0xFF11111B))
    val surface = parseHexColor(riceConfig.surfaceHex, Color(0xFF181825))
    val surfaceAlt = parseHexColor(riceConfig.surfaceAltHex, Color(0xFF1E1E2E))
    val accent = parseHexColor(riceConfig.accentHex, Color(0xFF89B4FA))
    val secondaryAccent = parseHexColor(riceConfig.secondaryAccentHex, Color(0xFFFAB387))
    val border = parseHexColor(riceConfig.borderHex, Color(0xFF313244))
    val textPrimary = parseHexColor(riceConfig.textPrimaryHex, Color(0xFFCDD6F4))
    val textMuted = parseHexColor(riceConfig.textMutedHex, Color(0xFF9399B2))

    val statusGreen = if (riceConfig.isLightMode) Color(0xFF2E7D32) else Color(0xFFA6E3A1)
    val statusRed = if (riceConfig.isLightMode) Color(0xFFC62828) else Color(0xFFF38BA8)
    val statusAmber = if (riceConfig.isLightMode) Color(0xFFB26A00) else Color(0xFFF9E2AF)

    val uiFont = RiceFontOption.fromId(riceConfig.uiFontId).toFontFamily()
    val codeFont = RiceFontOption.fromId(riceConfig.codeFontId).toFontFamily()
    val scale = riceConfig.fontScale.coerceIn(0.85f, 1.25f)
    val radius = riceConfig.cornerRadiusDp.dp

    val tokens = RiceTokens(
        background = bg,
        surface = surface,
        surfaceAlt = surfaceAlt,
        accent = accent,
        secondaryAccent = secondaryAccent,
        border = border,
        textPrimary = textPrimary,
        textMuted = textMuted,
        statusGreen = statusGreen,
        statusRed = statusRed,
        statusAmber = statusAmber,
        isLightMode = riceConfig.isLightMode,
        uiFont = uiFont,
        codeFont = codeFont,
        fontScale = scale,
        cornerRadius = radius,
        borderWidth = riceConfig.borderWidthDp.dp,
        density = RiceDensity.fromId(riceConfig.densityId),
        messageStyle = MessageStyle.fromId(riceConfig.messageStyleId),
        navStyle = NavDockStyle.fromId(riceConfig.navStyleId),
        config = riceConfig
    )

    val colorScheme = if (riceConfig.isLightMode) {
        lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            secondary = secondaryAccent,
            onSecondary = Color.White,
            background = bg,
            onBackground = textPrimary,
            surface = surface,
            onSurface = textPrimary,
            surfaceVariant = surfaceAlt,
            onSurfaceVariant = textMuted,
            outline = border,
            error = statusRed
        )
    } else {
        darkColorScheme(
            primary = accent,
            onPrimary = bg,
            secondary = secondaryAccent,
            onSecondary = bg,
            background = bg,
            onBackground = textPrimary,
            surface = surface,
            onSurface = textPrimary,
            surfaceVariant = surfaceAlt,
            onSurfaceVariant = textMuted,
            outline = border,
            error = statusRed
        )
    }

    val typography = Typography(
        headlineMedium = TextStyle(
            fontFamily = uiFont,
            fontWeight = FontWeight.Bold,
            fontSize = (22f * scale).sp,
            lineHeight = (28f * scale).sp
        ),
        titleLarge = TextStyle(
            fontFamily = uiFont,
            fontWeight = FontWeight.SemiBold,
            fontSize = (18f * scale).sp,
            lineHeight = (24f * scale).sp
        ),
        titleMedium = TextStyle(
            fontFamily = uiFont,
            fontWeight = FontWeight.SemiBold,
            fontSize = (15f * scale).sp,
            lineHeight = (20f * scale).sp
        ),
        bodyLarge = TextStyle(
            fontFamily = uiFont,
            fontWeight = FontWeight.Normal,
            fontSize = (15f * scale).sp,
            lineHeight = (22f * scale).sp
        ),
        bodyMedium = TextStyle(
            fontFamily = uiFont,
            fontWeight = FontWeight.Normal,
            fontSize = (13.5f * scale).sp,
            lineHeight = (19f * scale).sp
        ),
        labelMedium = TextStyle(
            fontFamily = codeFont,
            fontWeight = FontWeight.Medium,
            fontSize = (11.5f * scale).sp,
            lineHeight = (16f * scale).sp
        ),
        labelSmall = TextStyle(
            fontFamily = codeFont,
            fontWeight = FontWeight.Normal,
            fontSize = (10.5f * scale).sp,
            lineHeight = (14f * scale).sp
        )
    )

    val shapes = Shapes(
        extraSmall = RoundedCornerShape((radius.value * 0.5f).dp),
        small = RoundedCornerShape((radius.value * 0.75f).dp),
        medium = RoundedCornerShape(radius),
        large = RoundedCornerShape((radius.value * 1.3f).dp)
    )

    CompositionLocalProvider(LocalRiceTokens provides tokens) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            shapes = shapes,
            content = content
        )
    }
}

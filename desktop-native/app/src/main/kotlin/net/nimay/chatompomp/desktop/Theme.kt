package net.nimay.chatompomp.desktop

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp

/**
 * One designed palette. Every colour in the app comes from here, which keeps the
 * light and dark variants of all presets consistent.
 *
 * Identical to android-native/Theme.kt so the two clients look like the same app.
 */
data class ThemeSpec(
    val id: String,
    val name: String,
    val dark: Boolean,
    val background: Color,
    val surface: Color,
    val raised: Color,
    val ink: Color,
    val muted: Color,
    val border: Color,
    val brand: Color,
    val wash: Color,
) {
    /** Sidebar tone: the app background darkened for dark themes and barely tinted for light ones. */
    val sidebar: Color get() = if (dark) lerp(background, Color.Black, 0.35f) else lerp(background, Color.Black, 0.05f)
}

private fun c(value: Long) = Color(0xFF000000L or value)

val themes: List<ThemeSpec> = listOf(
    // --- Real product palettes -------------------------------------------------
    ThemeSpec(
        id = "chatgpt", name = "ChatGPT", dark = true,
        background = c(0x212121), surface = c(0x2F2F2F), raised = c(0x383838),
        ink = c(0xECECEC), muted = c(0xA0A0A0), border = c(0x3F3F3F),
        brand = c(0xFFFFFF), wash = c(0x2A2A2A),
    ),
    ThemeSpec(
        id = "claude", name = "Claude", dark = true,
        background = c(0x1F1E1D), surface = c(0x262624), raised = c(0x30302E),
        ink = c(0xF0EEE6), muted = c(0xB8B4A8), border = c(0x3E3C38),
        brand = c(0xD97757), wash = c(0x33322E),
    ),
    ThemeSpec(
        id = "deepseek", name = "DeepSeek", dark = true,
        background = c(0x191A1C), surface = c(0x212327), raised = c(0x2A2D33),
        ink = c(0xECEEF5), muted = c(0xA6ACBC), border = c(0x353A46),
        brand = c(0x4D6BFE), wash = c(0x232A44),
    ),
    ThemeSpec(
        id = "qwen", name = "Qwen", dark = true,
        background = c(0x181818), surface = c(0x222222), raised = c(0x2C2C2C),
        ink = c(0xE6E6E6), muted = c(0xA8A8A8), border = c(0x383838),
        brand = c(0xBD93F9), wash = c(0x2B2340),
    ),
    // --- Nimay OMP: the house palette ------------------------------------------
    ThemeSpec(
        id = "nimay", name = "Nimay OMP", dark = true,
        background = c(0x0A1020), surface = c(0x101A2E), raised = c(0x17233D),
        ink = c(0xE8EEFB), muted = c(0x9FB0CC), border = c(0x22304C),
        brand = c(0x4D8DFF), wash = c(0x16233E),
    ),
    ThemeSpec(
        id = "graphite", name = "Grafitt", dark = true,
        background = c(0x17181C), surface = c(0x202227), raised = c(0x2A2D33),
        ink = c(0xF1F2F5), muted = c(0xB3B8C3), border = c(0x383C45),
        brand = c(0xC8CDE0), wash = c(0x343947),
    ),
    ThemeSpec(
        id = "forest", name = "Dyp skog", dark = true,
        background = c(0x101B17), surface = c(0x17251F), raised = c(0x20362B),
        ink = c(0xEAF5EE), muted = c(0xA9C0B2), border = c(0x2E4A3D),
        brand = c(0x6FD3A0), wash = c(0x1C3329),
    ),
    ThemeSpec(
        id = "amethyst", name = "Ametyst", dark = true,
        background = c(0x1D1726), surface = c(0x292035), raised = c(0x392C48),
        ink = c(0xF5EEFB), muted = c(0xCAB7D8), border = c(0x4B395C),
        brand = c(0xE1B9FA), wash = c(0x49345E),
    ),
    ThemeSpec(
        id = "bluehour", name = "Blåtime", dark = true,
        background = c(0x151922), surface = c(0x202633), raised = c(0x292F3D),
        ink = c(0xE9EDF4), muted = c(0xAAB4C5), border = c(0x384253),
        brand = c(0x8FA9E6), wash = c(0x303E58),
    ),
    // --- Light themes ------------------------------------------------------------
    ThemeSpec(
        id = "paper", name = "Papir", dark = false,
        background = c(0xFAF9F5), surface = c(0xFFFFFF), raised = c(0xF0EDE6),
        ink = c(0x282622), muted = c(0x615B54), border = c(0xDED9D0),
        brand = c(0x8A5A44), wash = c(0xF2E1D6),
    ),
    ThemeSpec(
        id = "frost", name = "Frost", dark = false,
        background = c(0xF0F4FA), surface = c(0xFFFFFF), raised = c(0xE3EBF7),
        ink = c(0x202C40), muted = c(0x4F5F75), border = c(0xCFDBEA),
        brand = c(0x345383), wash = c(0xDAE7FA),
    ),
    ThemeSpec(
        id = "claude-light", name = "Claude lys", dark = false,
        background = c(0xFBF3E8), surface = c(0xFFFDF8), raised = c(0xF1E4D4),
        ink = c(0x352A26), muted = c(0x6E574A), border = c(0xE3D2C2),
        brand = c(0xB85C3C), wash = c(0xF5DFD3),
    ),
)

fun themeById(id: String): ThemeSpec = themes.firstOrNull { it.id == id } ?: themes.first()

/** The active palette, so shared chrome (tool bars, cards) reads the same colours as the shell. */
val LocalThemeSpec = androidx.compose.runtime.staticCompositionLocalOf<ThemeSpec> { themes.first() }

@Composable
fun ChatOmpTheme(spec: ThemeSpec, content: @Composable () -> Unit) {
    val colors = if (spec.dark) {
        darkColorScheme(
            primary = spec.brand,
            onPrimary = spec.background,
            background = spec.background,
            onBackground = spec.ink,
            surface = spec.surface,
            onSurface = spec.ink,
            surfaceVariant = spec.raised,
            onSurfaceVariant = spec.muted,
            outline = spec.border,
            error = Color(0xFFFF7B72),
            primaryContainer = spec.wash,
            onPrimaryContainer = spec.ink,
        )
    } else {
        lightColorScheme(
            primary = spec.brand,
            onPrimary = Color.White,
            background = spec.background,
            onBackground = spec.ink,
            surface = spec.surface,
            onSurface = spec.ink,
            surfaceVariant = spec.raised,
            onSurfaceVariant = spec.muted,
            outline = spec.border,
            error = Color(0xFFB3261E),
            primaryContainer = spec.wash,
            onPrimaryContainer = spec.ink,
        )
    }
    MaterialTheme(colorScheme = colors, typography = appTypography(), shapes = appShapes) {
        // MaterialTheme does not provide a content colour, and plain Text outside
        // a Surface would fall back to black. Every screen here is a plain Column,
        // so the ink colour has to come from the theme itself.
        CompositionLocalProvider(
            LocalContentColor provides spec.ink,
            LocalThemeSpec provides spec,
            content = content,
        )
    }
}

/** The shell's radius scale, so Material fields, buttons and cards sit in the same rhythm. */
private val appShapes = androidx.compose.material3.Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(7.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(9.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
)
/** Material defaults plus the bundled Inter family, so plain Text() also uses it. */
@androidx.compose.runtime.Composable
private fun appTypography(): androidx.compose.material3.Typography {
    val base = androidx.compose.material3.Typography()
    return androidx.compose.material3.Typography(
        displayLarge = base.displayLarge.copy(fontFamily = AppFont),
        displayMedium = base.displayMedium.copy(fontFamily = AppFont),
        displaySmall = base.displaySmall.copy(fontFamily = AppFont),
        headlineLarge = base.headlineLarge.copy(fontFamily = AppFont),
        headlineMedium = base.headlineMedium.copy(fontFamily = AppFont),
        headlineSmall = base.headlineSmall.copy(fontFamily = AppFont),
        titleLarge = base.titleLarge.copy(fontFamily = AppFont),
        titleMedium = base.titleMedium.copy(fontFamily = AppFont),
        titleSmall = base.titleSmall.copy(fontFamily = AppFont),
        bodyLarge = base.bodyLarge.copy(fontFamily = AppFont),
        bodyMedium = base.bodyMedium.copy(fontFamily = AppFont),
        bodySmall = base.bodySmall.copy(fontFamily = AppFont),
        labelLarge = base.labelLarge.copy(fontFamily = AppFont),
        labelMedium = base.labelMedium.copy(fontFamily = AppFont),
        labelSmall = base.labelSmall.copy(fontFamily = AppFont),
    )
}

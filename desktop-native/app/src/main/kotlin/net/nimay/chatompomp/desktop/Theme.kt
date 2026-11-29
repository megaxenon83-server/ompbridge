package net.nimay.chatompomp.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * One canonical palette table shared by the Desktop and Android clients.
 * Generated from design/themes.json - do not edit by hand.
 *
 * Product palettes are sampled from the real products (CSS variables where the
 * product exposes them, otherwise computed styles and pixels):
 *   ChatGPT    chatgpt.com          body #000000 / #FCFCFC, composer #303030, accent #3566F0
 *   Claude     Claude Desktop app   page #191919, sidebar #1F1F1F, composer #303030, coral #D97757
 *   Claude Code code.claude.com     accent hsl(15 55.6% 52.4%) = #C96442, text #FAF9F5 / #141413
 *   DeepSeek   chat.deepseek.com    page #151517 / #FFFFFF, brand #5686FE / #3964FE
 *   Qwen       qwen.ai              tokens: container-secondary #1D1D1F, brand #0A28F0 / #082DFF
 *   Nimay OMP                       house palette: blue #4D8DFF on near-black blue-grey
 */
data class ThemeSpec(
    val id: String,
    val name: String,
    val dark: Boolean,
    val background: Color,
    val sidebar: Color,
    val surface: Color,
    val raised: Color,
    val ink: Color,
    val muted: Color,
    val border: Color,
    val brand: Color,
    val onBrand: Color,
    val wash: Color,
    val danger: Color,
    val warn: Color,
    val add: Color,
    val del: Color,
)

private fun c(value: Long) = Color(0xFF000000L or value)

val themes: List<ThemeSpec> = listOf(
    ThemeSpec(
        id = "nimay", name = "Nimay OMP", dark = true,
        background = c(0x0B0F14), sidebar = c(0x0E131A), surface = c(0x11161D), raised = c(0x171E27),
        ink = c(0xE7EDF5), muted = c(0x8FA0B4), border = c(0x222B36), brand = c(0x4D8DFF), onBrand = c(0xFFFFFF),
        wash = c(0x14233A), danger = c(0xFF6B6B), warn = c(0xF2B22D), add = c(0x3FB68B), del = c(0xE5484D),
    ),
    ThemeSpec(
        id = "nimay-light", name = "Nimay lys", dark = false,
        background = c(0xF4F7FB), sidebar = c(0xFFFFFF), surface = c(0xFFFFFF), raised = c(0xEAEFF6),
        ink = c(0x131A22), muted = c(0x5B6B7D), border = c(0xD9E2EC), brand = c(0x2F6BF0), onBrand = c(0xFFFFFF),
        wash = c(0xE8F0FF), danger = c(0xB3261E), warn = c(0x8A5A00), add = c(0x1B7F4B), del = c(0xB3261E),
    ),
    ThemeSpec(
        id = "chatgpt", name = "ChatGPT", dark = true,
        background = c(0x000000), sidebar = c(0x000000), surface = c(0x0A0A0A), raised = c(0x303030),
        ink = c(0xFFFFFF), muted = c(0x9B9B9B), border = c(0x262626), brand = c(0x3566F0), onBrand = c(0xFFFFFF),
        wash = c(0x1A1A1A), danger = c(0xFF6B6B), warn = c(0xF2B22D), add = c(0x3FB68B), del = c(0xE5484D),
    ),
    ThemeSpec(
        id = "chatgpt-light", name = "ChatGPT lys", dark = false,
        background = c(0xFCFCFC), sidebar = c(0xFCFCFC), surface = c(0xFFFFFF), raised = c(0xFFFFFF),
        ink = c(0x0D0D0D), muted = c(0x666666), border = c(0xE5E5E5), brand = c(0x3566F0), onBrand = c(0xFFFFFF),
        wash = c(0xF0F0F0), danger = c(0xB3261E), warn = c(0x8A5A00), add = c(0x1B7F4B), del = c(0xB3261E),
    ),
    ThemeSpec(
        id = "claude", name = "Claude", dark = true,
        background = c(0x191919), sidebar = c(0x1F1F1F), surface = c(0x1F1F1F), raised = c(0x303030),
        ink = c(0xEDEDED), muted = c(0x919191), border = c(0x2E2E2E), brand = c(0xD97757), onBrand = c(0xFFFFFF),
        wash = c(0x242424), danger = c(0xFF6B6B), warn = c(0xF2B22D), add = c(0x3FB68B), del = c(0xE5484D),
    ),
    ThemeSpec(
        id = "claude-light", name = "Claude lys", dark = false,
        background = c(0xF9F9F9), sidebar = c(0xFFFFFF), surface = c(0xFFFFFF), raised = c(0xF2F2F2),
        ink = c(0x141413), muted = c(0x666666), border = c(0xE8E8E8), brand = c(0xD97757), onBrand = c(0xFFFFFF),
        wash = c(0xF3EFEA), danger = c(0xB3261E), warn = c(0x8A5A00), add = c(0x1B7F4B), del = c(0xB3261E),
    ),
    ThemeSpec(
        id = "claude-code", name = "Claude Code", dark = true,
        background = c(0x0E0E0E), sidebar = c(0x0B0C0E), surface = c(0x191919), raised = c(0x30302E),
        ink = c(0xFAF9F5), muted = c(0x9C9A92), border = c(0x252525), brand = c(0xC96442), onBrand = c(0xFFFFFF),
        wash = c(0x1E1E1E), danger = c(0xFF6B6B), warn = c(0xF2B22D), add = c(0x3FB68B), del = c(0xE5484D),
    ),
    ThemeSpec(
        id = "claude-code-light", name = "Claude Code lys", dark = false,
        background = c(0xFFFFFF), sidebar = c(0xFAF9F5), surface = c(0xFAF9F5), raised = c(0xF0EEE8),
        ink = c(0x141413), muted = c(0x6E6C66), border = c(0xECEAE4), brand = c(0xC96442), onBrand = c(0xFFFFFF),
        wash = c(0xF5F3EE), danger = c(0xB3261E), warn = c(0x8A5A00), add = c(0x1B7F4B), del = c(0xB3261E),
    ),
    ThemeSpec(
        id = "deepseek", name = "DeepSeek", dark = true,
        background = c(0x151517), sidebar = c(0x17171A), surface = c(0x1B1B1C), raised = c(0x232326),
        ink = c(0xF9FAFB), muted = c(0xA0A3AC), border = c(0x2E2E33), brand = c(0x5686FE), onBrand = c(0xFFFFFF),
        wash = c(0x1E2130), danger = c(0xFF6B6B), warn = c(0xF2B22D), add = c(0x3FB68B), del = c(0xE5484D),
    ),
    ThemeSpec(
        id = "deepseek-light", name = "DeepSeek lys", dark = false,
        background = c(0xFFFFFF), sidebar = c(0xF9FAFB), surface = c(0xF9FAFB), raised = c(0xF2F4F7),
        ink = c(0x0F1115), muted = c(0x6B7280), border = c(0xE5E7EB), brand = c(0x3964FE), onBrand = c(0xFFFFFF),
        wash = c(0xEEF2FF), danger = c(0xB3261E), warn = c(0x8A5A00), add = c(0x1B7F4B), del = c(0xB3261E),
    ),
    ThemeSpec(
        id = "qwen", name = "Qwen", dark = true,
        background = c(0x000000), sidebar = c(0x111112), surface = c(0x1D1D1F), raised = c(0x2E2E33),
        ink = c(0xF7F8FC), muted = c(0xA9AAB4), border = c(0x37373D), brand = c(0x0A28F0), onBrand = c(0xF7F8FC),
        wash = c(0x1A1B22), danger = c(0xFF6B6B), warn = c(0xF2B22D), add = c(0x3FB68B), del = c(0xE5484D),
    ),
    ThemeSpec(
        id = "qwen-light", name = "Qwen lys", dark = false,
        background = c(0xF7F8FC), sidebar = c(0xFFFFFF), surface = c(0xFFFFFF), raised = c(0xEEF0F7),
        ink = c(0x1D1D1F), muted = c(0x5E5E66), border = c(0xE3E5EE), brand = c(0x082DFF), onBrand = c(0xF7F8FC),
        wash = c(0xEDF0FB), danger = c(0xB3261E), warn = c(0x8A5A00), add = c(0x1B7F4B), del = c(0xB3261E),
    ),
    ThemeSpec(
        id = "graphite", name = "Grafitt", dark = true,
        background = c(0x17181C), sidebar = c(0x121316), surface = c(0x202227), raised = c(0x2A2D33),
        ink = c(0xF1F2F5), muted = c(0xB3B8C3), border = c(0x383C45), brand = c(0xC8CDE0), onBrand = c(0x17181C),
        wash = c(0x343947), danger = c(0xFF6B6B), warn = c(0xF2B22D), add = c(0x3FB68B), del = c(0xE5484D),
    ),
    ThemeSpec(
        id = "forest", name = "Dyp skog", dark = true,
        background = c(0x101B17), sidebar = c(0x0C1512), surface = c(0x17251F), raised = c(0x20362B),
        ink = c(0xEAF5EE), muted = c(0xA9C0B2), border = c(0x2E4A3D), brand = c(0x6FD3A0), onBrand = c(0x0B1410),
        wash = c(0x1C3329), danger = c(0xFF6B6B), warn = c(0xF2B22D), add = c(0x3FB68B), del = c(0xE5484D),
    ),
    ThemeSpec(
        id = "amethyst", name = "Ametyst", dark = true,
        background = c(0x1D1726), sidebar = c(0x171220), surface = c(0x292035), raised = c(0x392C48),
        ink = c(0xF5EEFB), muted = c(0xCAB7D8), border = c(0x4B395C), brand = c(0xE1B9FA), onBrand = c(0x1D1726),
        wash = c(0x49345E), danger = c(0xFF6B6B), warn = c(0xF2B22D), add = c(0x3FB68B), del = c(0xE5484D),
    ),
    ThemeSpec(
        id = "bluehour", name = "Blåtime", dark = true,
        background = c(0x151922), sidebar = c(0x10131A), surface = c(0x202633), raised = c(0x292F3D),
        ink = c(0xE9EDF4), muted = c(0xAAB4C5), border = c(0x384253), brand = c(0x8FA9E6), onBrand = c(0x151922),
        wash = c(0x303E58), danger = c(0xFF6B6B), warn = c(0xF2B22D), add = c(0x3FB68B), del = c(0xE5484D),
    ),
    ThemeSpec(
        id = "paper", name = "Papir", dark = false,
        background = c(0xFAF9F5), sidebar = c(0xFFFFFF), surface = c(0xFFFFFF), raised = c(0xF0EDE6),
        ink = c(0x282622), muted = c(0x615B54), border = c(0xDED9D0), brand = c(0x8A5A44), onBrand = c(0xFFFFFF),
        wash = c(0xF2E1D6), danger = c(0xB3261E), warn = c(0x8A5A00), add = c(0x1B7F4B), del = c(0xB3261E),
    ),
    ThemeSpec(
        id = "frost", name = "Frost", dark = false,
        background = c(0xF0F4FA), sidebar = c(0xFFFFFF), surface = c(0xFFFFFF), raised = c(0xE3EBF7),
        ink = c(0x202C40), muted = c(0x4F5F75), border = c(0xCFDBEA), brand = c(0x345383), onBrand = c(0xFFFFFF),
        wash = c(0xDAE7FA), danger = c(0xB3261E), warn = c(0x8A5A00), add = c(0x1B7F4B), del = c(0xB3261E),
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
            onPrimary = spec.onBrand,
            background = spec.background,
            onBackground = spec.ink,
            surface = spec.surface,
            onSurface = spec.ink,
            surfaceVariant = spec.raised,
            onSurfaceVariant = spec.muted,
            outline = spec.border,
            error = spec.danger,
            primaryContainer = spec.wash,
            onPrimaryContainer = spec.ink,
        )
    } else {
        lightColorScheme(
            primary = spec.brand,
            onPrimary = spec.onBrand,
            background = spec.background,
            onBackground = spec.ink,
            surface = spec.surface,
            onSurface = spec.ink,
            surfaceVariant = spec.raised,
            onSurfaceVariant = spec.muted,
            outline = spec.border,
            error = spec.danger,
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

package net.nexus.vless.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import net.nexus.vless.model.AppSettings

data class NexusPalette(
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val buttonIdle: Color,
    val navBackground: Color
)

@Composable
fun rememberNexusPalette(settings: AppSettings): NexusPalette {
    val accent = settings.themePreset.accent
    return when {
        settings.lightTheme -> NexusPalette(
            background = Color(0xFFF3F4F6),
            surface = Color(0xFFFFFFFF),
            surfaceElevated = Color(0xFFE5E7EB),
            textPrimary = Color(0xFF111827),
            textSecondary = Color(0xFF6B7280),
            accent = accent,
            buttonIdle = Color(0xFFE5E7EB),
            navBackground = Color(0xF0FFFFFF)
        )
        settings.amoledMode -> NexusPalette(
            background = Color(0xFF000000),
            surface = Color(0xFF121212),
            surfaceElevated = Color(0xFF1C1C1E),
            textPrimary = Color(0xFFFFFFFF),
            textSecondary = Color(0xFF8E8E93),
            accent = accent,
            buttonIdle = Color(0xFF1E1E1E),
            navBackground = Color(0xEB161618)
        )
        else -> NexusPalette(
            background = Color(0xFF121212),
            surface = Color(0xFF1E1E1E),
            surfaceElevated = Color(0xFF2A2A2D),
            textPrimary = Color(0xFFFFFFFF),
            textSecondary = Color(0xFF8E8E93),
            accent = accent,
            buttonIdle = Color(0xFF262626),
            navBackground = Color(0xEB1E1E1E)
        )
    }
}

@Composable
fun NexusTheme(
    settings: AppSettings,
    content: @Composable () -> Unit
) {
    val palette = rememberNexusPalette(settings)
    val scheme = if (settings.lightTheme) {
        lightColorScheme(
            primary = palette.accent,
            background = palette.background,
            surface = palette.surface
        )
    } else {
        darkColorScheme(
            primary = palette.accent,
            background = palette.background,
            surface = palette.surface
        )
    }
    MaterialTheme(
        colorScheme = scheme,
        content = content
    )
}

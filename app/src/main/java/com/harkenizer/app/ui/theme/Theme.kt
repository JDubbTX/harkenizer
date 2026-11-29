package com.harkenizer.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.harkenizer.app.data.ColorTheme
import com.harkenizer.app.data.ThemeMode

val BgDark = Color(0xFF0B0F17)
val SurfaceDark = Color(0xFF131926)
val SurfaceElevated = Color(0xFF1B2436)
val CyanAccent = Color(0xFF67E8F9)
val IndigoAccent = Color(0xFF818CF8)
val EmeraldAccent = Color(0xFF34D399)
val AmberAccent = Color(0xFFF59E0B)
val RoseAccent = Color(0xFFE11D48)
val TextPrimary = Color(0xFFF1F5F9)
val TextSecondary = Color(0xFF94A3B8)

// 1. Cosmic Cyan (Default)
private val CosmicCyanDark = darkColorScheme(
    primary = CyanAccent,
    onPrimary = Color(0xFF042F38),
    primaryContainer = Color(0xFF164E63),
    onPrimaryContainer = Color(0xFFCFFAFE),
    secondary = IndigoAccent,
    onSecondary = Color(0xFF1E1B4B),
    secondaryContainer = Color(0xFF312E81),
    onSecondaryContainer = Color(0xFFE0E7FF),
    tertiary = EmeraldAccent,
    background = BgDark,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceElevated,
    onSurfaceVariant = TextSecondary,
    error = Color(0xFFFB7185),
    onError = Color(0xFF4C0519)
)

private val CosmicCyanLight = lightColorScheme(
    primary = Color(0xFF0284C7),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF0C4A6E),
    secondary = Color(0xFF4F46E5),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0E7FF),
    onSecondaryContainer = Color(0xFF1E1B4B),
    tertiary = Color(0xFF059669),
    background = Color(0xFFF3F6FB),
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE7EEF6),
    onSurfaceVariant = Color(0xFF475569),
    error = Color(0xFFE11D48),
    onError = Color.White
)

// 2. Forest Emerald
private val ForestEmeraldDark = darkColorScheme(
    primary = Color(0xFF34D399),
    onPrimary = Color(0xFF022C22),
    primaryContainer = Color(0xFF065F46),
    onPrimaryContainer = Color(0xFFD1FAE5),
    secondary = Color(0xFF2DD4BF),
    onSecondary = Color(0xFF042F2E),
    secondaryContainer = Color(0xFF115E59),
    onSecondaryContainer = Color(0xFFCCFBF1),
    tertiary = Color(0xFFA3E635),
    background = Color(0xFF07120E),
    onBackground = Color(0xFFECFDF5),
    surface = Color(0xFF0F1F18),
    onSurface = Color(0xFFECFDF5),
    surfaceVariant = Color(0xFF172E24),
    onSurfaceVariant = Color(0xFF94B8A8),
    error = Color(0xFFFB7185),
    onError = Color(0xFF4C0519)
)

private val ForestEmeraldLight = lightColorScheme(
    primary = Color(0xFF059669),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD1FAE5),
    onPrimaryContainer = Color(0xFF064E3B),
    secondary = Color(0xFF0D9488),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCCFBF1),
    onSecondaryContainer = Color(0xFF134E4A),
    tertiary = Color(0xFF65A30D),
    background = Color(0xFFF2FBF7),
    onBackground = Color(0xFF0B221A),
    surface = Color.White,
    onSurface = Color(0xFF0B221A),
    surfaceVariant = Color(0xFFE3F2EB),
    onSurfaceVariant = Color(0xFF426356),
    error = Color(0xFFE11D48),
    onError = Color.White
)

// 3. Sunset Amber
private val SunsetAmberDark = darkColorScheme(
    primary = Color(0xFFFBBF24),
    onPrimary = Color(0xFF451A03),
    primaryContainer = Color(0xFF78350F),
    onPrimaryContainer = Color(0xFFFEF3C7),
    secondary = Color(0xFFFB923C),
    onSecondary = Color(0xFF431407),
    secondaryContainer = Color(0xFF7C2D12),
    onSecondaryContainer = Color(0xFFFFEDD5),
    tertiary = Color(0xFF34D399),
    background = Color(0xFF140F0A),
    onBackground = Color(0xFFFEF7ED),
    surface = Color(0xFF1F1710),
    onSurface = Color(0xFFFEF7ED),
    surfaceVariant = Color(0xFF2D2218),
    onSurfaceVariant = Color(0xFFC2A890),
    error = Color(0xFFFB7185),
    onError = Color(0xFF4C0519)
)

private val SunsetAmberLight = lightColorScheme(
    primary = Color(0xFFD97706),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFEF3C7),
    onPrimaryContainer = Color(0xFF78350F),
    secondary = Color(0xFFEA580C),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFEDD5),
    onSecondaryContainer = Color(0xFF7C2D12),
    tertiary = Color(0xFF059669),
    background = Color(0xFFFFFBF5),
    onBackground = Color(0xFF27170A),
    surface = Color.White,
    onSurface = Color(0xFF27170A),
    surfaceVariant = Color(0xFFF5EBDD),
    onSurfaceVariant = Color(0xFF6E5742),
    error = Color(0xFFE11D48),
    onError = Color.White
)

// 4. Royal Amethyst
private val RoyalAmethystDark = darkColorScheme(
    primary = Color(0xFFC084FC),
    onPrimary = Color(0xFF3B0764),
    primaryContainer = Color(0xFF581C87),
    onPrimaryContainer = Color(0xFFF3E8FF),
    secondary = Color(0xFFF472B6),
    onSecondary = Color(0xFF500724),
    secondaryContainer = Color(0xFF831843),
    onSecondaryContainer = Color(0xFFFCE7F3),
    tertiary = Color(0xFF38BDF8),
    background = Color(0xFF0F0A1A),
    onBackground = Color(0xFFF5F3FF),
    surface = Color(0xFF19122A),
    onSurface = Color(0xFFF5F3FF),
    surfaceVariant = Color(0xFF261C3D),
    onSurfaceVariant = Color(0xFFB3A4CC),
    error = Color(0xFFFB7185),
    onError = Color(0xFF4C0519)
)

private val RoyalAmethystLight = lightColorScheme(
    primary = Color(0xFF7C3AED),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEDE9FE),
    onPrimaryContainer = Color(0xFF4C1D95),
    secondary = Color(0xFFDB2777),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFCE7F3),
    onSecondaryContainer = Color(0xFF831843),
    tertiary = Color(0xFF0284C7),
    background = Color(0xFFF8F5FF),
    onBackground = Color(0xFF1E1035),
    surface = Color.White,
    onSurface = Color(0xFF1E1035),
    surfaceVariant = Color(0xFFECE6F8),
    onSurfaceVariant = Color(0xFF5D4C7A),
    error = Color(0xFFE11D48),
    onError = Color.White
)

// 5. Crimson Rose
private val CrimsonRoseDark = darkColorScheme(
    primary = Color(0xFFFB7185),
    onPrimary = Color(0xFF4C0519),
    primaryContainer = Color(0xFF881337),
    onPrimaryContainer = Color(0xFFFFE4E6),
    secondary = Color(0xFFFDBA74),
    onSecondary = Color(0xFF431407),
    secondaryContainer = Color(0xFF7C2D12),
    onSecondaryContainer = Color(0xFFFFEDD5),
    tertiary = Color(0xFF34D399),
    background = Color(0xFF160B0F),
    onBackground = Color(0xFFFFF1F2),
    surface = Color(0xFF221218),
    onSurface = Color(0xFFFFF1F2),
    surfaceVariant = Color(0xFF331B24),
    onSurfaceVariant = Color(0xFFC9A0AD),
    error = Color(0xFFFCA5A5),
    onError = Color(0xFF450A0A)
)

private val CrimsonRoseLight = lightColorScheme(
    primary = Color(0xFFE11D48),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE4E6),
    onPrimaryContainer = Color(0xFF881337),
    secondary = Color(0xFFEA580C),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFEDD5),
    onSecondaryContainer = Color(0xFF7C2D12),
    tertiary = Color(0xFF059669),
    background = Color(0xFFFFF5F6),
    onBackground = Color(0xFF2C0B14),
    surface = Color.White,
    onSurface = Color(0xFF2C0B14),
    surfaceVariant = Color(0xFFF7E5E8),
    onSurfaceVariant = Color(0xFF734853),
    error = Color(0xFFB91C1C),
    onError = Color.White
)

private fun colorSchemeFor(colorTheme: ColorTheme, isDark: Boolean): ColorScheme {
    return when (colorTheme) {
        ColorTheme.COSMIC_CYAN -> if (isDark) CosmicCyanDark else CosmicCyanLight
        ColorTheme.FOREST_EMERALD -> if (isDark) ForestEmeraldDark else ForestEmeraldLight
        ColorTheme.SUNSET_AMBER -> if (isDark) SunsetAmberDark else SunsetAmberLight
        ColorTheme.ROYAL_AMETHYST -> if (isDark) RoyalAmethystDark else RoyalAmethystLight
        ColorTheme.CRIMSON_ROSE -> if (isDark) CrimsonRoseDark else CrimsonRoseLight
    }
}

/**
 * Returns (primary, secondary) preview colors for the Settings color swatch chips.
 */
fun colorThemeSwatches(theme: ColorTheme, isDark: Boolean): Pair<Color, Color> {
    val scheme = colorSchemeFor(theme, isDark)
    return scheme.primary to scheme.secondary
}

@Composable
fun HarkenizerTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    colorTheme: ColorTheme = ColorTheme.COSMIC_CYAN,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val colorScheme = colorSchemeFor(colorTheme, isDark)

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !isDark
                controller.isAppearanceLightNavigationBars = !isDark
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}

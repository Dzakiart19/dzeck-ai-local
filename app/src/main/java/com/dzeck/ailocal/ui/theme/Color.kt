package com.dzeck.ailocal.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// Monochrome palette (Manus-style): pure neutral grays, no hue tint.
// The only non-neutral color left is a muted red reserved for errors.

val LightColors = lightColorScheme(
    primary = Color(0xFF1A1A1A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE4E4E4),
    onPrimaryContainer = Color(0xFF1A1A1A),
    secondary = Color(0xFF5C5C5C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEAEAEA),
    onSecondaryContainer = Color(0xFF242424),
    tertiary = Color(0xFF5C5C5C),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFEAEAEA),
    onTertiaryContainer = Color(0xFF242424),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFFCFCFC),
    onBackground = Color(0xFF1A1A1A),
    surface = Color(0xFFFCFCFC),
    onSurface = Color(0xFF1A1A1A),
    surfaceVariant = Color(0xFFEFEFEF),
    onSurfaceVariant = Color(0xFF6E6E6E),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F6F6),
    surfaceContainer = Color(0xFFF1F1F1),
    surfaceContainerHigh = Color(0xFFECECEC),
    surfaceContainerHighest = Color(0xFFE6E6E6),
    outline = Color(0xFFB8B8B8),
    outlineVariant = Color(0xFFE0E0E0),
    inverseSurface = Color(0xFF2E2E2E),
    inverseOnSurface = Color(0xFFF4F4F4),
    inversePrimary = Color(0xFFEDEDED),
    scrim = Color(0xFF000000)
)

val DarkColors = darkColorScheme(
    primary = Color(0xFFEDEDED),
    onPrimary = Color(0xFF171717),
    primaryContainer = Color(0xFF2E2E2E),
    onPrimaryContainer = Color(0xFFEDEDED),
    secondary = Color(0xFFA8A8A8),
    onSecondary = Color(0xFF1C1C1C),
    secondaryContainer = Color(0xFF262626),
    onSecondaryContainer = Color(0xFFD9D9D9),
    tertiary = Color(0xFFA8A8A8),
    onTertiary = Color(0xFF1C1C1C),
    tertiaryContainer = Color(0xFF262626),
    onTertiaryContainer = Color(0xFFD9D9D9),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0D0D0D),
    onBackground = Color(0xFFEDEDED),
    surface = Color(0xFF0D0D0D),
    onSurface = Color(0xFFEDEDED),
    surfaceVariant = Color(0xFF242424),
    onSurfaceVariant = Color(0xFF8F8F8F),
    surfaceContainerLowest = Color(0xFF080808),
    surfaceContainerLow = Color(0xFF161616),
    surfaceContainer = Color(0xFF1B1B1B),
    surfaceContainerHigh = Color(0xFF212121),
    surfaceContainerHighest = Color(0xFF292929),
    outline = Color(0xFF6E6E6E),
    outlineVariant = Color(0xFF262626),
    inverseSurface = Color(0xFFEDEDED),
    inverseOnSurface = Color(0xFF1F1F1F),
    inversePrimary = Color(0xFF1A1A1A),
    scrim = Color(0xFF000000)
)

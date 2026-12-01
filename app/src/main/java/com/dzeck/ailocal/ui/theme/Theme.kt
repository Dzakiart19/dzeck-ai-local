package com.dzeck.ailocal.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import com.dzeck.ailocal.data.prefs.ThemePref

@Composable
fun DzeckTheme(
    themePref: ThemePref = ThemePref.SYSTEM,
    content: @Composable () -> Unit
) {
    val useDark = when (themePref) {
        ThemePref.SYSTEM -> isSystemInDarkTheme()
        ThemePref.LIGHT -> false
        ThemePref.DARK -> true
    }
    val colors = if (useDark) DarkColors else LightColors
    MaterialTheme(
        colorScheme = colors,
        typography = DzeckTypography,
        content = content
    )
}

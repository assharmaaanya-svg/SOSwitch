
package com.soswitch.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val DarkColorScheme = darkColorScheme(
    primary = DarkAction,
    onPrimary = DarkBg,
    secondary = DarkAction,
    onSecondary = DarkBg,
    tertiary = DarkAction,
    onTertiary = DarkBg,
    background = DarkBg,
    onBackground = DarkText,
    surface = DarkSurface,
    onSurface = DarkText,
    surfaceVariant = DarkSurface,
    onSurfaceVariant = DarkTextQuiet,
    outline = DarkTextQuiet,
    outlineVariant = DarkLine,
    error = DarkStatusAlert,
    onError = DarkBg
)

private val LightColorScheme = lightColorScheme(
    primary = LightAction,
    onPrimary = LightSurface,
    secondary = LightAction,
    onSecondary = LightSurface,
    tertiary = LightAction,
    onTertiary = LightSurface,
    background = LightBg,
    onBackground = LightText,
    surface = LightSurface,
    onSurface = LightText,
    surfaceVariant = LightSurface,
    onSurfaceVariant = LightTextQuiet,
    outline = LightTextQuiet,
    outlineVariant = LightLine,
    error = LightStatusAlert,
    onError = LightSurface
)

@Composable
fun SOSwitchTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) {
        DarkColorScheme
    } else {
        LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}

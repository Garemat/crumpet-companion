package io.github.garemat.crumpet.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val CrumpetColors = darkColorScheme(
    primary = Green,
    onPrimary = OnBright,
    secondary = Green,
    onSecondary = OnBright,
    tertiary = Coral,
    background = Ground,
    onBackground = Ink,
    surface = Surface,
    onSurface = Ink,
    surfaceVariant = SurfaceHigh,
    onSurfaceVariant = Muted,
    outline = SurfaceHigh,
)

@Composable
fun CrumpetTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CrumpetColors,
        typography = CrumpetTypography,
        content = content,
    )
}

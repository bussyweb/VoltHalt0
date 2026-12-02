package com.im_atp.volthalt.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

// VoltHalt premium dark palette: deep navy surfaces with a calm mint accent.
private val PitchBlackColorScheme = darkColorScheme(
    primary            = Color(0xFF72E3C2),
    onPrimary          = Color(0xFF062B25),
    primaryContainer   = Color(0xFF164B42),
    onPrimaryContainer = Color(0xFFB9F6E5),
    secondary          = Color(0xFFA5B4FC),
    onSecondary        = Color(0xFF18234A),
    tertiary           = Color(0xFFFFB86B),
    onTertiary         = Color(0xFF3A2108),
    background         = Color(0xFF0A101B),
    surface            = Color(0xFF121C2B),
    surfaceVariant     = Color(0xFF1B293A),
    onBackground       = Color(0xFFF4F7FB),
    onSurface          = Color(0xFFF4F7FB),
    onSurfaceVariant   = Color(0xFFB4C1D1),
    outline            = Color(0xFF344458),
    outlineVariant     = Color(0xFF26364A)
)

// Clean light palette with teal accents and soft blue-grey surfaces.
private val ProfessionalLightColorScheme = lightColorScheme(
    primary            = Color(0xFF087F70),
    onPrimary          = Color(0xFFFFFFFF),
    primaryContainer   = Color(0xFFB9F2E7),
    onPrimaryContainer = Color(0xFF064E45),
    secondary          = Color(0xFF4F5FA8),
    onSecondary        = Color(0xFFFFFFFF),
    tertiary           = Color(0xFFB65C12),
    onTertiary         = Color(0xFFFFFFFF),
    background         = Color(0xFFF4F7FB),
    surface            = Color(0xFFFFFFFF),
    surfaceVariant     = Color(0xFFE9EFF5),
    onBackground       = Color(0xFF142235),
    onSurface          = Color(0xFF142235),
    onSurfaceVariant   = Color(0xFF58697D),
    outline            = Color(0xFFD6E0E9),
    outlineVariant     = Color(0xFFE3EAF1)
)

@Composable
fun VoltHaltTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> PitchBlackColorScheme
        else      -> ProfessionalLightColorScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = colorScheme.background.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content     = content
    )
}

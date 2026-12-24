package com.ice.hitomimanager.ui.theme

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

private val DarkColors = darkColorScheme(
    primary = Color(0xFFB2C7FF),
    onPrimary = Color(0xFF102D62),
    primaryContainer = Color(0xFF254478),
    onPrimaryContainer = Color(0xFFD9E5FF),
    secondary = Color(0xFFD7B983),
    onSecondary = Color(0xFF2B1D05),
    secondaryContainer = Color(0xFF4C3714),
    onSecondaryContainer = Color(0xFFF7DEAA),
    tertiary = Color(0xFFE9A5A5),
    onTertiary = Color(0xFF3A1012),
    background = Color(0xFF111316),
    onBackground = Color(0xFFE3E6EA),
    surface = Color(0xFF1A1D21),
    onSurface = Color(0xFFE3E6EA),
    surfaceVariant = Color(0xFF30353C),
    onSurfaceVariant = Color(0xFFC3CBD3),
    surfaceContainer = Color(0xFF202429),
    surfaceContainerHigh = Color(0xFF282D34),
    surfaceContainerHighest = Color(0xFF313841),
    outline = Color(0xFF707A84),
    outlineVariant = Color(0xFF424952),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF325C9F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD8E5FF),
    onPrimaryContainer = Color(0xFF163B73),
    secondary = Color(0xFF805719),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE6BC),
    onSecondaryContainer = Color(0xFF59390A),
    tertiary = Color(0xFF923E50),
    onTertiary = Color.White,
    background = Color(0xFFF7F8FA),
    onBackground = Color(0xFF1B1F24),
    surface = Color(0xFFFCFCFE),
    onSurface = Color(0xFF1B1F24),
    surfaceVariant = Color(0xFFE3E8EF),
    onSurfaceVariant = Color(0xFF454E59),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF1F4F8),
    surfaceContainer = Color(0xFFECF0F5),
    surfaceContainerHigh = Color(0xFFE6EBF1),
    surfaceContainerHighest = Color(0xFFDFE5ED),
    outline = Color(0xFF747D89),
    outlineVariant = Color(0xFFCBD3DC)
)

@Composable
fun HitomiManagerTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
            content = content
        )
    }
}

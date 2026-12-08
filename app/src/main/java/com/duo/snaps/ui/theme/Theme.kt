package com.duo.snaps.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val Light = lightColorScheme(
    primary = Color(0xFFE5584F), onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDAD5), secondary = Color(0xFFF2A541),
    secondaryContainer = Color(0xFFFFE9C2), tertiary = Color(0xFF8E6BBF),
    background = Color(0xFFFFF8F5), surface = Color(0xFFFFF8F5),
    surfaceVariant = Color(0xFFF8E4DE),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFFFB4AB), onPrimary = Color(0xFF690005),
    primaryContainer = Color(0xFF93000A), secondary = Color(0xFFFFB95C),
    secondaryContainer = Color(0xFF5E4100), tertiary = Color(0xFFD7BAFF),
    background = Color(0xFF1C1311), surface = Color(0xFF1C1311),
    surfaceVariant = Color(0xFF3A2D2A),
)

@Composable
fun DuoTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) Dark else Light,
        shapes = Shapes(
            small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(28.dp),
        ),
        content = content,
    )
}

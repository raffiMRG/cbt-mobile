package com.example.cbt_mobile.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val CbtColors = lightColorScheme(
    primary = CbtBlue,
    onPrimary = Color.White,
    secondary = CbtGreen,
    background = CbtBackground,
    surface = Color.White,
    onSurface = Color(0xFF202A3D),
)

@Composable
fun CBTmobileTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = CbtColors, typography = Typography, content = content)
}

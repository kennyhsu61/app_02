package com.lifeadmin.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Brand = Color(0xFF2F6B5E)        // 主色：沉穩綠
val BrandLight = Color(0xFFDCEBE6)
val Accent = Color(0xFFF2B84B)       // 強調：暖黃
val TextStrong = Color(0xFF26332F)
val TextSoft = Color(0xFF6C7773)
val FieldBg = Color(0xFFEFEDE7)
val Bg = Color(0xFFF6F4EF)
val Danger = Color(0xFFC8473B)
val Warn = Color(0xFFE08A1E)
val Ok = Color(0xFF3A8F5C)

private val scheme = lightColorScheme(
    primary = Brand,
    onPrimary = Color.White,
    primaryContainer = BrandLight,
    onPrimaryContainer = Color(0xFF0F2E27),
    secondary = Accent,
    onSecondary = Color(0xFF3A2A00),
    secondaryContainer = Color(0xFFFBEBC6),
    onSecondaryContainer = Color(0xFF3A2A00),
    background = Bg,
    onBackground = TextStrong,
    surface = Color.White,
    onSurface = TextStrong,
    surfaceVariant = FieldBg,
    onSurfaceVariant = TextSoft,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFF9F8F5),
    surfaceContainerHighest = Color(0xFFF1EFEA),
    outline = Color(0xFFCFCBC2),
    outlineVariant = Color(0xFFE4E1DA),
    error = Danger
)

@Composable
fun LifeTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}

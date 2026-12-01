package com.tongsheng.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/**
 * 配色：一个稳的蓝色做主色。
 *
 * 为什么不用花哨配色：这个 App 的使用场景是「面对面跟外国人说话」，
 * 界面越安静越好，用户注意力应该在对话上，不在 App 上。
 */
private val BrandBlue = Color(0xFF1B5E9E)
private val BrandBlueLight = Color(0xFFE3F0FB)

private val LightColors = lightColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    primaryContainer = BrandBlueLight,
    onPrimaryContainer = Color(0xFF0B2F52),
    secondary = Color(0xFF4A6C87),
    background = Color(0xFFF7F9FC),
    onBackground = Color(0xFF11202E),
    surface = Color.White,
    onSurface = Color(0xFF11202E),
    surfaceVariant = Color(0xFFEDF2F7),
    onSurfaceVariant = Color(0xFF4A5A68),
    error = Color(0xFFB3261E),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8FC6F0),
    onPrimary = Color(0xFF04223A),
    primaryContainer = Color(0xFF15456B),
    onPrimaryContainer = Color(0xFFD4E9FA),
    secondary = Color(0xFFA8C4D8),
    background = Color(0xFF0E1620),
    onBackground = Color(0xFFE6EDF3),
    surface = Color(0xFF16212C),
    onSurface = Color(0xFFE6EDF3),
    surfaceVariant = Color(0xFF1E2C3A),
    onSurfaceVariant = Color(0xFFB4C2CE),
    error = Color(0xFFF2B8B5),
)

/** 字号体系比默认稍大一点：用户是非程序员，字大点更好读 */
private val AppTypography = Typography(
    headlineMedium = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
    bodySmall = TextStyle(fontSize = 12.5.sp),
    labelLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium),
)

@Composable
fun TongShengTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkColors else LightColors
    val view = LocalView.current

    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            // 状态栏图标颜色跟随主题，否则浅色背景上白字看不见
            WindowCompat.getInsetsController(window, view)
                .isAppearanceLightStatusBars = !darkTheme
            @Suppress("DEPRECATION")
            window.statusBarColor = Color.Transparent.toArgb()
        }
    }

    MaterialTheme(
        colorScheme = colors,
        typography = AppTypography,
        content = content,
    )
}

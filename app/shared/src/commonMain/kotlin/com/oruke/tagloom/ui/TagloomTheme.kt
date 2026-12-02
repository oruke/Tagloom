package com.oruke.tagloom.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Tagloom 浅色主题：纯中性灰白纸感画布、细描边轻量层级与克制钴靛品牌强调色。
 */
private val TagloomLightColors = lightColorScheme(
    primary = Color(0xFF4F46E5),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEEF2FF),
    onPrimaryContainer = Color(0xFF3730A3),
    secondary = Color(0xFF52525B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF1F1F4),
    onSecondaryContainer = Color(0xFF18181B),
    tertiary = Color(0xFF6366F1),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFEEF2FF),
    onTertiaryContainer = Color(0xFF3730A3),
    background = Color(0xFFF7F7F9),
    onBackground = Color(0xFF18181B),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF18181B),
    surfaceVariant = Color(0xFFF3F3F6),
    onSurfaceVariant = Color(0xFF64646E),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8F8FA),
    surfaceContainer = Color(0xFFF2F2F5),
    surfaceContainerHigh = Color(0xFFEBEBF0),
    surfaceContainerHighest = Color(0xFFE2E2E8),
    outline = Color(0xFFD0D0D8),
    outlineVariant = Color(0xFFE7E7EE),
    inverseSurface = Color(0xFF18181B),
    inverseOnSurface = Color(0xFFF4F4F6),
    inversePrimary = Color(0xFFA5B4FC),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEF2F2),
    onErrorContainer = Color(0xFF991B1B),
    scrim = Color(0xFF09090B),
)

/**
 * Tagloom 深色主题：深曜石中性灰黑层次、清晰细描边与克制亮靛交互高光。
 */
private val TagloomDarkColors = darkColorScheme(
    primary = Color(0xFF818CF8),
    onPrimary = Color(0xFF101228),
    primaryContainer = Color(0xFF232650),
    onPrimaryContainer = Color(0xFFE0E7FF),
    secondary = Color(0xFFA1A1AA),
    onSecondary = Color(0xFF18181B),
    secondaryContainer = Color(0xFF24242C),
    onSecondaryContainer = Color(0xFFF4F4F6),
    tertiary = Color(0xFFA5B4FC),
    onTertiary = Color(0xFF141733),
    tertiaryContainer = Color(0xFF252852),
    onTertiaryContainer = Color(0xFFE0E7FF),
    background = Color(0xFF0E0E12),
    onBackground = Color(0xFFF4F4F6),
    surface = Color(0xFF131318),
    onSurface = Color(0xFFF4F4F6),
    surfaceVariant = Color(0xFF1D1D24),
    onSurfaceVariant = Color(0xFFA1A1AA),
    surfaceContainerLowest = Color(0xFF0B0B0E),
    surfaceContainerLow = Color(0xFF17171D),
    surfaceContainer = Color(0xFF1E1E26),
    surfaceContainerHigh = Color(0xFF262630),
    surfaceContainerHighest = Color(0xFF30303C),
    outline = Color(0xFF3F3F4C),
    outlineVariant = Color(0xFF272731),
    inverseSurface = Color(0xFFF4F4F6),
    inverseOnSurface = Color(0xFF18181B),
    inversePrimary = Color(0xFF4F46E5),
    error = Color(0xFFF87171),
    onError = Color(0xFF3B0E11),
    errorContainer = Color(0xFF3B1518),
    onErrorContainer = Color(0xFFFECACA),
    scrim = Color(0xFF000000),
)

/** 现代极简桌面知识库使用的紧凑排版层级。 */
private val TagloomTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.02).em,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.015).em,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.01).em,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.01).em,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 24.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
    ),
)

/** 克制统一的圆角体系：小控件 6-8dp，分组面板与模态窗 12-16dp。 */
private val TagloomShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(16.dp),
)

/**
 * 提供 Tagloom 全局语义状态色常量，避免各页面散落硬编码色值。
 */
internal object TagloomSemanticColors {
    /** 连接就绪、已验证与同步成功指示色（浅色模式）。 */
    val SuccessLight: Color = Color(0xFF059669)

    /** 连接就绪、已验证与同步成功指示色（深色模式）。 */
    val SuccessDark: Color = Color(0xFF34D399)

    /** 连接未配置或待处理柔和提示色。 */
    val WarningLight: Color = Color(0xFFD97706)

    /** 连接未配置或待处理柔和提示色（深色模式）。 */
    val WarningDark: Color = Color(0xFFFBBF24)
}

/**
 * 应用 Tagloom 的颜色、排版和形状系统。
 *
 * @param darkTheme 是否使用深色配色。
 * @param content 主题内 UI 内容。
 */
@Composable
fun TagloomTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) TagloomDarkColors else TagloomLightColors,
        typography = TagloomTypography,
        shapes = TagloomShapes,
        content = content,
    )
}

@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.abdelrahmanashraf.horizonplan.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abdelrahmanashraf.horizonplan.domain.model.Category

private val LightColors = lightColorScheme(
    primary = Color(0xFF5B3FD9),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE6DEFF),
    onPrimaryContainer = Color(0xFF1C0062),
    secondary = Color(0xFF00897B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFC8F1EA),
    onSecondaryContainer = Color(0xFF00201C),
    tertiary = Color(0xFFE2465A),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDADC),
    onTertiaryContainer = Color(0xFF40000F),
    background = Color(0xFFFBFAFF),
    onBackground = Color(0xFF1B1B21),
    surface = Color(0xFFFBFAFF),
    onSurface = Color(0xFF1B1B21),
    surfaceVariant = Color(0xFFE6E1F2),
    onSurfaceVariant = Color(0xFF5E5A6E),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF5F2FD),
    surfaceContainer = Color(0xFFF0ECFA),
    surfaceContainerHigh = Color(0xFFEAE6F6),
    surfaceContainerHighest = Color(0xFFE4DFF2),
    outline = Color(0xFF8C879C),
    outlineVariant = Color(0xFFE0DBEC),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFC9BEFF),
    onPrimary = Color(0xFF2E1499),
    primaryContainer = Color(0xFF4528C0),
    onPrimaryContainer = Color(0xFFE6DEFF),
    secondary = Color(0xFF6FD8C8),
    onSecondary = Color(0xFF003731),
    secondaryContainer = Color(0xFF005048),
    onSecondaryContainer = Color(0xFFC8F1EA),
    tertiary = Color(0xFFFFB2B8),
    onTertiary = Color(0xFF67001F),
    tertiaryContainer = Color(0xFF912639),
    onTertiaryContainer = Color(0xFFFFDADC),
    background = Color(0xFF131218),
    onBackground = Color(0xFFE5E1EA),
    surface = Color(0xFF131218),
    onSurface = Color(0xFFE5E1EA),
    surfaceVariant = Color(0xFF2F2C3A),
    onSurfaceVariant = Color(0xFFC9C3D8),
    surfaceContainerLowest = Color(0xFF0E0D13),
    surfaceContainerLow = Color(0xFF1B1A21),
    surfaceContainer = Color(0xFF201E27),
    surfaceContainerHigh = Color(0xFF2A2832),
    surfaceContainerHighest = Color(0xFF35333D),
    outline = Color(0xFF938EA2),
    outlineVariant = Color(0xFF3A3746),
)

/** Container/on-container pairs per category (>= 4.5:1 text contrast) plus a vivid accent. */
@Immutable
data class CategoryColors(val container: Color, val content: Color, val accent: Color = content)

@Immutable
data class HorizonPalette(
    val categories: Map<Category, CategoryColors>,
    val breakColors: CategoryColors,
    val anchor: CategoryColors,
    val energyLow: Color,
    val energyHigh: Color,
) {
    fun of(category: Category): CategoryColors = categories.getValue(category)
}

private val Indigo = Color(0xFF4F5BD5)
private val Teal = Color(0xFF0FA3A3)
private val Orange = Color(0xFFF08A24)
private val Slate = Color(0xFF64748B)
private val Green = Color(0xFF3BA55C)
private val Orchid = Color(0xFFB04ADB)
private val Amber = Color(0xFFF5B400)

private val LightPalette = HorizonPalette(
    categories = mapOf(
        Category.CODE to CategoryColors(Color(0xFFE3E6FF), Color(0xFF16206B), Indigo),
        Category.STUDY to CategoryColors(Color(0xFFD5F4F1), Color(0xFF00393A), Teal),
        Category.WRITING to CategoryColors(Color(0xFFFFE8D2), Color(0xFF4A2300), Orange),
        Category.ADMIN to CategoryColors(Color(0xFFE8ECF2), Color(0xFF1F2733), Slate),
        Category.ERRAND to CategoryColors(Color(0xFFDDF5E3), Color(0xFF0E3518), Green),
        Category.LEARNING to CategoryColors(Color(0xFFF5E0FF), Color(0xFF3D0B5C), Orchid),
    ),
    breakColors = CategoryColors(Color(0xFFFFF4D1), Color(0xFF4A3800), Amber),
    anchor = CategoryColors(Color(0xFFEFEDF5), Color(0xFF45424F), Color(0xFF9C97AC)),
    energyLow = Color(0xFFA7B3E8),
    energyHigh = Color(0xFFFF8A3D),
)

private val DarkPalette = HorizonPalette(
    categories = mapOf(
        Category.CODE to CategoryColors(Color(0xFF2A3170), Color(0xFFE3E6FF), Color(0xFF8C95FF)),
        Category.STUDY to CategoryColors(Color(0xFF0B4645), Color(0xFFD5F4F1), Color(0xFF3FD0CC)),
        Category.WRITING to CategoryColors(Color(0xFF5A3410), Color(0xFFFFE8D2), Color(0xFFFFA654)),
        Category.ADMIN to CategoryColors(Color(0xFF333B48), Color(0xFFE8ECF2), Color(0xFF94A3B8)),
        Category.ERRAND to CategoryColors(Color(0xFF1D4628), Color(0xFFDDF5E3), Color(0xFF6CD58A)),
        Category.LEARNING to CategoryColors(Color(0xFF4F1F6B), Color(0xFFF5E0FF), Color(0xFFD58BFF)),
    ),
    breakColors = CategoryColors(Color(0xFF4A3D14), Color(0xFFFFF4D1), Amber),
    anchor = CategoryColors(Color(0xFF24222B), Color(0xFFC9C5D3), Color(0xFF6E6A7C)),
    energyLow = Color(0xFF3B4570),
    energyHigh = Color(0xFFFF9F5A),
)

/** Signature gradient of the brand (violet -> coral), used on hero surfaces. */
val BrandGradient = listOf(Color(0xFF5B3FD9), Color(0xFF9B3FD0), Color(0xFFE2465A))

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

private val AppTypography = Typography().let { t ->
    t.copy(
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        titleSmall = t.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = t.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

val LocalHorizonPalette = staticCompositionLocalOf { LightPalette }

@Composable
fun HorizonTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val scheme: ColorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> DarkColors
        else -> LightColors
    }
    androidx.compose.runtime.CompositionLocalProvider(
        LocalHorizonPalette provides if (darkTheme) DarkPalette else LightPalette,
    ) {
        MaterialTheme(colorScheme = scheme, typography = AppTypography, shapes = AppShapes, content = content)
    }
}

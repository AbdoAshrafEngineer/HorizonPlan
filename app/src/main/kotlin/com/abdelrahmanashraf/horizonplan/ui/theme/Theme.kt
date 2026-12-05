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
import com.abdelrahmanashraf.horizonplan.domain.model.Category

private val LightColors = lightColorScheme(
    primary = Color(0xFF006A62),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF9EF2E6),
    onPrimaryContainer = Color(0xFF00201D),
    secondary = Color(0xFF4A5C92),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDBE1FF),
    onSecondaryContainer = Color(0xFF00174A),
    tertiary = Color(0xFF7B5800),
    tertiaryContainer = Color(0xFFFFDEA6),
    onTertiaryContainer = Color(0xFF271900),
    background = Color(0xFFF8F9FF),
    surface = Color(0xFFF8F9FF),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF82D5CA),
    onPrimary = Color(0xFF003732),
    primaryContainer = Color(0xFF005049),
    onPrimaryContainer = Color(0xFF9EF2E6),
    secondary = Color(0xFFB4C5FF),
    onSecondary = Color(0xFF1A2E60),
    secondaryContainer = Color(0xFF324478),
    onSecondaryContainer = Color(0xFFDBE1FF),
    tertiary = Color(0xFFF7BD48),
    tertiaryContainer = Color(0xFF5D4200),
    onTertiaryContainer = Color(0xFFFFDEA6),
    background = Color(0xFF10141A),
    surface = Color(0xFF10141A),
)

/** Container/on-container pairs per category, tuned for >= 4.5:1 text contrast. */
@Immutable
data class CategoryColors(val container: Color, val content: Color)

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

private val LightPalette = HorizonPalette(
    categories = mapOf(
        Category.CODE to CategoryColors(Color(0xFFDDE1FF), Color(0xFF0B1E5B)),
        Category.STUDY to CategoryColors(Color(0xFFCDEFE9), Color(0xFF00332E)),
        Category.WRITING to CategoryColors(Color(0xFFFFE0C2), Color(0xFF3D2100)),
        Category.ADMIN to CategoryColors(Color(0xFFE2E5EC), Color(0xFF22272F)),
        Category.ERRAND to CategoryColors(Color(0xFFD6F0C4), Color(0xFF13300A)),
        Category.LEARNING to CategoryColors(Color(0xFFF1DBFF), Color(0xFF34105A)),
    ),
    breakColors = CategoryColors(Color(0xFFFFF4D6), Color(0xFF4A3800)),
    anchor = CategoryColors(Color(0xFFECEEF4), Color(0xFF44474E)),
    energyLow = Color(0xFF9AA7C7),
    energyHigh = Color(0xFFF2A900),
)

private val DarkPalette = HorizonPalette(
    categories = mapOf(
        Category.CODE to CategoryColors(Color(0xFF2E3D73), Color(0xFFDDE1FF)),
        Category.STUDY to CategoryColors(Color(0xFF0F4B44), Color(0xFFCDEFE9)),
        Category.WRITING to CategoryColors(Color(0xFF5B3A12), Color(0xFFFFE0C2)),
        Category.ADMIN to CategoryColors(Color(0xFF3A3F48), Color(0xFFE2E5EC)),
        Category.ERRAND to CategoryColors(Color(0xFF29481B), Color(0xFFD6F0C4)),
        Category.LEARNING to CategoryColors(Color(0xFF4E2A72), Color(0xFFF1DBFF)),
    ),
    breakColors = CategoryColors(Color(0xFF4A3D14), Color(0xFFFFF4D6)),
    anchor = CategoryColors(Color(0xFF22262E), Color(0xFFC4C6CF)),
    energyLow = Color(0xFF3B4560),
    energyHigh = Color(0xFFF7BD48),
)

val LocalHorizonPalette = staticCompositionLocalOf { LightPalette }

@Composable
fun HorizonTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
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
        MaterialTheme(colorScheme = scheme, typography = Typography(), content = content)
    }
}

package com.nod.vpn.ui.theme

import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nod.vpn.R
import com.nod.vpn.data.settings.AppThemeMode

val LocalReduceMotion = staticCompositionLocalOf { false }

val VazirmatnFontFamily = FontFamily(
    Font(R.font.vazirmatn, FontWeight.Normal),
    Font(R.font.vazirmatn, FontWeight.Medium),
    Font(R.font.vazirmatn, FontWeight.SemiBold),
    Font(R.font.vazirmatn, FontWeight.Bold)
)

val JetBrainsMonoFontFamily = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal),
    Font(R.font.jetbrains_mono, FontWeight.Medium),
    Font(R.font.jetbrains_mono, FontWeight.SemiBold)
)

private val NodDarkColorScheme = darkColorScheme(
    primary = NodJade,
    onPrimary = NodBackground,
    primaryContainer = NodJadeDark,
    onPrimaryContainer = NodJade,
    secondary = NodSky,
    onSecondary = NodBackground,
    secondaryContainer = NodSkyContainer,
    onSecondaryContainer = NodSky,
    tertiary = NodAmber,
    onTertiary = NodBackground,
    tertiaryContainer = NodAmberContainer,
    onTertiaryContainer = NodAmber,
    background = NodBackground,
    onBackground = NodTextPrimary,
    surface = NodSurface,
    onSurface = NodTextPrimary,
    surfaceVariant = NodSurfaceElevated,
    onSurfaceVariant = NodTextSecondary,
    surfaceContainerLowest = NodBackground,
    surfaceContainerLow = NodSurface,
    surfaceContainer = NodSurfaceElevated,
    surfaceContainerHigh = NodSurfaceHighest,
    surfaceContainerHighest = NodSurfaceHighest,
    outline = NodOutline,
    outlineVariant = NodOutlineSubtle,
    error = NodCoral,
    onError = NodBackground,
    errorContainer = NodCoralContainer,
    onErrorContainer = NodCoral
)

private val NodLightColorScheme = lightColorScheme(
    primary = NodLightJade,
    onPrimary = NodLightSurface,
    primaryContainer = NodLightJadeContainer,
    onPrimaryContainer = NodLightJade,
    secondary = NodLightSky,
    onSecondary = NodLightSurface,
    secondaryContainer = NodLightSkyContainer,
    onSecondaryContainer = NodLightSky,
    tertiary = NodLightAmber,
    onTertiary = NodLightSurface,
    tertiaryContainer = NodLightAmberContainer,
    onTertiaryContainer = NodLightAmber,
    background = NodLightBackground,
    onBackground = NodLightTextPrimary,
    surface = NodLightSurface,
    onSurface = NodLightTextPrimary,
    surfaceVariant = NodLightSurfaceElevated,
    onSurfaceVariant = NodLightTextSecondary,
    surfaceContainerLowest = NodLightBackground,
    surfaceContainerLow = NodLightSurface,
    surfaceContainer = NodLightSurfaceElevated,
    surfaceContainerHigh = NodLightSurfaceHighest,
    surfaceContainerHighest = NodLightSurfaceHighest,
    outline = NodLightOutline,
    outlineVariant = NodLightOutlineSubtle,
    error = NodLightCoral,
    onError = NodLightSurface,
    errorContainer = NodLightCoralContainer,
    onErrorContainer = NodLightCoral
)

private val NodTypography = Typography(
    displaySmall = TextStyle(fontFamily = VazirmatnFontFamily, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 40.sp),
    headlineMedium = TextStyle(fontFamily = VazirmatnFontFamily, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 34.sp),
    headlineSmall = TextStyle(fontFamily = VazirmatnFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 30.sp),
    titleLarge = TextStyle(fontFamily = VazirmatnFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontFamily = VazirmatnFontFamily, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontFamily = VazirmatnFontFamily, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = VazirmatnFontFamily, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontFamily = VazirmatnFontFamily, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontFamily = VazirmatnFontFamily, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = VazirmatnFontFamily, fontWeight = FontWeight.Normal, fontSize = 11.sp, lineHeight = 14.sp)
)

private val NodShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun NodTheme(
    themeMode: AppThemeMode = AppThemeMode.DARK,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> systemDark
    }
    val reduceMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }

    CompositionLocalProvider(
        LocalLayoutDirection provides LayoutDirection.Rtl,
        LocalReduceMotion provides reduceMotion
    ) {
        MaterialTheme(
            colorScheme = if (useDark) NodDarkColorScheme else NodLightColorScheme,
            typography = NodTypography,
            shapes = NodShapes,
            content = content
        )
    }
}

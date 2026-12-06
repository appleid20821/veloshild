package com.hiddify.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import com.hiddify.app.R
import com.hiddify.app.model.AppLanguage
import com.hiddify.app.model.AppThemeMode
import com.hiddify.app.ui.i18n.LocalAppStrings
import com.hiddify.app.ui.i18n.resolveEffectiveLanguage
import com.hiddify.app.ui.i18n.stringsFor

// VeloShield "Glacier Mist" Light Palette
private val LightColors = lightColorScheme(
    primary = Color(0xFF0072B5),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD2EEFF),
    onPrimaryContainer = Color(0xFF00253E),
    secondary = Color(0xFF008F5A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFC8F7E2),
    onSecondaryContainer = Color(0xFF002B19),
    tertiary = Color(0xFF6A38F5),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE7DEFF),
    onTertiaryContainer = Color(0xFF21005E),
    error = Color(0xFFD92D45),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD9),
    onErrorContainer = Color(0xFF410008),
    background = Color(0xFFF3F7FC),
    onBackground = Color(0xFF0C1424),
    surface = Color(0xFFF3F7FC),
    onSurface = Color(0xFF0C1424),
    surfaceVariant = Color(0xFFE1EAF4),
    onSurfaceVariant = Color(0xFF45546B),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFEBF2FA),
    surfaceContainerHigh = Color(0xFFE0EBF6),
    surfaceContainerHighest = Color(0xFFD5E2F0),
    outline = Color(0xFF6E7F97),
    outlineVariant = Color(0xFFC5D3E3),
)

// VeloShield "Obsidian Aurora" Signature Dark Palette
private val DarkColors = darkColorScheme(
    primary = Color(0xFF00E5FF),
    onPrimary = Color(0xFF002026),
    primaryContainer = Color(0xFF003B4A),
    onPrimaryContainer = Color(0xFFB3F7FF),
    secondary = Color(0xFF00E676),
    onSecondary = Color(0xFF002914),
    secondaryContainer = Color(0xFF073B23),
    onSecondaryContainer = Color(0xFFA7FFD1),
    tertiary = Color(0xFFB388FF),
    onTertiary = Color(0xFF23005C),
    tertiaryContainer = Color(0xFF34186B),
    onTertiaryContainer = Color(0xFFEADDFF),
    error = Color(0xFFFF5268),
    onError = Color(0xFF49000E),
    errorContainer = Color(0xFF6E0D1D),
    onErrorContainer = Color(0xFFFFDADE),
    background = Color(0xFF070B14),
    onBackground = Color(0xFFEBF2FF),
    surface = Color(0xFF070B14),
    onSurface = Color(0xFFEBF2FF),
    surfaceVariant = Color(0xFF1A253D),
    onSurfaceVariant = Color(0xFF94A6C4),
    surfaceContainerLowest = Color(0xFF04070E),
    surfaceContainerLow = Color(0xFF0E1526),
    surfaceContainer = Color(0xFF131D33),
    surfaceContainerHigh = Color(0xFF1B2742),
    surfaceContainerHighest = Color(0xFF243354),
    outline = Color(0xFF4D6080),
    outlineVariant = Color(0xFF22304C),
)

private val TrueBlackColors = DarkColors.copy(
    background = Color(0xFF000000),
    surface = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF090D16),
    surfaceContainer = Color(0xFF0F1523),
    surfaceContainerHigh = Color(0xFF161E31),
)

@Immutable
data class HiddifySemanticColors(
    val idleButton: Color = Color(0xFF00D2FF),
    val connectingButton: Color = Color(0xFF9C4DFF),
    val connectedButton: Color = Color(0xFF00E676),
    val degradedButton: Color = Color(0xFFFFB300),
    val failedButton: Color = Color(0xFFFF4D67),
    val downloadSun: Color = Color(0xFF00E5FF),
    val uploadPlasma: Color = Color(0xFFB388FF),
    val delayGood: Color = Color(0xFF00E676),
    val delayFair: Color = Color(0xFFFFB300),
    val delayPoor: Color = Color(0xFFFF5268),
    val extraSecurityStart: Color = Color(0xFF00E5FF),
    val extraSecurityEnd: Color = Color(0xFF7C4DFF),
    val unblockerStart: Color = Color(0xFF00E676),
    val unblockerEnd: Color = Color(0xFF00B8D4),
    val auroraPrimary: Color = Color(0xFF00E5FF),
    val auroraSecondary: Color = Color(0xFF7C4DFF),
    val auroraConnected: Color = Color(0xFF00E676),
    val glassBorder: Color = Color(0x28FFFFFF),
    val glassSurface: Color = Color(0xCC0E1526),
    val isDark: Boolean = true,
)

val LocalHiddifyColors = staticCompositionLocalOf { HiddifySemanticColors() }

val SpaceGrotesk = FontFamily(
    Font(R.font.space_grotesk, FontWeight.Normal),
    Font(R.font.space_grotesk, FontWeight.Medium),
    Font(R.font.space_grotesk, FontWeight.SemiBold),
    Font(R.font.space_grotesk, FontWeight.Bold),
)

val PlusJakartaSans = FontFamily(
    Font(R.font.plus_jakarta_sans, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans, FontWeight.Bold),
)

val Vazirmatn = FontFamily(
    Font(R.font.vazirmatn, FontWeight.Normal),
    Font(R.font.vazirmatn, FontWeight.Medium),
    Font(R.font.vazirmatn, FontWeight.SemiBold),
    Font(R.font.vazirmatn, FontWeight.Bold),
)

val JetBrainsMono = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal),
    Font(R.font.jetbrains_mono, FontWeight.Medium),
)

private fun buildTypography(displayFamily: FontFamily, bodyFamily: FontFamily): Typography = Typography(
    displaySmall = TextStyle(
        fontFamily = displayFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = displayFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.3).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = displayFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 28.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = displayFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
        lineHeight = 26.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = displayFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = bodyFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = bodyFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = bodyFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = bodyFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = bodyFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = bodyFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = bodyFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
    ),
)

private val LatinTypography = buildTypography(SpaceGrotesk, PlusJakartaSans)
private val RtlTypography = buildTypography(Vazirmatn, Vazirmatn)

@Composable
fun HiddifyTheme(
    themeMode: AppThemeMode = AppThemeMode.DARK,
    language: AppLanguage = AppLanguage.SYSTEM,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        AppThemeMode.SYSTEM -> systemDark
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK, AppThemeMode.BLACK -> true
    }

    val effectiveLang = resolveEffectiveLanguage(language)
    val strings = stringsFor(effectiveLang)
    val layoutDirection = if (effectiveLang.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    val typography = if (effectiveLang.isRtl) RtlTypography else LatinTypography

    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (useDark) {
                val base = dynamicDarkColorScheme(context)
                if (themeMode == AppThemeMode.BLACK) base.copy(background = Color.Black, surface = Color.Black) else base
            } else {
                dynamicLightColorScheme(context)
            }
        }
        themeMode == AppThemeMode.BLACK -> TrueBlackColors
        useDark -> DarkColors
        else -> LightColors
    }

    val semanticColors = if (useDark) {
        HiddifySemanticColors(
            isDark = true,
            glassBorder = Color(0x2800E5FF),
            glassSurface = if (themeMode == AppThemeMode.BLACK) Color(0xD90A0F1A) else Color(0xCC0E1526),
        )
    } else {
        HiddifySemanticColors(
            idleButton = Color(0xFF0072B5),
            connectingButton = Color(0xFF6A38F5),
            connectedButton = Color(0xFF00A859),
            degradedButton = Color(0xFFD98A00),
            failedButton = Color(0xFFD92D45),
            downloadSun = Color(0xFF0072B5),
            uploadPlasma = Color(0xFF6A38F5),
            delayGood = Color(0xFF00994D),
            delayFair = Color(0xFFD98A00),
            delayPoor = Color(0xFFD92D45),
            auroraPrimary = Color(0xFF0099E5),
            auroraSecondary = Color(0xFF7B4DFF),
            auroraConnected = Color(0xFF00B86B),
            glassBorder = Color(0x240072B5),
            glassSurface = Color(0xE6FFFFFF),
            isDark = false,
        )
    }

    CompositionLocalProvider(
        LocalHiddifyColors provides semanticColors,
        LocalAppStrings provides strings,
        LocalLayoutDirection provides layoutDirection,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content,
        )
    }
}

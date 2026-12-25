package dev.pschmitt.syncwich.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.pschmitt.syncwich.R
import dev.pschmitt.syncwich.data.settings.DEFAULT_FONT_SCALE
import dev.pschmitt.syncwich.data.settings.ThemeMode
import dev.pschmitt.syncwich.data.settings.sanitizeFontScale

internal val LightColors =
    lightColorScheme(
        primary = SyncwichTerracotta40,
        secondary = SyncwichBasil40,
        tertiary = SyncwichSaffron40,
        error = SyncwichError40,
        background = SyncwichLightBackground,
        surface = SyncwichLightSurface,
        surfaceContainer = SyncwichLightSurfaceContainer,
    )

internal val DarkColors =
    darkColorScheme(
        // Keep the fallback accent consistent with the launcher and native splash background.
        primary = SyncwichTerracotta80,
        secondary = SyncwichBasil80,
        tertiary = SyncwichSaffron80,
        error = SyncwichError80,
        background = SyncwichDarkBackground,
        surface = SyncwichDarkSurface,
        surfaceContainer = SyncwichDarkSurfaceContainer,
    )

/** A deliberately varied shape scale: expressive cards are soft, while controls stay compact. */
internal val ExpressiveShapes =
    Shapes(
        extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
        small = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
        medium = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
        large = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
        extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(36.dp),
    )

/** Bricolage Grotesque (SIL Open Font License, see docs/licenses), for headlines and titles. */
@OptIn(ExperimentalTextApi::class)
internal val DisplayFont =
    FontFamily(
        listOf(FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold).map {
            weight ->
            Font(
                R.font.bricolage_grotesque,
                weight = weight,
                variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
            )
        }
    )

private fun TextStyle.display(weight: FontWeight, tracking: Double = -0.02) =
    copy(fontFamily = DisplayFont, fontWeight = weight, letterSpacing = tracking.em)

internal val ExpressiveTypography =
    Typography().run {
        copy(
            displayLarge = displayLarge.display(FontWeight.Bold),
            displayMedium = displayMedium.display(FontWeight.ExtraBold),
            displaySmall = displaySmall.display(FontWeight.ExtraBold),
            headlineLarge = headlineLarge.display(FontWeight.Bold),
            headlineMedium = headlineMedium.display(FontWeight.Bold, -0.01),
            headlineSmall = headlineSmall.display(FontWeight.Bold, -0.01),
            titleLarge = titleLarge.display(FontWeight.Bold, -0.01),
            titleMedium = titleMedium.display(FontWeight.SemiBold, 0.0),
            labelLarge = labelLarge.copy(letterSpacing = 0.1.sp),
        )
    }

/**
 * Full Material You theming: dynamic, wallpaper-derived color on Android 12+, falling back to a
 * warm, food-inspired hand-picked palette on older devices.
 */
@Composable
fun SyncwichTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    fontScale: Float = DEFAULT_FONT_SCALE,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val darkTheme =
        when (themeMode) {
            ThemeMode.SYSTEM -> isSystemInDarkTheme()
            ThemeMode.LIGHT -> false
            ThemeMode.DARK -> true
        }
    val colorScheme =
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            darkTheme -> DarkColors
            else -> LightColors
        }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = ExpressiveTypography.scaled(sanitizeFontScale(fontScale)),
        shapes = ExpressiveShapes,
        content = content,
    )
}

internal fun Typography.scaled(scale: Float): Typography =
    copy(
        displayLarge = displayLarge.scaled(scale),
        displayMedium = displayMedium.scaled(scale),
        displaySmall = displaySmall.scaled(scale),
        headlineLarge = headlineLarge.scaled(scale),
        headlineMedium = headlineMedium.scaled(scale),
        headlineSmall = headlineSmall.scaled(scale),
        titleLarge = titleLarge.scaled(scale),
        titleMedium = titleMedium.scaled(scale),
        titleSmall = titleSmall.scaled(scale),
        bodyLarge = bodyLarge.scaled(scale),
        bodyMedium = bodyMedium.scaled(scale),
        bodySmall = bodySmall.scaled(scale),
        labelLarge = labelLarge.scaled(scale),
        labelMedium = labelMedium.scaled(scale),
        labelSmall = labelSmall.scaled(scale),
    )

private fun TextStyle.scaled(scale: Float): TextStyle =
    copy(fontSize = fontSize.scaled(scale), lineHeight = lineHeight.scaled(scale))

private fun TextUnit.scaled(scale: Float): TextUnit =
    if (this == TextUnit.Unspecified) this else this * scale

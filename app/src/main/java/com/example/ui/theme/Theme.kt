package com.example.ui.theme

import android.app.Activity
import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.example.data.ThemePreference

@Immutable
data class PhoneLinkExtendedColors(
    val surfaceBase: Color,
    val card: Color,
    val cardElevated: Color,
    val cardBorder: Color,
    val divider: Color,
    val secondaryText: Color,
    val tertiaryText: Color,
    val primaryPressed: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val muted: Color,
    val scrim: Color,
    val popupShadow: Color
)

val LocalExtendedColors = staticCompositionLocalOf {
    PhoneLinkExtendedColors(
        surfaceBase = DarkSurface,
        card = DarkCard,
        cardElevated = DarkCardElevated,
        cardBorder = DarkBorder,
        divider = DarkDivider,
        secondaryText = DarkSecondaryText,
        tertiaryText = DarkTertiaryText,
        primaryPressed = SoftBluePressed,
        success = StatusGreen,
        warning = StatusOrange,
        danger = StatusRed,
        muted = StatusMuted,
        scrim = ScrimBlack,
        popupShadow = PopupShadowColor
    )
}

private val DarkColorScheme = darkColorScheme(
    primary = SoftBlue,
    onPrimary = PureWhite,
    primaryContainer = DarkCardElevated,
    onPrimaryContainer = PureWhite,
    secondary = PureWhite,
    onSecondary = PureBlack,
    background = PureBlack,
    onBackground = DarkPrimaryText,
    surface = DarkSurface,
    onSurface = DarkPrimaryText,
    surfaceVariant = DarkCard,
    onSurfaceVariant = DarkSecondaryText,
    surfaceContainerLow = DarkSurface,
    surfaceContainer = DarkCard,
    surfaceContainerHigh = DarkCardElevated,
    surfaceContainerHighest = DarkCardElevated,
    outline = DarkBorder,
    outlineVariant = DarkDivider,
    error = StatusRed,
    onError = PureWhite
)

private val LightColorScheme = lightColorScheme(
    primary = SoftBlue,
    onPrimary = PureWhite,
    primaryContainer = LightCardElevated,
    onPrimaryContainer = PureBlack,
    secondary = PureBlack,
    onSecondary = PureWhite,
    background = PureWhite,
    onBackground = LightPrimaryText,
    surface = LightSurface,
    onSurface = LightPrimaryText,
    surfaceVariant = LightCard,
    onSurfaceVariant = LightSecondaryText,
    surfaceContainerLow = LightSurface,
    surfaceContainer = LightCard,
    surfaceContainerHigh = LightCardElevated,
    surfaceContainerHighest = LightCardElevated,
    outline = LightBorder,
    outlineVariant = LightDivider,
    error = StatusRed,
    onError = PureWhite
)

private val PhoneLinkShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }
}

@Composable
fun PhoneLinkTheme(
    themePreference: ThemePreference = ThemePreference.DARK,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themePreference) {
        ThemePreference.DARK -> true
        ThemePreference.LIGHT -> false
        ThemePreference.SYSTEM -> isSystemInDarkTheme()
    }

    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val extendedColors = if (darkTheme) {
        PhoneLinkExtendedColors(
            surfaceBase = DarkSurface,
            card = DarkCard,
            cardElevated = DarkCardElevated,
            cardBorder = DarkBorder,
            divider = DarkDivider,
            secondaryText = DarkSecondaryText,
            tertiaryText = DarkTertiaryText,
            primaryPressed = SoftBluePressed,
            success = StatusGreen,
            warning = StatusOrange,
            danger = StatusRed,
            muted = StatusMuted,
            scrim = ScrimBlack,
            popupShadow = PopupShadowColor
        )
    } else {
        PhoneLinkExtendedColors(
            surfaceBase = LightSurface,
            card = LightCard,
            cardElevated = LightCardElevated,
            cardBorder = LightBorder,
            divider = LightDivider,
            secondaryText = LightSecondaryText,
            tertiaryText = LightTertiaryText,
            primaryPressed = SoftBluePressed,
            success = StatusGreen,
            warning = StatusOrange,
            danger = StatusRed,
            muted = StatusMuted,
            scrim = ScrimBlack,
            popupShadow = PopupShadowColor
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(LocalExtendedColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = PhoneLinkTypography,
            shapes = PhoneLinkShapes,
            content = content
        )
    }
}

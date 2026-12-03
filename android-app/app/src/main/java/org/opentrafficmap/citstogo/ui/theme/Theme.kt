package org.opentrafficmap.citstogo.ui.theme

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.View
import android.view.WindowInsetsController
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import org.opentrafficmap.citstogo.R
import org.opentrafficmap.citstogo.ui.color

/** App roles that Material's color scheme has no slot for. Values come from `res/values(-night)/colors.xml`. */
@Immutable
data class CitsColors(
    val card: Color,
    val disabled: Color,
    val switchOffInk: Color,
    val borderActive: Color,
    val secondaryVariant: Color,
    val onSecondaryVariant: Color,
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val successVariant: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val info: Color,
    val onInfo: Color,
    val infoVariant: Color,
    val onInfoVariant: Color,
    val errorLight: Color,
    val laneOther: Color,
    val launcherBackground: Color,
    val confetti: List<Color>,
)

private val LocalCitsColors = staticCompositionLocalOf<CitsColors> { error("CitsTheme is not applied") }

object CitsTheme {
    val colors: CitsColors
        @Composable
        @ReadOnlyComposable
        get() = LocalCitsColors.current
}

@Composable
fun CitsTheme(themeMode: ThemeMode = ThemeMode.System, content: @Composable () -> Unit) {
    val darkTheme = resolveDarkTheme(themeMode, isSystemInDarkTheme())
    val context = appThemeContext(LocalContext.current, darkTheme)
    fun color(resId: Int) = Color(ContextCompat.getColor(context, resId))

    val colorScheme = (if (darkTheme) darkColorScheme() else lightColorScheme()).copy(
        primary = color(R.color.primary),
        onPrimary = color(R.color.on_primary),
        primaryContainer = color(R.color.primary_container),
        onPrimaryContainer = color(R.color.on_primary_container),
        secondary = color(R.color.secondary),
        onSecondary = color(R.color.on_secondary),
        secondaryContainer = color(R.color.secondary_container),
        onSecondaryContainer = color(R.color.on_secondary_container),
        tertiary = color(R.color.tertiary),
        onTertiary = color(R.color.on_tertiary),
        tertiaryContainer = color(R.color.tertiary_container),
        background = color(R.color.background),
        onBackground = color(R.color.on_surface),
        surface = color(R.color.surface),
        onSurface = color(R.color.on_surface),
        surfaceVariant = color(R.color.surface_variant),
        onSurfaceVariant = color(R.color.on_surface_variant),
        surfaceContainerLowest = color(R.color.surface_container_lowest),
        surfaceContainerLow = color(R.color.surface_container_low),
        surfaceContainer = color(R.color.surface_container),
        surfaceContainerHigh = color(R.color.surface_container_high),
        surfaceContainerHighest = color(R.color.surface_container_highest),
        error = color(R.color.error),
        onError = color(R.color.on_error),
        errorContainer = color(R.color.error_container),
        onErrorContainer = color(R.color.on_error_container),
        outline = color(R.color.border),
        outlineVariant = color(R.color.divider),
    )
    val citsColors = CitsColors(
        card = color(R.color.card),
        disabled = color(R.color.disabled),
        switchOffInk = color(R.color.switch_off_ink),
        borderActive = color(R.color.border_active),
        secondaryVariant = color(R.color.secondary_variant),
        onSecondaryVariant = color(R.color.on_secondary_variant),
        success = color(R.color.success),
        onSuccess = color(R.color.on_success),
        successContainer = color(R.color.success_container),
        successVariant = color(R.color.success_variant),
        warning = color(R.color.warning),
        onWarning = color(R.color.on_warning),
        warningContainer = color(R.color.warning_container),
        info = color(R.color.info),
        onInfo = color(R.color.on_info),
        infoVariant = color(R.color.info_variant),
        onInfoVariant = color(R.color.on_info_variant),
        errorLight = color(R.color.error_light),
        laneOther = color(R.color.lane_other),
        launcherBackground = color(R.color.ic_launcher_background),
        confetti = listOf(
            R.color.confetti_1, R.color.confetti_2, R.color.confetti_3,
            R.color.confetti_4, R.color.confetti_5, R.color.confetti_6,
        ).map(::color),
    )

    val view = LocalView.current
    LaunchedEffect(darkTheme) {
        applyStatusBarAppearance(view, darkTheme)
    }

    // Canvas and MapLibre code still resolves R.color tokens through LocalContext, so it follows the same palette.
    CompositionLocalProvider(LocalContext provides context, LocalCitsColors provides citsColors) {
        MaterialTheme(colorScheme = colorScheme, content = content)
    }
}

@Composable
private fun appThemeContext(baseContext: Context, darkTheme: Boolean): Context {
    val nightMask = Configuration.UI_MODE_NIGHT_MASK
    val wantedNight = if (darkTheme) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
    val currentNight = baseContext.resources.configuration.uiMode and nightMask
    if (currentNight == wantedNight) return baseContext
    return remember(baseContext, darkTheme) {
        ContextThemeWrapper(baseContext, 0).apply {
            applyOverrideConfiguration(
                Configuration(baseContext.resources.configuration).apply {
                    uiMode = (uiMode and nightMask.inv()) or wantedNight
                },
            )
        }
    }
}

@Suppress("DEPRECATION")
private fun applyStatusBarAppearance(view: View, darkTheme: Boolean) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val lightIcons = if (darkTheme) 0 else WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
        view.windowInsetsController?.setSystemBarsAppearance(
            lightIcons,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
        )
    } else {
        val flag = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        view.systemUiVisibility = if (darkTheme) view.systemUiVisibility and flag.inv() else view.systemUiVisibility or flag
    }
}

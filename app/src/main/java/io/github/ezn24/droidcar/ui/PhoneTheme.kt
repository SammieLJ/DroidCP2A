package io.github.ezn24.droidcar.ui

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import io.github.ezn24.droidcar.R

/**
 * Phone-side "pure black" dark mode. The four dark surface tones (`res/color-night/m3_surface*.xml`) take their lightness
 * (`android:lStar`) from theme attributes, so the overlay [R.style.ThemeOverlay_DroidCar_PureBlack] lowers them to black
 * without touching any layout. Light mode never reads those attributes. Applied in `onCreate` before `setContentView`.
 * The car-side screens keep their own dark design and wallpaper.
 */
object PhoneTheme {
    private const val PREFS = "settings"
    private const val KEY = "pure_black"

    fun pureBlack(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setPureBlack(
        context: Context,
        enabled: Boolean,
    ) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY, enabled)
            .apply()
    }

    fun isNight(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** Call before `setContentView`. */
    fun apply(activity: Activity) {
        if (pureBlack(activity)) activity.theme.applyStyle(R.style.ThemeOverlay_DroidCar_PureBlack, true)
    }
}

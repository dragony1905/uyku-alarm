package com.dragony.uykualarm.ui

import android.app.Activity
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import com.dragony.uykualarm.data.UykuPrefs
import com.dragony.uykualarm.R

/** Maps the shared [UykuPrefs] choices (look and accent) to Uyku's theme overlays. */
internal object UykuTheme {

    private fun accentOverlay(id: String): Int = when (id) {
        "ocean" -> R.style.ThemeOverlay_Uyku_Ocean
        "teal" -> R.style.ThemeOverlay_Uyku_Teal
        "lavender" -> R.style.ThemeOverlay_Uyku_Lavender
        "rose" -> R.style.ThemeOverlay_Uyku_Rose
        "sunset" -> R.style.ThemeOverlay_Uyku_Sunset
        else -> R.style.ThemeOverlay_Uyku_Night
    }

    /** Call before super.onCreate so the views are inflated with the right colors. */
    fun apply(activity: Activity) {
        val theme = activity.theme
        theme.applyStyle(accentOverlay(UykuPrefs.accent(activity)), true)
        when (UykuPrefs.themeMode(activity)) {
            "black" -> theme.applyStyle(R.style.ThemeOverlay_Uyku_Black, true)
            "white" -> theme.applyStyle(R.style.ThemeOverlay_Uyku_White, true)
        }
    }
}

/**
 * Base for Uyku's screens: applies the accent / plain overlays, draws edge-to-edge, and
 * recreates itself when the look was changed in Settings.
 */
abstract class UykuBaseActivity : AppCompatActivity() {

    private var themeStamp: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        UykuTheme.apply(this)
        themeStamp = UykuPrefs.stamp(this)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            val light = !uykuIsNight()
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }

    override fun onResume() {
        super.onResume()
        val now = UykuPrefs.stamp(this)
        if (themeStamp != null && themeStamp != now) {
            themeStamp = now
            recreate()
        }
    }
}

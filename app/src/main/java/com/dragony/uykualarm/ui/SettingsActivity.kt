package com.dragony.uykualarm.ui

import android.Manifest
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import android.provider.Settings
import android.text.TextUtils
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.dragony.uykualarm.R
import com.dragony.uykualarm.alarm.UykuNotifier
import com.dragony.uykualarm.alarm.UykuScheduler
import com.dragony.uykualarm.data.UykuDays
import com.dragony.uykualarm.data.UykuPrefs
import com.dragony.uykualarm.data.UykuStore
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Settings of the sleep & alarm app, laid out like iOS Settings: grouped Liquid Glass cards for
 * the look (theme mode + accent), the alarm (gentle wake-up, snooze, sound, auto stop, ending the
 * night), the bedtime reminder and sleep goal, the permissions alarms need to ring, language,
 * data (delete sleep history) and about.
 *
 * Every change to an alarm or bedtime setting is followed by [UykuScheduler.rescheduleAll].
 */
class SettingsActivity : UykuBaseActivity() {

    private var resetDialog: Dialog? = null
    private var recreatePending = false

    /** Each row's hairline above it, so a hidden row can take its line with it. */
    private val hairlines = HashMap<View, View>()

    // Values shown on rows, refreshed after a change
    private var soundValue: TextView? = null
    private var bedtimeValue: TextView? = null
    private var daysValue: TextView? = null
    private var beforeValue: TextView? = null
    private var goalValue: TextView? = null
    private var bedtimeDetails: LinearLayout? = null
    private val dayPills = ArrayList<TextView>()

    // Permissions
    private var notificationValue: TextView? = null
    private var exactRow: View? = null
    private var exactValue: TextView? = null
    private var fullScreenRow: View? = null
    private var fullScreenValue: TextView? = null

    /** The phone's ringtone picker, limited to alarm sounds. */
    private val soundPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) onSoundPicked(result.data)
    }

    /** Android 13+: asked when the bedtime reminder is turned on without notification permission. */
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { refreshPermissions() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.uyku_activity_settings)

        val content = findViewById<LinearLayout>(R.id.uyku_set_content)
        val side = uykuDp(20)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.uyku_set_root)) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            content.setPadding(bars.left + side, bars.top, bars.right + side, bars.bottom + uykuDp(28))
            insets
        }

        val back = findViewById<ImageView>(R.id.uyku_set_back)
        back.background = UykuGlass.circle(this)
        back.uykuPressSpring()
        back.setOnClickListener { finish() }

        listOf(
            R.id.uyku_set_card_appearance,
            R.id.uyku_set_card_alarm,
            R.id.uyku_set_card_bedtime,
            R.id.uyku_set_card_permissions,
            R.id.uyku_set_card_language,
            R.id.uyku_set_card_data,
            R.id.uyku_set_card_about,
        ).forEach { id ->
            findViewById<View>(id).apply {
                background = UykuGlass.card(this@SettingsActivity, CARD_RADIUS)
                clipToOutline = true
            }
        }
        findViewById<View>(R.id.uyku_set_appearance_divider).setBackgroundColor(hairlineColor())

        buildThemeTiles()
        buildSwatches()
        buildAlarmRows()
        buildBedtimeRows()
        buildPermissionRows()
        buildLanguage()
        buildDataRows()
        buildAboutRows()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
    }

    override fun onDestroy() {
        resetDialog?.setOnDismissListener(null)
        resetDialog?.dismiss()
        resetDialog = null
        super.onDestroy()
    }

    /** Remembers that a recreate is on its way (AppCompat may start one for a light/dark switch). */
    override fun recreate() {
        recreatePending = true
        super.recreate()
    }

    /** Alarms and the bedtime reminder follow the settings at once. */
    private fun reschedule() {
        try {
            UykuScheduler.rescheduleAll(this)
        } catch (e: Exception) {
            // Never let a scheduling problem close Settings; the next app start tries again.
        }
    }

    /* ---------------- Appearance: theme mode ---------------- */

    private fun themeLabel(mode: String): Int = when (mode) {
        UykuPrefs.MODE_LIGHT -> R.string.uyku_set_theme_light
        UykuPrefs.MODE_DARK -> R.string.uyku_set_theme_dark
        UykuPrefs.MODE_BLACK -> R.string.uyku_set_theme_black
        UykuPrefs.MODE_WHITE -> R.string.uyku_set_theme_white
        else -> R.string.uyku_set_theme_system
    }

    private fun buildThemeTiles() {
        val row = findViewById<LinearLayout>(R.id.uyku_set_theme_tiles)
        row.removeAllViews()
        val current = UykuPrefs.themeMode(this)
        val accent = uykuColor(R.attr.uyku_accent, Color.BLUE)
        val accent2 = uykuColor(R.attr.uyku_accent2, accent)
        val muted = uykuColor(R.attr.uyku_textMuted, Color.GRAY)
        UykuPrefs.modes.forEach { mode ->
            val selected = mode == current
            val tile = layoutInflater.inflate(R.layout.uyku_item_theme_tile, row, false)
            tile.findViewById<View>(R.id.uyku_set_tile_ring).background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = uykuDpf(17f)
                setColor(Color.TRANSPARENT)
                setStroke(uykuDp(2), if (selected) accent else Color.TRANSPARENT)
            }
            tile.findViewById<View>(R.id.uyku_set_tile_preview).background =
                ThemePreviewDrawable(mode, accent, accent2, uykuDpf(14f), uykuDpf(1f))
            val name = getString(themeLabel(mode))
            tile.findViewById<TextView>(R.id.uyku_set_tile_label).apply {
                text = name
                setTextColor(if (selected) accent else muted)
                typeface = uykuFont(if (selected) R.font.inter_semibold else R.font.inter_medium)
            }
            tile.contentDescription = if (selected) getString(R.string.uyku_selected, name) else name
            tile.isSelected = selected
            tile.isClickable = true
            tile.isFocusable = true
            announceAsButton(tile)
            tile.uykuPressSpring(0.93f)
            tile.setOnClickListener { pickTheme(mode) }
            row.addView(tile)
        }
    }

    private fun pickTheme(mode: String) {
        if (mode == UykuPrefs.themeMode(this) || recreatePending) return
        val nightBefore = uykuIsNight()
        val nightAfter = when (mode) {
            UykuPrefs.MODE_LIGHT, UykuPrefs.MODE_WHITE -> false
            UykuPrefs.MODE_DARK, UykuPrefs.MODE_BLACK -> true
            else -> systemIsNight()
        }
        // Also switches AppCompat's light/dark mode. When that flips, AppCompat recreates the
        // open screens by itself (on Android 9+ through our recreate(), which sets the flag).
        UykuPrefs.setThemeMode(this, mode)
        if (recreatePending) return
        if (nightBefore == nightAfter || Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) recreate()
    }

    private fun systemIsNight(): Boolean =
        (Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    /* ---------------- Appearance: accent ---------------- */

    private class Swatch(val id: String, @StringRes val label: Int, @ColorInt val c1: Int, @ColorInt val c2: Int)

    private val swatches = listOf(
        Swatch(UykuPrefs.ACCENT_NIGHT, R.string.uyku_set_accent_night, 0xFF6366F1.toInt(), 0xFF8B5CF6.toInt()),
        Swatch(UykuPrefs.ACCENT_OCEAN, R.string.uyku_set_accent_ocean, 0xFF2563EB.toInt(), 0xFF06B6D4.toInt()),
        Swatch(UykuPrefs.ACCENT_TEAL, R.string.uyku_set_accent_teal, 0xFF0D9488.toInt(), 0xFF34D399.toInt()),
        Swatch(UykuPrefs.ACCENT_LAVENDER, R.string.uyku_set_accent_lavender, 0xFF7C3AED.toInt(), 0xFFEC4899.toInt()),
        Swatch(UykuPrefs.ACCENT_ROSE, R.string.uyku_set_accent_rose, 0xFFE11D48.toInt(), 0xFFF472B6.toInt()),
        Swatch(UykuPrefs.ACCENT_SUNSET, R.string.uyku_set_accent_sunset, 0xFFEA580C.toInt(), 0xFFF59E0B.toInt()),
    )

    private fun buildSwatches() {
        val row = findViewById<LinearLayout>(R.id.uyku_set_swatches)
        row.removeAllViews()
        val current = UykuPrefs.accent(this)
        swatches.firstOrNull { it.id == current }?.let {
            findViewById<TextView>(R.id.uyku_set_accent_name).setText(it.label)
        }
        val size = uykuDp(42)
        swatches.forEach { s ->
            val selected = s.id == current
            val cell = FrameLayout(this)
            cell.layoutParams = LinearLayout.LayoutParams(0, uykuDp(52), 1f)

            val dot = FrameLayout(this)
            dot.layoutParams = FrameLayout.LayoutParams(size, size, Gravity.CENTER)
            val fill = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(s.c1, s.c2)).apply {
                shape = GradientDrawable.OVAL
                setStroke(uykuDp(1), 0x33FFFFFF)
            }
            dot.background = if (selected) {
                val ring = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                    setStroke(uykuDp(2), s.c1)
                }
                LayerDrawable(arrayOf<Drawable>(ring, fill)).apply {
                    val i = uykuDp(5)
                    setLayerInset(1, i, i, i, i)
                }
            } else {
                LayerDrawable(arrayOf<Drawable>(fill)).apply {
                    val i = uykuDp(3)
                    setLayerInset(0, i, i, i, i)
                }
            }
            if (selected) {
                val tick = ImageView(this)
                tick.layoutParams = FrameLayout.LayoutParams(uykuDp(18), uykuDp(18), Gravity.CENTER)
                tick.setImageResource(R.drawable.uyku_ic_tick)
                tick.imageTintList = ColorStateList.valueOf(Color.WHITE)
                tick.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                dot.addView(tick)
            }
            val name = getString(s.label)
            dot.contentDescription = if (selected) getString(R.string.uyku_selected, name) else name
            dot.isSelected = selected
            dot.isClickable = true
            dot.isFocusable = true
            announceAsButton(dot)
            dot.uykuPressSpring(0.86f)
            dot.setOnClickListener {
                if (s.id == UykuPrefs.accent(this) || recreatePending) return@setOnClickListener
                UykuPrefs.setAccent(this, s.id)
                recreate()
            }
            cell.addView(dot)
            row.addView(cell)
        }
    }

    /* ---------------- Alarm ---------------- */

    private fun buildAlarmRows() {
        val card = findViewById<LinearLayout>(R.id.uyku_set_card_alarm)

        val fades = UykuStore.fadeChoices
        addSegmentRow(
            card, R.drawable.uyku_ic_set_fade, R.string.uyku_set_fade, R.string.uyku_set_fade_sub, ORANGE,
            fades.map { secondsLabel(it) }, fades.indexOf(UykuStore.fadeSeconds(this)),
        ) { i ->
            UykuStore.setFadeSeconds(this, fades[i])
            reschedule()
        }

        val snoozes = UykuStore.snoozeChoices
        addSegmentRow(
            card, R.drawable.uyku_ic_set_snooze, R.string.uyku_set_snooze, R.string.uyku_set_snooze_sub, INDIGO,
            snoozes.map { getString(R.string.uyku_minutes_only, it) }, snoozes.indexOf(UykuStore.snoozeMinutes(this)),
        ) { i ->
            UykuStore.setSnoozeMinutes(this, snoozes[i])
            reschedule()
        }

        soundValue = addValueRow(card, R.drawable.uyku_ic_set_music, R.string.uyku_set_sound, PINK) { pickSound() }
            .apply {
                maxWidth = uykuDp(150)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        showSound()

        val stops = UykuStore.autoStopChoices
        addSegmentRow(
            card, R.drawable.uyku_ic_set_hourglass, R.string.uyku_set_auto_stop, R.string.uyku_set_auto_stop_sub,
            GRAY, stops.map { getString(R.string.uyku_minutes_only, it) },
            stops.indexOf(UykuStore.autoStopMinutes(this)),
        ) { i ->
            UykuStore.setAutoStopMinutes(this, stops[i])
            reschedule()
        }

        addSwitchRow(
            card, R.drawable.uyku_ic_set_bed, R.string.uyku_set_end_session, R.string.uyku_set_end_session_sub,
            UykuStore.endSessionOnDismiss(this), GREEN,
        ) {
            UykuStore.setEndSessionOnDismiss(this, it)
            reschedule()
        }
    }

    private fun secondsLabel(seconds: Int): String =
        if (seconds < 60) getString(R.string.uyku_set_seconds, seconds)
        else getString(R.string.uyku_minutes_only, seconds / 60)

    private fun showSound() {
        soundValue?.text = UykuStore.soundName(this).ifBlank { getString(R.string.uyku_set_sound_default) }
    }

    private fun pickSound() {
        val current = UykuStore.soundUri(this)
        val existing: Uri = if (current.isBlank()) Settings.System.DEFAULT_ALARM_ALERT_URI else Uri.parse(current)
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, getString(R.string.uyku_set_sound))
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, Settings.System.DEFAULT_ALARM_ALERT_URI)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, existing)
        try {
            soundPicker.launch(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.uyku_set_open_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun onSoundPicked(data: Intent?) {
        val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        }
        val isDefault = uri == null || uri == Settings.System.DEFAULT_ALARM_ALERT_URI ||
            RingtoneManager.isDefault(uri)
        if (isDefault || uri == null) {
            UykuStore.setSound(this, "", "")
        } else {
            val title = try {
                RingtoneManager.getRingtone(this, uri)?.getTitle(this).orEmpty()
            } catch (e: Exception) {
                ""
            }
            UykuStore.setSound(this, uri.toString(), title)
        }
        showSound()
        reschedule()
    }

    /* ---------------- Bedtime ---------------- */

    private val dayLabels = intArrayOf(
        R.string.uyku_day_mon, R.string.uyku_day_tue, R.string.uyku_day_wed, R.string.uyku_day_thu,
        R.string.uyku_day_fri, R.string.uyku_day_sat, R.string.uyku_day_sun,
    )

    private fun buildBedtimeRows() {
        val card = findViewById<LinearLayout>(R.id.uyku_set_card_bedtime)
        addSwitchRow(
            card, R.drawable.uyku_ic_moon, R.string.uyku_set_bedtime_on, R.string.uyku_set_bedtime_on_sub,
            UykuStore.bedtimeOn(this), INDIGO,
        ) { on ->
            UykuStore.setBedtimeOn(this, on)
            reschedule()
            showBedtimeDetails(on, animate = true)
            if (on) askNotificationPermission()
        }

        // The rows below only matter while the reminder is on.
        val details = LinearLayout(this)
        details.orientation = LinearLayout.VERTICAL
        details.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        card.addView(details)
        addHairline(details)
        bedtimeDetails = details

        bedtimeValue = addValueRow(details, R.drawable.uyku_ic_clock, R.string.uyku_set_bedtime, BLUE) {
            UykuSheet.time(
                this, getString(R.string.uyku_set_bedtime),
                UykuStore.bedtimeHour(this), UykuStore.bedtimeMinute(this),
            ) { h, m ->
                UykuStore.setBedtime(this, h, m)
                showBedtimeValues()
                reschedule()
            }
        }

        daysValue = addRow(details, R.drawable.uyku_ic_set_calendar, R.string.uyku_set_days, 0, RED)
            .let { row ->
                row.setPadding(row.paddingLeft, row.paddingTop, row.paddingRight, uykuDp(6))
                row.findViewById<TextView>(R.id.uyku_set_row_value).apply { visibility = View.VISIBLE }
            }
        buildDayPills(details)

        beforeValue = addValueRow(details, R.drawable.uyku_ic_bell, R.string.uyku_set_before, ORANGE) {
            val choices = UykuStore.beforeChoices
            UykuSheet.choose(
                this, getString(R.string.uyku_set_before), choices.map { beforeLabel(it) },
                choices.indexOf(UykuStore.bedtimeBefore(this)).coerceAtLeast(0),
            ) { i ->
                UykuStore.setBedtimeBefore(this, choices[i.coerceIn(0, choices.size - 1)])
                showBedtimeValues()
                reschedule()
            }
        }

        goalValue = addValueRow(
            card, R.drawable.uyku_ic_set_target, R.string.uyku_set_goal, GREEN, R.string.uyku_set_goal_sub,
        ) {
            val goals = GOAL_CHOICES
            UykuSheet.choose(
                this, getString(R.string.uyku_set_goal), goals.map { durationLabel(it) },
                goals.indexOf(UykuStore.goalMinutes(this)).let { if (it < 0) goals.indexOf(480) else it },
            ) { i ->
                UykuStore.setGoalMinutes(this, goals[i.coerceIn(0, goals.size - 1)])
                showBedtimeValues()
                reschedule()
            }
        }

        showBedtimeValues()
        showBedtimeDetails(UykuStore.bedtimeOn(this), animate = false)
    }

    private fun buildDayPills(parent: LinearLayout) {
        val strip = LinearLayout(this)
        strip.orientation = LinearLayout.HORIZONTAL
        strip.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            marginStart = uykuDp(52)
            marginEnd = uykuDp(10)
            bottomMargin = uykuDp(12)
        }
        val locale = resources.configuration.locales.get(0) ?: Locale.getDefault()
        dayPills.clear()
        UykuDays.order.forEachIndexed { i, day ->
            val cell = FrameLayout(this)
            cell.layoutParams = LinearLayout.LayoutParams(0, uykuDp(42), 1f)
            val pill = TextView(this)
            pill.layoutParams = FrameLayout.LayoutParams(uykuDp(36), uykuDp(36), Gravity.CENTER)
            pill.gravity = Gravity.CENTER
            pill.includeFontPadding = false
            pill.maxLines = 1
            pill.textSize = 11.5f
            pill.typeface = uykuFont(R.font.inter_semibold)
            pill.text = getString(dayLabels[i])
            pill.tag = day.getDisplayName(TextStyle.FULL, locale)
            pill.isClickable = true
            pill.isFocusable = true
            announceAsButton(pill)
            pill.uykuPressSpring(0.86f)
            pill.setOnClickListener { toggleDay(i, pill) }
            cell.addView(pill)
            strip.addView(cell)
            dayPills.add(pill)
        }
        parent.addView(strip)
    }

    private fun toggleDay(index: Int, pill: View) {
        val next = UykuStore.bedtimeDays(this) xor (1 shl index)
        if (next and UykuDays.EVERY_DAY == 0) {
            Toast.makeText(this, R.string.uyku_set_days_min, Toast.LENGTH_SHORT).show()
            return
        }
        pill.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        UykuStore.setBedtimeDays(this, next)
        showBedtimeValues()
        reschedule()
    }

    private fun showBedtimeValues() {
        bedtimeValue?.text = String.format(
            Locale.ROOT, "%02d:%02d", UykuStore.bedtimeHour(this), UykuStore.bedtimeMinute(this),
        )
        beforeValue?.text = beforeLabel(UykuStore.bedtimeBefore(this))
        goalValue?.text = durationLabel(UykuStore.goalMinutes(this))

        val days = UykuStore.bedtimeDays(this)
        daysValue?.text = when (days) {
            UykuDays.EVERY_DAY -> getString(R.string.uyku_days_every)
            UykuDays.WEEKDAYS -> getString(R.string.uyku_days_weekdays)
            UykuDays.WEEKEND -> getString(R.string.uyku_days_weekend)
            else -> dayLabels.indices.filter { days and (1 shl it) != 0 }.joinToString(", ") { getString(dayLabels[it]) }
        }
        val accent = uykuColor(R.attr.uyku_accent, Color.BLUE)
        val accent2 = uykuColor(R.attr.uyku_accent2, accent)
        val text = uykuColor(R.attr.uyku_textPrimary, Color.BLACK)
        dayPills.forEachIndexed { i, pill ->
            val on = days and (1 shl i) != 0
            pill.background = if (on) {
                GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(accent, accent2)).apply {
                    shape = GradientDrawable.OVAL
                    setStroke(uykuDp(1), 0x33FFFFFF)
                }
            } else {
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(uykuColor(R.attr.uyku_trackFill, 0x1F000000))
                    setStroke(uykuDp(1), uykuColor(R.attr.uyku_glassStroke, Color.TRANSPARENT))
                }
            }
            pill.setTextColor(if (on) Color.WHITE else text)
            pill.isSelected = on
            val name = pill.tag as? String ?: pill.text.toString()
            pill.contentDescription = if (on) getString(R.string.uyku_selected, name) else name
        }
    }

    private fun showBedtimeDetails(show: Boolean, animate: Boolean) {
        val details = bedtimeDetails ?: return
        val target = if (show) View.VISIBLE else View.GONE
        if (details.visibility == target) return
        if (animate) {
            TransitionManager.beginDelayedTransition(
                findViewById<ViewGroup>(R.id.uyku_set_content),
                AutoTransition().setDuration(240L),
            )
        }
        details.visibility = target
    }

    private fun beforeLabel(minutes: Int): String = when {
        minutes <= 0 -> getString(R.string.uyku_set_before_at)
        minutes == 60 -> getString(R.string.uyku_set_before_hour)
        else -> getString(R.string.uyku_set_before_min, minutes)
    }

    private fun durationLabel(minutes: Int): String {
        val h = minutes / 60
        val m = minutes % 60
        return if (m == 0) getString(R.string.uyku_hours_only, h) else getString(R.string.uyku_hours_minutes, h, m)
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) return
        try {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } catch (e: Exception) {
            // The Notifications row below still opens the system screen.
        }
    }

    /* ---------------- Permissions alarms need ---------------- */

    private fun buildPermissionRows() {
        val card = findViewById<LinearLayout>(R.id.uyku_set_card_permissions)

        notificationValue = addValueRow(
            card, R.drawable.uyku_ic_bell, R.string.uyku_set_notifications, RED, R.string.uyku_set_notifications_sub,
        ) {
            openFirst(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
                appDetailsIntent(),
                Intent(Settings.ACTION_SETTINGS),
            )
        }

        exactValue = addValueRow(
            card, R.drawable.uyku_ic_set_alarm_clock, R.string.uyku_set_exact, ORANGE, R.string.uyku_set_exact_sub,
        ) {
            val intent = UykuScheduler.exactAlarmSettingsIntent(this)
            if (intent != null) openFirst(intent, appDetailsIntent()) else refreshPermissions()
        }
        exactRow = rowOf(exactValue)

        fullScreenValue = addValueRow(
            card, R.drawable.uyku_ic_set_fullscreen, R.string.uyku_set_fullscreen, BLUE,
            R.string.uyku_set_fullscreen_sub,
        ) {
            val intent = UykuNotifier.fullScreenSettingsIntent(this)
            if (intent != null) openFirst(intent, appDetailsIntent()) else refreshPermissions()
        }
        fullScreenRow = rowOf(fullScreenValue)

        refreshPermissions()
    }

    /** The row a value TextView sits in (its direct parent). */
    private fun rowOf(value: TextView?): View? = value?.parent as? View

    private fun appDetailsIntent(): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))

    private fun refreshPermissions() {
        showPermission(notificationValue, safe { UykuNotifier.canPost(this) })

        val exactNeeded = safe { UykuScheduler.exactAlarmSettingsIntent(this) != null }
        setRowVisible(exactRow, exactNeeded)
        if (exactNeeded) showPermission(exactValue, safe { UykuScheduler.canScheduleExact(this) })

        val fullNeeded = safe { UykuNotifier.fullScreenSettingsIntent(this) != null }
        setRowVisible(fullScreenRow, fullNeeded)
        if (fullNeeded) showPermission(fullScreenValue, safe { UykuNotifier.canFullScreen(this) })
    }

    private inline fun safe(block: () -> Boolean): Boolean =
        try {
            block()
        } catch (e: Exception) {
            false
        }

    private fun showPermission(value: TextView?, allowed: Boolean) {
        value ?: return
        value.setText(if (allowed) R.string.uyku_set_allowed else R.string.uyku_set_not_allowed)
        value.setTextColor(if (allowed) uykuColor(R.attr.uyku_textMuted, Color.GRAY) else RED)
    }

    private fun setRowVisible(row: View?, visible: Boolean) {
        row ?: return
        val v = if (visible) View.VISIBLE else View.GONE
        row.visibility = v
        hairlines[row]?.visibility = v
    }

    /* ---------------- Language ---------------- */

    private fun buildLanguage() {
        val seg = findViewById<UykuSegmentedControl>(R.id.uyku_set_language)
        val langs = UykuPrefs.languages
        seg.setSegments(
            listOf(
                getString(R.string.uyku_set_lang_system),
                getString(R.string.uyku_set_lang_tr),
                getString(R.string.uyku_set_lang_en),
            )
        )
        seg.setSelectedIndex(langs.indexOf(UykuPrefs.language(this)).coerceAtLeast(0))
        seg.setOnSegmentSelectedListener { i ->
            val lang = langs.getOrElse(i) { "" }
            if (lang == UykuPrefs.language(this)) return@setOnSegmentSelectedListener
            // Channel names follow the new language right away.
            try {
                UykuNotifier.createChannels(localized(lang))
            } catch (e: Exception) {
                // Channels are created again on the next app start.
            }
            // Let the thumb finish its slide before the screens are recreated.
            seg.postDelayed({
                if (!isFinishing && !isDestroyed) UykuPrefs.setLanguage(this, lang)
            }, 260L)
        }
    }

    /** The application context with [lang] ("" = the phone's languages). */
    private fun localized(lang: String): Context {
        val locales = if (lang.isBlank()) Resources.getSystem().configuration.locales
        else LocaleList.forLanguageTags(lang)
        val config = Configuration(applicationContext.resources.configuration)
        config.setLocales(locales)
        return applicationContext.createConfigurationContext(config)
    }

    /* ---------------- Data ---------------- */

    private fun buildDataRows() {
        val card = findViewById<LinearLayout>(R.id.uyku_set_card_data)
        val row = addRow(card, R.drawable.uyku_ic_trash, R.string.uyku_set_reset, 0, RED)
        row.findViewById<TextView>(R.id.uyku_set_row_title).setTextColor(RED)
        makeTappable(row) { confirmReset() }
    }

    private fun confirmReset() {
        if (resetDialog?.isShowing == true) return
        val root = layoutInflater.inflate(R.layout.uyku_dialog_confirm, FrameLayout(this), false)
        val card = root.findViewById<View>(R.id.uyku_set_dialog_card)
        val radius = 28f
        val solid = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = uykuDpf(radius)
            setColor(uykuColor(android.R.attr.colorBackground, Color.WHITE))
        }
        card.background = LayerDrawable(arrayOf(solid, UykuGlass.card(this, radius)))
        root.findViewById<View>(R.id.uyku_set_dialog_icon).background = UykuGlass.iconTile(this, RED, 26f)

        val cancel = root.findViewById<TextView>(R.id.uyku_set_dialog_cancel)
        cancel.background = UykuGlass.pill(this)
        val delete = root.findViewById<TextView>(R.id.uyku_set_dialog_delete)
        delete.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = uykuDpf(999f)
            setColor(RED)
        }
        listOf(cancel, delete).forEach {
            announceAsButton(it)
            it.uykuPressSpring(0.95f)
        }

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(root)
        dialog.setCanceledOnTouchOutside(true)
        cancel.setOnClickListener { dialog.dismiss() }
        delete.setOnClickListener {
            UykuStore.resetHistory(this)
            dialog.dismiss()
            Toast.makeText(this, R.string.uyku_set_reset_done, Toast.LENGTH_SHORT).show()
        }
        dialog.setOnDismissListener { resetDialog = null }
        resetDialog = dialog
        dialog.show()
        dialog.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.CENTER)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(if (uykuIsNight()) 0.55f else 0.32f)
        }
        card.alpha = 0f
        card.scaleX = 0.9f
        card.scaleY = 0.9f
        card.animate()
            .alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(320L)
            .setInterpolator(OvershootInterpolator(1.3f))
            .start()
    }

    /* ---------------- About ---------------- */

    private fun buildAboutRows() {
        val card = findViewById<LinearLayout>(R.id.uyku_set_card_about)
        val version = addRow(card, R.drawable.uyku_ic_info, R.string.uyku_set_version, 0, GRAY)
        version.findViewById<TextView>(R.id.uyku_set_row_value).apply {
            text = appVersion()
            visibility = View.VISIBLE
        }
        val source = addRow(card, R.drawable.uyku_ic_code, R.string.uyku_set_source, R.string.uyku_set_source_sub, GRAY)
        showChevron(source)
        makeTappable(source) {
            openFirst(Intent(Intent.ACTION_VIEW, Uri.parse(SOURCE_URL)))
        }
    }

    @Suppress("DEPRECATION")
    private fun appVersion(): String =
        try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: ""
        } catch (e: Exception) {
            ""
        }

    /* ---------------- Rows ---------------- */

    private fun hairlineColor(): Int = uykuAlpha(uykuColor(R.attr.uyku_textPrimary, Color.BLACK), 0.10f)

    /** A thin inset separator line, as between iOS Settings rows. */
    private fun addHairline(card: LinearLayout): View {
        val line = View(this)
        val h = (resources.displayMetrics.density * 0.6f).roundToInt().coerceAtLeast(1)
        line.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h).apply {
            marginStart = uykuDp(58)
        }
        line.setBackgroundColor(hairlineColor())
        line.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        card.addView(line)
        return line
    }

    /** Adds a row (with a hairline above it when it isn't the first) and returns it. */
    private fun addRow(
        card: LinearLayout,
        @DrawableRes icon: Int,
        @StringRes title: Int,
        @StringRes subtitle: Int = 0,
        @ColorInt tint: Int = uykuColor(R.attr.uyku_accent, Color.BLUE),
    ): View {
        val line = if (card.childCount > 0) addHairline(card) else null
        val row = layoutInflater.inflate(R.layout.uyku_item_setting_row, card, false)
        // iOS Settings look: a solid colored tile with a white glyph, readable in every theme
        row.findViewById<View>(R.id.uyku_set_row_tile).background = GradientDrawable().apply {
            cornerRadius = uykuDpf(9f)
            setColor(tint)
        }
        row.findViewById<ImageView>(R.id.uyku_set_row_icon).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
        }
        row.findViewById<TextView>(R.id.uyku_set_row_title).setText(title)
        if (subtitle != 0) {
            row.findViewById<TextView>(R.id.uyku_set_row_subtitle).apply {
                setText(subtitle)
                visibility = View.VISIBLE
            }
        }
        card.addView(row)
        if (line != null) hairlines[row] = line
        return row
    }

    /** A tappable row with a value and a chevron on the right; returns the value view. */
    private fun addValueRow(
        card: LinearLayout,
        @DrawableRes icon: Int,
        @StringRes title: Int,
        @ColorInt tint: Int,
        @StringRes subtitle: Int = 0,
        onTap: () -> Unit,
    ): TextView {
        val row = addRow(card, icon, title, subtitle, tint)
        showChevron(row)
        makeTappable(row, onTap)
        return row.findViewById<TextView>(R.id.uyku_set_row_value).apply { visibility = View.VISIBLE }
    }

    /** A row with a [UykuSegmentedControl] under its texts, for a few short choices. */
    private fun addSegmentRow(
        card: LinearLayout,
        @DrawableRes icon: Int,
        @StringRes title: Int,
        @StringRes subtitle: Int,
        @ColorInt tint: Int,
        labels: List<String>,
        selected: Int,
        onPick: (Int) -> Unit,
    ) {
        val row = addRow(card, icon, title, subtitle, tint)
        row.setPadding(row.paddingLeft, row.paddingTop, row.paddingRight, uykuDp(8))
        val seg = UykuSegmentedControl(this)
        seg.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, uykuDp(36)).apply {
            marginStart = uykuDp(58)
            marginEnd = uykuDp(14)
            bottomMargin = uykuDp(14)
        }
        seg.setSegments(labels)
        seg.setSelectedIndex(selected.coerceAtLeast(0))
        seg.setOnSegmentSelectedListener { i -> if (i in labels.indices) onPick(i) }
        card.addView(seg)
    }

    private fun showChevron(row: View) {
        row.findViewById<View>(R.id.uyku_set_row_chevron).visibility = View.VISIBLE
    }

    private fun pressedBackground(): Drawable = StateListDrawable().apply {
        setEnterFadeDuration(60)
        setExitFadeDuration(240)
        addState(
            intArrayOf(android.R.attr.state_pressed),
            ColorDrawable(uykuColor(R.attr.uyku_glassPressed, 0x14000000)),
        )
        addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
    }

    /** Whole-row action: pressed highlight, a soft spring and TalkBack reads it as a button. */
    private fun makeTappable(row: View, onTap: () -> Unit) {
        row.background = pressedBackground()
        row.isClickable = true
        row.isFocusable = true
        announceAsButton(row)
        row.uykuPressSpring(0.98f)
        row.setOnClickListener { onTap() }
    }

    /** A row with a trailing [UykuSwitch]; tapping anywhere on the row flips it. */
    private fun addSwitchRow(
        card: LinearLayout,
        @DrawableRes icon: Int,
        @StringRes title: Int,
        @StringRes subtitle: Int,
        checked: Boolean,
        @ColorInt tint: Int,
        onChange: (Boolean) -> Unit,
    ): View {
        val row = addRow(card, icon, title, subtitle, tint)
        val sw = row.findViewById<UykuSwitch>(R.id.uyku_set_row_switch)
        sw.visibility = View.VISIBLE
        sw.setChecked(checked, false)
        sw.contentDescription = getString(title)
        sw.onCheckedChange = onChange
        row.background = pressedBackground()
        row.uykuPressSpring(0.98f)
        row.setOnClickListener { sw.performClick() }
        // TalkBack goes to the texts and the switch itself, not the row.
        row.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        return row
    }

    private fun announceAsButton(v: View) {
        ViewCompat.setAccessibilityDelegate(v, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Button::class.java.name
            }
        })
    }

    /** Starts the first intent some app can handle. */
    private fun openFirst(vararg intents: Intent) {
        for (intent in intents) {
            try {
                startActivity(intent)
                return
            } catch (e: ActivityNotFoundException) {
                // try the next one
            } catch (e: SecurityException) {
                // try the next one
            }
        }
        Toast.makeText(this, R.string.uyku_set_open_failed, Toast.LENGTH_SHORT).show()
    }

    /* ---------------- Theme preview tile ---------------- */

    /** A mini phone screen for one theme mode: background, a title line, a card and an accent bar. */
    private class ThemePreviewDrawable(
        private val mode: String,
        @ColorInt private val accent: Int,
        @ColorInt private val accent2: Int,
        private val radius: Float,
        private val unit: Float,
    ) : Drawable() {

        private class Look(val top: Int, val bottom: Int, val card: Int, val line: Int, val border: Int)

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val clip = Path()
        private val half = Path()

        private val light = Look(0xFFF5F7FC.toInt(), 0xFFE2E7F2.toInt(), 0xE6FFFFFF.toInt(), 0x330B0C12, 0x1F000000)
        private val dark = Look(0xFF1A1D29.toInt(), 0xFF05060A.toInt(), 0x2EFFFFFF, 0x59FFFFFF, 0x2EFFFFFF)

        private fun look(): Look = when (mode) {
            UykuPrefs.MODE_LIGHT -> light
            UykuPrefs.MODE_DARK -> dark
            UykuPrefs.MODE_BLACK -> Look(0xFF000000.toInt(), 0xFF000000.toInt(), 0xFF1C1C1E.toInt(), 0x59FFFFFF, 0x38FFFFFF)
            UykuPrefs.MODE_WHITE -> Look(0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0xFFF2F2F7.toInt(), 0x26000000, 0x24000000)
            else -> Look(0, 0, 0x99FFFFFF.toInt(), 0x66808080, 0x24000000)
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val l = b.left.toFloat()
            val t = b.top.toFloat()
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            val lk = look()

            val save = canvas.save()
            rect.set(l, t, l + w, t + h)
            clip.reset()
            clip.addRoundRect(rect, radius, radius, Path.Direction.CW)
            canvas.clipPath(clip)

            paint.style = Paint.Style.FILL
            if (mode == UykuPrefs.MODE_SYSTEM) {
                // Light in the upper-left half, dark in the lower-right half.
                paint.shader = LinearGradient(l, t, l, t + h, light.top, light.bottom, Shader.TileMode.CLAMP)
                canvas.drawRect(rect, paint)
                paint.shader = LinearGradient(l, t, l, t + h, dark.top, dark.bottom, Shader.TileMode.CLAMP)
                half.reset()
                half.moveTo(l + w, t)
                half.lineTo(l + w, t + h)
                half.lineTo(l, t + h)
                half.close()
                canvas.drawPath(half, paint)
            } else {
                paint.shader = LinearGradient(l, t, l, t + h, lk.top, lk.bottom, Shader.TileMode.CLAMP)
                canvas.drawRect(rect, paint)
            }
            paint.shader = null

            val pad = 7f * unit
            // Title line
            paint.color = lk.line
            rect.set(l + pad, t + 11f * unit, l + pad + w * 0.42f, t + 15f * unit)
            canvas.drawRoundRect(rect, 2f * unit, 2f * unit, paint)
            // Card
            paint.color = lk.card
            rect.set(l + pad - unit, t + h * 0.32f, l + w - pad + unit, t + h * 0.62f)
            canvas.drawRoundRect(rect, 6f * unit, 6f * unit, paint)
            // Accent button
            paint.shader = LinearGradient(l + pad, t, l + w - pad, t, accent, accent2, Shader.TileMode.CLAMP)
            rect.set(l + pad, t + h - pad - 10f * unit, l + w - pad, t + h - pad)
            canvas.drawRoundRect(rect, 5f * unit, 5f * unit, paint)
            paint.shader = null
            canvas.restoreToCount(save)

            // Hairline border so every preview stands out on any background
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = unit
            paint.color = lk.border
            val i = unit / 2f
            rect.set(l + i, t + i, l + w - i, t + h - i)
            canvas.drawRoundRect(rect, radius - i, radius - i, paint)
            paint.style = Paint.Style.FILL
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private companion object {
        const val CARD_RADIUS = 22f
        const val SOURCE_URL = "https://github.com/dragony1905/uyku-alarm"

        // iOS system colors for the row tiles
        const val RED = 0xFFFF3B30.toInt()
        const val ORANGE = 0xFFFF9500.toInt()
        const val GREEN = 0xFF34C759.toInt()
        const val BLUE = 0xFF007AFF.toInt()
        const val INDIGO = 0xFF5856D6.toInt()
        const val PINK = 0xFFFF2D55.toInt()
        const val GRAY = 0xFF8E8E93.toInt()

        /** Sleep goal choices: 4 h to 12 h in 30 minute steps. */
        val GOAL_CHOICES: List<Int> = (240..720 step 30).toList()
    }
}

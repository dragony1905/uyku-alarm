package com.dragony.uykualarm.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import com.dragony.uykualarm.R
import com.dragony.uykualarm.alarm.UykuNotifier
import com.dragony.uykualarm.alarm.UykuScheduler
import com.dragony.uykualarm.data.UykuAlarm
import com.dragony.uykualarm.data.UykuStore
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

/** Home: next alarm, tonight's plan with Good night / I'm awake, the alarm list and the last 7 nights. */
class MainActivity : UykuBaseActivity() {

    private lateinit var alarmsBox: LinearLayout
    private lateinit var empty: TextView
    private lateinit var nextTime: TextView
    private lateinit var nextSub: TextView
    private lateinit var tonightText: TextView
    private lateinit var tonightSub: TextView
    private lateinit var sessionBtn: View
    private lateinit var sessionIcon: ImageView
    private lateinit var sessionText: TextView
    private lateinit var sessionCancel: TextView
    private lateinit var warn: View
    private lateinit var warnText: TextView
    private lateinit var weekAvg: TextView
    private lateinit var chart: UykuSleepChart
    private lateinit var dateText: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var resumed = false
    private var warnAction: (() -> Unit)? = null

    private val tick = object : Runnable {
        override fun run() {
            renderTop()
            if (resumed) handler.postDelayed(this, 20_000L)
        }
    }

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        renderWarning()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.uyku_activity_main)

        val content = findViewById<View>(R.id.uyku_main_content)
        val basePadBottom = content.paddingBottom
        val fab = findViewById<View>(R.id.uyku_main_fab)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.uyku_main_root)) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            content.updatePadding(
                left = bars.left + uykuDp(20),
                top = bars.top,
                right = bars.right + uykuDp(20),
                bottom = bars.bottom + basePadBottom,
            )
            fab.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                bottomMargin = bars.bottom + uykuDp(22)
                marginEnd = bars.right + uykuDp(22)
            }
            insets
        }

        alarmsBox = findViewById(R.id.uyku_main_alarms)
        empty = findViewById(R.id.uyku_main_empty)
        nextTime = findViewById(R.id.uyku_main_next_time)
        nextSub = findViewById(R.id.uyku_main_next_sub)
        tonightText = findViewById(R.id.uyku_main_tonight_text)
        tonightSub = findViewById(R.id.uyku_main_tonight_sub)
        sessionBtn = findViewById(R.id.uyku_main_session_btn)
        sessionIcon = findViewById(R.id.uyku_main_session_icon)
        sessionText = findViewById(R.id.uyku_main_session_text)
        sessionCancel = findViewById(R.id.uyku_main_session_cancel)
        warn = findViewById(R.id.uyku_main_warn)
        warnText = findViewById(R.id.uyku_main_warn_text)
        weekAvg = findViewById(R.id.uyku_main_week_avg)
        chart = findViewById(R.id.uyku_main_chart)
        dateText = findViewById(R.id.uyku_main_date)

        styleSurfaces()

        findViewById<View>(R.id.uyku_main_settings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        val openHistory = View.OnClickListener { startActivity(Intent(this, HistoryActivity::class.java)) }
        findViewById<View>(R.id.uyku_main_history).setOnClickListener(openHistory)
        findViewById<View>(R.id.uyku_main_week_card).setOnClickListener(openHistory)
        findViewById<View>(R.id.uyku_main_see_all).setOnClickListener(openHistory)
        fab.setOnClickListener { openEditor(-1) }
        findViewById<View>(R.id.uyku_main_next_card).setOnClickListener {
            UykuScheduler.next(this)?.let { openEditor(it.first.id) } ?: openEditor(-1)
        }
        sessionBtn.setOnClickListener { toggleSession() }
        sessionCancel.setOnClickListener {
            UykuStore.cancelSession(this)
            toast(getString(R.string.uyku_main_session_cancelled))
            renderTop()
        }
        findViewById<View>(R.id.uyku_main_warn_fix).setOnClickListener { warnAction?.invoke() }

        chart.emptyText = getString(R.string.uyku_main_chart_empty)
        chart.goalLabel = getString(R.string.uyku_main_goal_label)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        renderAll(animateChart = true)
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 20_000L)
    }

    override fun onPause() {
        resumed = false
        handler.removeCallbacks(tick)
        super.onPause()
    }

    /* ---------------- Look ---------------- */

    private fun styleSurfaces() {
        findViewById<View>(R.id.uyku_main_next_card).background = UykuGlass.card(this, 30f)
        findViewById<View>(R.id.uyku_main_tonight_card).background = UykuGlass.card(this, 26f)
        findViewById<View>(R.id.uyku_main_week_card).background = UykuGlass.card(this, 24f)
        warn.background = UykuGlass.card(this, 22f)
        val accent = uykuColor(R.attr.uyku_accent)
        findViewById<View>(R.id.uyku_main_tonight_tile).background = UykuGlass.iconTile(this, accent, 11f)
        findViewById<ImageView>(R.id.uyku_main_tonight_icon).setColorFilter(accent)
        listOf(R.id.uyku_main_settings, R.id.uyku_main_history).forEach {
            findViewById<View>(it).apply { background = UykuGlass.circle(this@MainActivity); uykuPressSpring(0.9f) }
        }
        findViewById<View>(R.id.uyku_main_fab).apply {
            background = UykuGlass.accentPill(this@MainActivity)
            uykuPressSpring(0.9f)
        }
        findViewById<View>(R.id.uyku_main_warn_fix).apply {
            background = UykuGlass.accentPill(this@MainActivity); uykuPressSpring()
        }
        findViewById<View>(R.id.uyku_main_see_all).apply { background = UykuGlass.pill(this@MainActivity); uykuPressSpring() }
        sessionBtn.background = UykuGlass.accentPill(this)
        sessionBtn.uykuPressSpring()
        sessionCancel.background = UykuGlass.pill(this)
        sessionCancel.uykuPressSpring()
        findViewById<View>(R.id.uyku_main_next_card).uykuPressSpring(0.98f)
    }

    /* ---------------- Render ---------------- */

    private fun renderAll(animateChart: Boolean) {
        renderTop()
        renderAlarms()
        renderWeek(animateChart)
        renderWarning()
    }

    private fun renderTop() {
        val today = LocalDate.now()
        val locale = resources.configuration.locales[0] ?: Locale.getDefault()
        val pattern = DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM")
        dateText.text = java.time.format.DateTimeFormatter.ofPattern(pattern, locale).format(today)

        val next = UykuScheduler.next(this)
        val now = ZonedDateTime.now()
        if (next == null) {
            nextTime.text = getString(R.string.uyku_main_next_none)
            nextTime.textSize = 26f
            nextSub.text = getString(R.string.uyku_main_next_none_sub)
        } else {
            val (alarm, at) = next
            nextTime.textSize = 56f
            nextTime.text = UykuFormat.time(at.hour, at.minute)
            val left = UykuFormat.duration(this, minutesUntil(now, at))
            val snoozed = alarm.snoozeUntil > System.currentTimeMillis() &&
                Math.abs(at.toInstant().toEpochMilli() - alarm.snoozeUntil) < 60_000L
            nextSub.text = when {
                snoozed -> getString(R.string.uyku_main_snoozed, UykuFormat.time(at.hour, at.minute))
                at.toLocalDate() == today || at.toLocalDate() == today.plusDays(1) ->
                    withLabel(alarm, getString(R.string.uyku_main_in, left))
                else -> withLabel(
                    alarm,
                    getString(R.string.uyku_main_in_day, at.dayOfWeek.getDisplayName(TextStyle.FULL, locale), left),
                )
            }
        }
        renderTonight(next, now)
    }

    private fun withLabel(alarm: UykuAlarm, text: String): String =
        if (alarm.label.isBlank()) text else "${alarm.label} · $text"

    private fun minutesUntil(now: ZonedDateTime, at: ZonedDateTime): Int =
        ((Duration.between(now, at).seconds + 59) / 60).toInt().coerceAtLeast(0)

    private fun renderTonight(next: Pair<UykuAlarm, ZonedDateTime>?, now: ZonedDateTime) {
        val sessionStart = UykuStore.sessionStart(this)
        val goal = UykuStore.goalMinutes(this)
        val goalText = UykuFormat.duration(this, goal)
        if (sessionStart > 0L) {
            val start = Instant.ofEpochMilli(sessionStart).atZone(ZoneId.systemDefault())
            tonightText.text = getString(R.string.uyku_main_sleeping, UykuFormat.time(start.hour, start.minute))
            val so = ((System.currentTimeMillis() - sessionStart) / 60_000L).toInt()
            tonightSub.text = getString(R.string.uyku_main_sleeping_for, UykuFormat.duration(this, so))
            tonightSub.visibility = View.VISIBLE
            sessionText.setText(R.string.uyku_main_awake)
            sessionIcon.setImageResource(R.drawable.uyku_ic_sun)
            sessionCancel.visibility = View.VISIBLE
            return
        }
        sessionText.setText(R.string.uyku_main_goodnight)
        sessionIcon.setImageResource(R.drawable.uyku_ic_moon)
        sessionCancel.visibility = View.GONE

        val alarmSoon = next?.takeIf { Duration.between(now, it.second).toHours() < 20 }
        tonightText.text = if (alarmSoon != null) {
            val at = alarmSoon.second
            val bed = at.minusMinutes(goal.toLong())
            if (bed.isBefore(now)) {
                getString(R.string.uyku_main_goal_late, goalText)
            } else {
                getString(
                    R.string.uyku_main_goal_with_alarm,
                    UykuFormat.time(bed.hour, bed.minute), goalText, UykuFormat.time(at.hour, at.minute),
                )
            }
        } else {
            getString(R.string.uyku_main_goal_plain, goalText)
        }
        if (UykuStore.bedtimeOn(this)) {
            tonightSub.text = getString(
                R.string.uyku_main_bedtime_on,
                UykuFormat.time(UykuStore.bedtimeHour(this), UykuStore.bedtimeMinute(this)),
            )
            tonightSub.visibility = View.VISIBLE
        } else {
            tonightSub.visibility = View.GONE
        }
    }

    private fun renderAlarms() {
        alarmsBox.removeAllViews()
        val list = UykuStore.alarms(this)
        empty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        list.forEach { alarmsBox.addView(alarmRow(it)) }
    }

    private fun alarmRow(alarm: UykuAlarm): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UykuGlass.card(this@MainActivity, 24f)
            setPadding(uykuDp(20), uykuDp(14), uykuDp(16), uykuDp(14))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = uykuDp(10) }
            isClickable = true
            isFocusable = true
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val time = TextView(this).apply {
            text = UykuFormat.time(alarm.hour, alarm.minute)
            typeface = uykuFont(R.font.inter_bold)
            textSize = 36f
            letterSpacing = -0.02f
            fontFeatureSettings = "tnum"
            includeFontPadding = false
            setTextColor(uykuColor(R.attr.uyku_textPrimary))
        }
        val daysText = UykuFormat.days(this, alarm.days)
        val sub = TextView(this).apply {
            text = if (alarm.label.isBlank()) daysText else "${alarm.label} · $daysText"
            typeface = uykuFont(R.font.inter_regular)
            textSize = 13f
            includeFontPadding = false
            setTextColor(uykuColor(R.attr.uyku_textMuted))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        texts.addView(time)
        texts.addView(sub, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = uykuDp(6) })
        row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val sw = UykuSwitch(this).apply {
            isChecked = alarm.enabled
            contentDescription = getString(
                R.string.uyku_main_alarm_desc,
                UykuFormat.time(alarm.hour, alarm.minute), daysText,
                getString(if (alarm.enabled) R.string.uyku_on else R.string.uyku_off),
            )
        }
        row.addView(sw)
        texts.alpha = if (alarm.enabled) 1f else 0.5f
        sw.onCheckedChange = { on ->
            val current = UykuStore.alarm(this, alarm.id)
            if (current != null) {
                UykuStore.saveAlarm(this, current.copy(enabled = on, snoozeUntil = 0L))
                reschedule()
                texts.animate().alpha(if (on) 1f else 0.5f).setDuration(200L).start()
                if (on) {
                    UykuScheduler.next(this)?.takeIf { it.first.id == alarm.id }?.let {
                        toast(getString(R.string.uyku_edit_saved, UykuFormat.duration(this, minutesUntil(ZonedDateTime.now(), it.second))))
                    }
                }
                renderTop()
            }
        }
        row.setOnClickListener { openEditor(alarm.id) }
        row.uykuPressSpring(0.98f)
        return row
    }

    private fun renderWeek(animate: Boolean) {
        val days = UykuStore.minutesByDay(this, 7)
        chart.setData(days, UykuStore.goalMinutes(this), animate)
        val nights = days.filter { it.second > 0 }
        weekAvg.text = if (nights.isEmpty()) {
            "–"
        } else {
            getString(R.string.uyku_main_week_avg, UykuFormat.duration(this, nights.sumOf { it.second } / nights.size))
        }
    }

    /** Shows the first thing that would stop an alarm from ringing, with a button that fixes it. */
    private fun renderWarning() {
        val hasAlarm = UykuStore.alarms(this).any { it.enabled }
        val exactIntent = UykuScheduler.exactAlarmSettingsIntent(this)
        val fullIntent = UykuNotifier.fullScreenSettingsIntent(this)
        when {
            !hasAlarm -> { warn.visibility = View.GONE; warnAction = null }
            !UykuNotifier.canPost(this) -> {
                warnText.setText(R.string.uyku_main_warn_notif)
                warnAction = { askForNotifications() }
                warn.visibility = View.VISIBLE
            }
            exactIntent != null -> {
                warnText.setText(R.string.uyku_main_warn_exact)
                warnAction = { open(exactIntent) }
                warn.visibility = View.VISIBLE
            }
            fullIntent != null -> {
                warnText.setText(R.string.uyku_main_warn_full)
                warnAction = { open(fullIntent) }
                warn.visibility = View.VISIBLE
            }
            else -> { warn.visibility = View.GONE; warnAction = null }
        }
    }

    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !getPreferences(MODE_PRIVATE).getBoolean("asked_notif", false)
        ) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("asked_notif", true).apply()
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        if (!open(i)) open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun open(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        false
    }

    /* ---------------- Actions ---------------- */

    private fun toggleSession() {
        if (UykuStore.sessionStart(this) > 0L) {
            val entry = UykuStore.endSession(this)
            if (entry != null) {
                toast(getString(R.string.uyku_main_saved_night, UykuFormat.duration(this, entry.minutes)))
            } else {
                toast(getString(R.string.uyku_main_too_short))
            }
            renderWeek(animate = true)
        } else {
            UykuStore.startSession(this)
            if (Build.VERSION.SDK_INT >= 33 && !UykuNotifier.canPost(this)) askForNotifications()
        }
        reschedule()
        renderTop()
    }

    private fun openEditor(id: Int) {
        startActivity(Intent(this, AlarmEditActivity::class.java).putExtra(AlarmEditActivity.EXTRA_ID, id))
    }

    private fun reschedule() {
        try {
            UykuScheduler.rescheduleAll(this)
        } catch (_: Exception) {
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}

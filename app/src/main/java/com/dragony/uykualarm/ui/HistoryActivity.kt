package com.dragony.uykualarm.ui

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.dragony.uykualarm.R
import com.dragony.uykualarm.data.UykuEntry
import com.dragony.uykualarm.data.UykuStore
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Sleep history: 7 / 30 day chart with the goal line, averages (sleep, bedtime, wake-up),
 * how often the goal was met, and the list of nights. Tap a night to edit it, touch and hold
 * to delete it (with undo), + adds a night by hand.
 */
class HistoryActivity : UykuBaseActivity() {

    private lateinit var range: UykuSegmentedControl
    private lateinit var chart: UykuSleepChart
    private lateinit var list: LinearLayout
    private lateinit var empty: TextView
    private lateinit var statAvg: TextView
    private lateinit var statBed: TextView
    private lateinit var statWake: TextView
    private lateinit var goalLine: TextView
    private lateinit var snack: View

    private var days = 7
    private var limit = PAGE
    private var undoEntry: UykuEntry? = null
    private var sheet: Dialog? = null
    private val handler = Handler(Looper.getMainLooper())
    private val hideSnackRunnable = Runnable { hideSnack() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.uyku_activity_history)
        days = if (savedInstanceState?.getInt(KEY_DAYS, 7) == 30) 30 else 7

        val content = findViewById<LinearLayout>(R.id.uyku_hist_content)
        val fab = findViewById<ImageView>(R.id.uyku_hist_add)
        snack = findViewById(R.id.uyku_hist_snack)
        val side = uykuDp(20)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.uyku_hist_root)) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            content.setPadding(bars.left + side, bars.top, bars.right + side, bars.bottom + uykuDp(120))
            (fab.layoutParams as FrameLayout.LayoutParams).let {
                it.bottomMargin = bars.bottom + uykuDp(20)
                it.marginEnd = bars.right + uykuDp(20)
                fab.layoutParams = it
            }
            (snack.layoutParams as FrameLayout.LayoutParams).let {
                it.bottomMargin = bars.bottom + uykuDp(20 + 60 + 14)
                snack.layoutParams = it
            }
            insets
        }

        val back = findViewById<ImageView>(R.id.uyku_hist_back)
        back.background = UykuGlass.circle(this)
        back.uykuPressSpring()
        back.setOnClickListener { finish() }

        findViewById<View>(R.id.uyku_hist_chart_card).background = UykuGlass.card(this, 26f)
        val accent = uykuColor(R.attr.uyku_accent, Color.BLUE)
        listOf(
            R.id.uyku_hist_tile_avg to R.id.uyku_hist_tile_avg_icon,
            R.id.uyku_hist_tile_bed to R.id.uyku_hist_tile_bed_icon,
            R.id.uyku_hist_tile_wake to R.id.uyku_hist_tile_wake_icon,
        ).forEach { (tile, icon) ->
            findViewById<View>(tile).background = UykuGlass.card(this, 20f)
            findViewById<ImageView>(icon).apply {
                background = UykuGlass.iconTile(this@HistoryActivity, accent, 9f)
                imageTintList = ColorStateList.valueOf(accent)
            }
        }

        chart = findViewById(R.id.uyku_hist_chart)
        list = findViewById(R.id.uyku_hist_list)
        empty = findViewById(R.id.uyku_hist_empty)
        statAvg = findViewById(R.id.uyku_hist_stat_avg)
        statBed = findViewById(R.id.uyku_hist_stat_bed)
        statWake = findViewById(R.id.uyku_hist_stat_wake)
        goalLine = findViewById(R.id.uyku_hist_goal_line)
        listOf(statAvg, statBed, statWake).forEach { it.fontFeatureSettings = "tnum" }

        range = findViewById(R.id.uyku_hist_range)
        range.setSegments(listOf(getString(R.string.uyku_hist_range_7), getString(R.string.uyku_hist_range_30)))
        range.setSelectedIndex(if (days == 30) 1 else 0)
        range.setOnSegmentSelectedListener { i ->
            days = if (i == 1) 30 else 7
            render(animate = true)
        }

        fab.background = fabBackground()
        fab.uykuPressSpring(0.9f)
        fab.setOnClickListener { openEditor(null) }

        val solid = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = uykuDpf(999f)
            setColor(uykuColor(android.R.attr.colorBackground, Color.WHITE))
        }
        snack.background = LayerDrawable(arrayOf<Drawable>(solid, UykuGlass.pill(this)))
        findViewById<TextView>(R.id.uyku_hist_snack_undo).apply {
            background = UykuGlass.pill(this@HistoryActivity)
            markAsButton(this)
            uykuPressSpring()
            setOnClickListener { undoDelete() }
        }
    }

    override fun onResume() {
        super.onResume()
        render(animate = true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_DAYS, days)
    }

    override fun onDestroy() {
        handler.removeCallbacks(hideSnackRunnable)
        sheet?.let { if (it.isShowing) it.dismiss() }
        sheet = null
        super.onDestroy()
    }

    /* ---------------- Rendering ---------------- */

    private fun render(animate: Boolean) {
        val zone = ZoneId.systemDefault()
        val goal = UykuStore.goalMinutes(this)
        val byDay = UykuStore.minutesByDay(this, days, zone)
        chart.goalLabel = getString(R.string.uyku_hist_goal_label, duration(goal))
        chart.emptyText = getString(R.string.uyku_hist_chart_empty)
        chart.setData(byDay, goal, animate)

        val all = UykuStore.entries(this)
        val from = LocalDate.now(zone).minusDays((days - 1).toLong())
        val inRange = all.filter { !it.wakeDate(zone).isBefore(from) }
        val logged = byDay.filter { it.second > 0 }
        val none = getString(R.string.uyku_hist_stat_none)

        val avgText: String
        val goalText: String
        if (logged.isEmpty() || inRange.isEmpty()) {
            avgText = none
            statAvg.text = none
            statBed.text = none
            statWake.text = none
            goalText = getString(R.string.uyku_hist_goal_none)
        } else {
            avgText = duration(logged.sumOf { it.second } / logged.size)
            statAvg.text = avgText
            statBed.text = clock(circularMean(inRange.map { minuteOfDay(it.start, zone) }))
            statWake.text = clock(circularMean(inRange.map { minuteOfDay(it.end, zone) }))
            goalText = getString(R.string.uyku_hist_goal_met, logged.count { it.second >= goal }, logged.size)
        }
        goalLine.text = goalText
        chart.contentDescription = getString(R.string.uyku_hist_chart_desc, avgText, goalText)
        describeTile(R.id.uyku_hist_tile_avg, R.string.uyku_hist_stat_avg, statAvg)
        describeTile(R.id.uyku_hist_tile_bed, R.string.uyku_hist_stat_bed, statBed)
        describeTile(R.id.uyku_hist_tile_wake, R.string.uyku_hist_stat_wake, statWake)
        listOf(statAvg, statBed, statWake).forEach { tv -> tv.post { fitText(tv) } }

        renderList(all, zone)
    }

    private fun renderList(all: List<UykuEntry>, zone: ZoneId) {
        list.removeAllViews()
        empty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
        all.take(limit).forEachIndexed { i, e ->
            list.addView(nightRow(e, zone), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { if (i > 0) topMargin = uykuDp(8) })
        }
        if (all.size > limit) {
            val more = TextView(this).apply {
                text = getString(R.string.uyku_hist_show_more)
                gravity = Gravity.CENTER
                typeface = uykuFont(R.font.inter_semibold)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTextColor(uykuColor(R.attr.uyku_accent, Color.BLUE))
                background = UykuGlass.pill(this@HistoryActivity)
                markAsButton(this)
                uykuPressSpring()
                setOnClickListener {
                    limit += PAGE
                    renderList(UykuStore.entries(this@HistoryActivity), ZoneId.systemDefault())
                }
            }
            list.addView(more, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, uykuDp(46),
            ).apply { topMargin = uykuDp(12) })
        }
    }

    private fun nightRow(e: UykuEntry, zone: ZoneId): View {
        val locale = currentLocale()
        val dateText = e.wakeDate(zone).format(DateTimeFormatter.ofPattern("EEE, d MMM", locale))
        val bed = clock(minuteOfDay(e.start, zone))
        val wake = clock(minuteOfDay(e.end, zone))
        val dur = duration(e.minutes)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UykuGlass.card(this@HistoryActivity, 20f)
            setPadding(uykuDp(16), uykuDp(14), uykuDp(16), uykuDp(14))
            isClickable = true
            isFocusable = true
            isLongClickable = true
        }

        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(TextView(this, null, 0, R.style.Uyku_Text_Body).apply {
            text = dateText
            typeface = uykuFont(R.font.inter_semibold)
            maxLines = 1
        })
        left.addView(TextView(this, null, 0, R.style.Uyku_Text_Muted).apply {
            text = getString(R.string.uyku_hist_time_range, bed, wake)
            fontFeatureSettings = "tnum"
            maxLines = 1
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = uykuDp(4) })
        row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }
        right.addView(TextView(this, null, 0, R.style.Uyku_Text_Title).apply {
            text = dur
            fontFeatureSettings = "tnum"
            maxLines = 1
            gravity = Gravity.END
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { gravity = Gravity.END })
        val qWord = qualityWord(e.quality)
        if (qWord != null) {
            val q = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            q.addView(View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(qualityColor(e.quality))
                }
            }, LinearLayout.LayoutParams(uykuDp(8), uykuDp(8)))
            q.addView(TextView(this, null, 0, R.style.Uyku_Text_Muted).apply {
                text = qWord
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                maxLines = 1
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = uykuDp(6) })
            right.addView(q, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.END
                topMargin = uykuDp(5)
            })
        }
        row.addView(right, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = uykuDp(12) })

        val desc = getString(R.string.uyku_hist_row_desc, dateText, bed, wake, dur)
        row.contentDescription = if (qWord != null) "$desc, $qWord" else desc
        row.uykuPressSpring(0.98f)
        row.setOnClickListener { openEditor(e) }
        row.setOnLongClickListener {
            it.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            confirmDelete(e, desc)
            true
        }
        ViewCompat.setAccessibilityDelegate(row, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Button"
                info.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                    AccessibilityNodeInfoCompat.ACTION_CLICK, getString(R.string.uyku_hist_edit_title),
                ))
                info.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                    AccessibilityNodeInfoCompat.ACTION_LONG_CLICK, getString(R.string.uyku_delete),
                ))
            }
        })
        return row
    }

    /* ---------------- Editor ---------------- */

    private fun openEditor(existing: UykuEntry?) {
        if (sheet?.isShowing == true) return
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val locale = currentLocale()
        val dayFmt = DateTimeFormatter.ofPattern("d MMM", locale)
        val fullFmt = DateTimeFormatter.ofPattern("EEE, d MMM", locale)

        val back = existing?.let { ChronoUnit.DAYS.between(it.wakeDate(zone), today).toInt().coerceAtLeast(0) } ?: 0
        val count = max(14, back + 1)
        val dates = (0 until count).map { today.minusDays(it.toLong()) }
        val labels = dates.mapIndexed { i, d ->
            when (i) {
                0 -> getString(R.string.uyku_hist_day_label, getString(R.string.uyku_hist_today), d.format(dayFmt))
                1 -> getString(R.string.uyku_hist_day_label, getString(R.string.uyku_hist_yesterday), d.format(dayFmt))
                else -> d.format(fullFmt)
            }
        }

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        box.addView(fieldLabel(R.string.uyku_hist_wake_day, Gravity.START))
        val dateWheel = UykuWheelPicker(this).apply {
            visibleRows = 3
            setItems(labels)
            accessibilityLabel = getString(R.string.uyku_hist_wake_day)
        }
        box.addView(dateWheel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = uykuDp(6) })

        val times = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
        }
        val bedWheel = UykuTimeWheel(this)
        val wakeWheel = UykuTimeWheel(this)
        listOf(R.string.uyku_hist_bedtime to bedWheel, R.string.uyku_hist_wake to wakeWheel).forEach { (label, wheel) ->
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            col.addView(fieldLabel(label, Gravity.CENTER))
            col.addView(wheel, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = uykuDp(6)
                gravity = Gravity.CENTER_HORIZONTAL
            })
            times.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        box.addView(times, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = uykuDp(16) })

        val preview = TextView(this, null, 0, R.style.Uyku_Text_Muted).apply {
            gravity = Gravity.CENTER
            fontFeatureSettings = "tnum"
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        box.addView(preview, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = uykuDp(10) })

        box.addView(fieldLabel(R.string.uyku_hist_quality, Gravity.START), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = uykuDp(18) })
        val quality = UykuSegmentedControl(this).apply {
            setSegments(listOf(
                getString(R.string.uyku_hist_quality_none),
                getString(R.string.uyku_quality_bad),
                getString(R.string.uyku_quality_okay),
                getString(R.string.uyku_quality_good),
            ))
        }
        box.addView(quality, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, uykuDp(40),
        ).apply { topMargin = uykuDp(8) })

        // Initial values
        if (existing != null) {
            dateWheel.selectedIndex = back
            val s = Instant.ofEpochMilli(existing.start).atZone(zone)
            val w = Instant.ofEpochMilli(existing.end).atZone(zone)
            bedWheel.setTime(s.hour, s.minute)
            wakeWheel.setTime(w.hour, w.minute)
            quality.setSelectedIndex(existing.quality)
        } else {
            val now = LocalTime.now(zone)
            dateWheel.selectedIndex = if (now.isBefore(LocalTime.of(7, 0))) 1 else 0
            bedWheel.setTime(UykuStore.bedtimeHour(this), UykuStore.bedtimeMinute(this))
            wakeWheel.setTime(7, 0)
            quality.setSelectedIndex(0)
        }

        fun span(): Pair<Long, Long> {
            val date = dates[dateWheel.selectedIndex.coerceIn(0, dates.size - 1)]
            val wakeAt = date.atTime(wakeWheel.hour, wakeWheel.minute)
            var bedAt = date.atTime(bedWheel.hour, bedWheel.minute)
            if (bedAt.isAfter(wakeAt)) bedAt = bedAt.minusDays(1)
            return bedAt.atZone(zone).toInstant().toEpochMilli() to wakeAt.atZone(zone).toInstant().toEpochMilli()
        }

        fun updatePreview() {
            val (s, w) = span()
            val minutes = ((w - s) / 60_000L).toInt()
            preview.text = getString(R.string.uyku_hist_duration_preview, duration(minutes))
        }
        updatePreview()
        dateWheel.setOnSelectedListener { updatePreview() }
        bedWheel.setOnTimeChangedListener { _, _ -> updatePreview() }
        wakeWheel.setOnTimeChangedListener { _, _ -> updatePreview() }

        var dialogRef: Dialog? = null
        if (existing != null) {
            val delete = TextView(this).apply {
                text = getString(R.string.uyku_hist_delete_night)
                gravity = Gravity.CENTER
                typeface = uykuFont(R.font.inter_semibold)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTextColor(RED)
                background = UykuGlass.pill(this@HistoryActivity)
                markAsButton(this)
                uykuPressSpring()
                setOnClickListener {
                    dialogRef?.cancel()
                    deleteWithUndo(existing)
                }
            }
            box.addView(delete, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, uykuDp(46),
            ).apply { topMargin = uykuDp(18) })
        }

        val dialog = UykuSheet.showValidated(
            this,
            getString(if (existing != null) R.string.uyku_hist_edit_title else R.string.uyku_hist_add),
            box,
            primary = getString(R.string.uyku_save),
            onPrimary = {
                val (s, w) = span()
                val minutes = (w - s) / 60_000L
                when {
                    minutes < 10 -> {
                        toast(R.string.uyku_hist_too_short)
                        false
                    }
                    minutes > 20 * 60 -> {
                        toast(R.string.uyku_hist_too_long)
                        false
                    }
                    w > System.currentTimeMillis() + 60_000L -> {
                        toast(R.string.uyku_hist_in_future)
                        false
                    }
                    else -> {
                        UykuStore.saveEntry(
                            this,
                            UykuEntry(
                                id = existing?.id ?: System.currentTimeMillis(),
                                start = s,
                                end = w,
                                quality = quality.selectedIndex.coerceIn(0, 3),
                            ),
                        )
                        render(animate = true)
                        true
                    }
                }
            },
            secondary = getString(R.string.uyku_cancel),
        )
        dialogRef = dialog
        sheet = dialog
    }

    private fun fieldLabel(@StringRes res: Int, gravity: Int): TextView =
        TextView(this, null, 0, R.style.Uyku_Text_Section).apply {
            text = getString(res)
            this.gravity = gravity
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }

    /* ---------------- Delete & undo ---------------- */

    private fun confirmDelete(e: UykuEntry, description: String) {
        if (sheet?.isShowing == true) return
        val text = TextView(this, null, 0, R.style.Uyku_Text_Muted).apply {
            this.text = description
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }
        sheet = UykuSheet.show(
            this,
            getString(R.string.uyku_hist_delete_title),
            text,
            primary = getString(R.string.uyku_delete),
            onPrimary = { deleteWithUndo(e) },
            secondary = getString(R.string.uyku_cancel),
            destructive = true,
        )
    }

    private fun deleteWithUndo(e: UykuEntry) {
        UykuStore.deleteEntry(this, e.id)
        undoEntry = e
        render(animate = true)
        showSnack()
    }

    private fun undoDelete() {
        val e = undoEntry ?: return
        undoEntry = null
        UykuStore.saveEntry(this, e)
        hideSnack()
        render(animate = true)
    }

    private fun showSnack() {
        handler.removeCallbacks(hideSnackRunnable)
        snack.animate().cancel()
        if (snack.visibility != View.VISIBLE) {
            snack.visibility = View.VISIBLE
            snack.alpha = 0f
            snack.translationY = uykuDpf(24f)
        }
        snack.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(260L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()
        handler.postDelayed(hideSnackRunnable, 4500L)
    }

    private fun hideSnack() {
        handler.removeCallbacks(hideSnackRunnable)
        if (snack.visibility != View.VISIBLE) return
        snack.animate().cancel()
        snack.animate()
            .alpha(0f)
            .translationY(uykuDpf(24f))
            .setDuration(200L)
            .withEndAction {
                snack.visibility = View.GONE
                undoEntry = null
            }
            .start()
    }

    /* ---------------- Formatting & math ---------------- */

    private fun duration(minutes: Int): String {
        val m = minutes.coerceAtLeast(0)
        val h = m / 60
        val r = m % 60
        return when {
            h == 0 -> getString(R.string.uyku_minutes_only, r)
            r == 0 -> getString(R.string.uyku_hours_only, h)
            else -> getString(R.string.uyku_hours_minutes, h, r)
        }
    }

    private fun clock(minuteOfDay: Int): String =
        String.format(Locale.ROOT, "%02d:%02d", minuteOfDay / 60 % 24, minuteOfDay % 60)

    private fun minuteOfDay(millis: Long, zone: ZoneId): Int {
        val t = Instant.ofEpochMilli(millis).atZone(zone)
        return t.hour * 60 + t.minute
    }

    /** Average time of day on a 24 h circle, so 23:30 and 00:30 average to 00:00. */
    private fun circularMean(minutes: List<Int>): Int {
        if (minutes.isEmpty()) return 0
        var sx = 0.0
        var sy = 0.0
        minutes.forEach {
            val a = it / 1440.0 * 2 * PI
            sx += cos(a)
            sy += sin(a)
        }
        var angle = atan2(sy, sx)
        if (angle < 0) angle += 2 * PI
        return Math.floorMod((angle / (2 * PI) * 1440.0).roundToInt(), 1440)
    }

    private fun qualityWord(q: Int): String? = when (q) {
        1 -> getString(R.string.uyku_quality_bad)
        2 -> getString(R.string.uyku_quality_okay)
        3 -> getString(R.string.uyku_quality_good)
        else -> null
    }

    @ColorInt
    private fun qualityColor(q: Int): Int = when (q) {
        1 -> RED
        2 -> 0xFFFFB020.toInt()
        else -> 0xFF34C759.toInt()
    }

    private fun currentLocale(): Locale = resources.configuration.locales[0] ?: Locale.getDefault()

    /** Shrinks a stat value until it fits its tile (17sp down to 11sp). */
    private fun fitText(tv: TextView) {
        val avail = tv.width - tv.paddingLeft - tv.paddingRight
        if (avail <= 0) return
        val paint = TextPaint(tv.paint)
        var sp = 17f
        val text = tv.text.toString()
        while (sp > 11f) {
            paint.textSize = uykuSpf(sp)
            if (paint.measureText(text) <= avail) break
            sp -= 0.5f
        }
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    }

    private fun describeTile(tileId: Int, @StringRes label: Int, value: TextView) {
        findViewById<View>(tileId).contentDescription = "${getString(label)}: ${value.text}"
    }

    private fun fabBackground(): Drawable {
        val a1 = uykuColor(R.attr.uyku_accent, Color.BLUE)
        val a2 = uykuColor(R.attr.uyku_accent2, a1)
        val base = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(a1, a2)).apply {
            shape = GradientDrawable.OVAL
        }
        val sheen = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x40FFFFFF, 0x00FFFFFF),
        ).apply {
            shape = GradientDrawable.OVAL
            setStroke(uykuDp(1), 0x40FFFFFF)
        }
        return LayerDrawable(arrayOf<Drawable>(base, sheen))
    }

    private fun markAsButton(v: View) {
        ViewCompat.setAccessibilityDelegate(v, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Button"
            }
        })
    }

    private fun toast(@StringRes res: Int) {
        Toast.makeText(this, res, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val PAGE = 40
        const val KEY_DAYS = "uyku_hist_days"
        const val RED = 0xFFFF3B30.toInt()
    }
}

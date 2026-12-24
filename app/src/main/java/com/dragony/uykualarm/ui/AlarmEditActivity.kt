package com.dragony.uykualarm.ui

import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import com.dragony.uykualarm.R
import com.dragony.uykualarm.alarm.UykuScheduler
import com.dragony.uykualarm.data.UykuAlarm
import com.dragony.uykualarm.data.UykuDays
import com.dragony.uykualarm.data.UykuStore
import java.time.Duration
import java.time.ZonedDateTime

/**
 * Add or edit one alarm: time on a scroll wheel, repeat days, label, gentle wake-up and vibration.
 * Started with [EXTRA_ID] (-1 = new alarm). Saved only when the user taps Save.
 */
class AlarmEditActivity : UykuBaseActivity() {

    companion object {
        const val EXTRA_ID = "alarm_id"
        private const val S_H = "h"
        private const val S_M = "m"
        private const val S_D = "d"
        private const val S_L = "l"
        private const val S_G = "g"
        private const val S_V = "v"
    }

    private var editing: UykuAlarm? = null
    private var days = UykuDays.NONE
    private var label = ""
    private var gentle = true
    private var vibrate = true

    private lateinit var wheel: UykuTimeWheel
    private lateinit var ringsIn: TextView
    private lateinit var labelValue: TextView
    private val dayViews = mutableListOf<TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(EXTRA_ID, -1)
        editing = if (id >= 0) UykuStore.alarm(this, id) else null
        val e = editing
        var hour = e?.hour ?: 7
        var minute = e?.minute ?: 0
        days = e?.days ?: UykuDays.WEEKDAYS
        label = e?.label ?: ""
        gentle = e?.gentle ?: true
        vibrate = e?.vibrate ?: true
        if (savedInstanceState != null) {
            hour = savedInstanceState.getInt(S_H, hour)
            minute = savedInstanceState.getInt(S_M, minute)
            days = savedInstanceState.getInt(S_D, days)
            label = savedInstanceState.getString(S_L, label) ?: label
            gentle = savedInstanceState.getBoolean(S_G, gentle)
            vibrate = savedInstanceState.getBoolean(S_V, vibrate)
        }
        setContentView(buildUi(hour, minute))
        updateRingsIn()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::wheel.isInitialized) {
            outState.putInt(S_H, wheel.hour)
            outState.putInt(S_M, wheel.minute)
        }
        outState.putInt(S_D, days)
        outState.putString(S_L, label)
        outState.putBoolean(S_G, gentle)
        outState.putBoolean(S_V, vibrate)
    }

    /* ---------------- UI ---------------- */

    private fun buildUi(hour: Int, minute: Int): View {
        val root = FrameLayout(this)
        root.addView(UykuBlobsView(this), FrameLayout.LayoutParams(MATCH, MATCH))
        val scroll = NestedScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isVerticalScrollBarEnabled = false
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(col, FrameLayout.LayoutParams(MATCH, WRAP))
        root.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            col.updatePadding(
                left = bars.left + uykuDp(20), top = bars.top + uykuDp(8),
                right = bars.right + uykuDp(20), bottom = bars.bottom + uykuDp(32),
            )
            insets
        }

        // Header: back, title, Save
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = ImageView(this).apply {
            setImageResource(R.drawable.uyku_ic_back)
            setColorFilter(uykuColor(R.attr.uyku_textPrimary))
            setPadding(uykuDp(10), uykuDp(10), uykuDp(10), uykuDp(10))
            background = UykuGlass.circle(this@AlarmEditActivity)
            contentDescription = getString(R.string.uyku_back)
            isClickable = true
            isFocusable = true
            setOnClickListener { finish() }
            uykuPressSpring(0.9f)
        }
        header.addView(back, LinearLayout.LayoutParams(uykuDp(44), uykuDp(44)))
        header.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val save = TextView(this).apply {
            setText(R.string.uyku_save)
            typeface = uykuFont(R.font.inter_semibold)
            textSize = 16f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(uykuDp(24), 0, uykuDp(24), 0)
            background = UykuGlass.accentPill(this@AlarmEditActivity)
            isClickable = true
            isFocusable = true
            setOnClickListener { save() }
            uykuPressSpring()
        }
        header.addView(save, LinearLayout.LayoutParams(WRAP, uykuDp(44)))
        col.addView(header)

        col.addView(TextView(this).apply {
            setTextAppearance(R.style.Uyku_Text_LargeTitle)
            setText(if (editing == null) R.string.uyku_edit_new else R.string.uyku_edit_title)
        }, lp(top = 16))

        // Time card
        val timeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = UykuGlass.card(this@AlarmEditActivity, 30f)
            setPadding(uykuDp(16), uykuDp(18), uykuDp(16), uykuDp(18))
        }
        wheel = UykuTimeWheel(this).apply {
            setTime(hour, minute)
            setOnTimeChangedListener { _, _ -> updateRingsIn() }
        }
        timeCard.addView(wheel, LinearLayout.LayoutParams(WRAP, WRAP))
        ringsIn = TextView(this).apply {
            setTextAppearance(R.style.Uyku_Text_Muted)
            textSize = 14f
            gravity = Gravity.CENTER
        }
        timeCard.addView(ringsIn, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = uykuDp(12) })
        col.addView(timeCard, lp(top = 18))

        // Repeat days
        col.addView(sectionTitle(R.string.uyku_edit_repeat), lp(top = 24, start = 6))
        val dayCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = UykuGlass.card(this@AlarmEditActivity, 24f)
            setPadding(uykuDp(10), uykuDp(14), uykuDp(10), uykuDp(14))
        }
        UykuDays.order.forEach { day ->
            val name = UykuFormat.dayShort(this, day)
            val v = TextView(this).apply {
                text = name
                gravity = Gravity.CENTER
                typeface = uykuFont(R.font.inter_semibold)
                textSize = 12f
                includeFontPadding = false
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    days = UykuDays.toggle(days, day)
                    styleDays()
                    updateRingsIn()
                }
                uykuPressSpring(0.88f)
            }
            dayViews.add(v)
            dayCard.addView(v, LinearLayout.LayoutParams(0, uykuDp(40), 1f).apply {
                marginStart = uykuDp(3); marginEnd = uykuDp(3)
            })
        }
        col.addView(dayCard, lp(top = 10))
        styleDays()

        // Options card: label, gentle, vibrate
        val opts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UykuGlass.card(this@AlarmEditActivity, 24f)
        }
        val labelRow = optionRow(R.drawable.uyku_ic_pencil, getString(R.string.uyku_edit_label), null)
        labelValue = TextView(this).apply {
            typeface = uykuFont(R.font.inter_regular)
            textSize = 15f
            setTextColor(uykuColor(R.attr.uyku_textMuted))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = uykuDp(160)
        }
        labelRow.addView(labelValue)
        labelRow.addView(ImageView(this).apply {
            setImageResource(R.drawable.uyku_ic_chevron_right)
            setColorFilter(uykuColor(R.attr.uyku_textMuted))
            alpha = 0.7f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(uykuDp(18), uykuDp(18)).apply { marginStart = uykuDp(6) })
        labelRow.isClickable = true
        labelRow.isFocusable = true
        labelRow.setOnClickListener {
            UykuSheet.input(this, getString(R.string.uyku_edit_label), label, getString(R.string.uyku_edit_label_hint)) {
                label = it.take(40)
                updateLabel()
            }
        }
        opts.addView(labelRow)
        updateLabel()
        opts.addView(divider())

        val fade = UykuStore.fadeSeconds(this)
        val fadeText = if (fade < 60) getString(R.string.uyku_edit_seconds, fade) else UykuFormat.duration(this, fade / 60)
        opts.addView(switchRow(R.drawable.uyku_ic_bell, R.string.uyku_edit_gentle,
            getString(R.string.uyku_edit_gentle_sub, fadeText), gentle) { gentle = it })
        opts.addView(divider())
        opts.addView(switchRow(R.drawable.uyku_ic_bolt, R.string.uyku_edit_vibrate, null, vibrate) { vibrate = it })
        col.addView(opts, lp(top = 24))

        // Delete
        if (editing != null) {
            val red = 0xFFFF3B30.toInt()
            val del = TextView(this).apply {
                setText(R.string.uyku_edit_delete)
                typeface = uykuFont(R.font.inter_semibold)
                textSize = 16f
                setTextColor(red)
                gravity = Gravity.CENTER
                background = UykuGlass.pill(this@AlarmEditActivity)
                isClickable = true
                isFocusable = true
                setOnClickListener { confirmDelete() }
                uykuPressSpring()
            }
            col.addView(del, LinearLayout.LayoutParams(MATCH, uykuDp(52)).apply { topMargin = uykuDp(28) })
        }
        return root
    }

    private fun sectionTitle(res: Int) = TextView(this).apply {
        setTextAppearance(R.style.Uyku_Text_Section)
        setText(res)
    }

    private fun optionRow(icon: Int, title: String, subtitle: String?): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = uykuDp(58)
            setPadding(uykuDp(14), uykuDp(11), uykuDp(14), uykuDp(11))
        }
        val accent = uykuColor(R.attr.uyku_accent)
        val tile = FrameLayout(this).apply {
            background = UykuGlass.iconTile(this@AlarmEditActivity, accent, 9f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        tile.addView(ImageView(this).apply {
            setImageResource(icon)
            setColorFilter(accent)
        }, FrameLayout.LayoutParams(uykuDp(18), uykuDp(18), Gravity.CENTER))
        row.addView(tile, LinearLayout.LayoutParams(uykuDp(30), uykuDp(30)))
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = title
            typeface = uykuFont(R.font.inter_medium)
            textSize = 16f
            includeFontPadding = false
            setTextColor(uykuColor(R.attr.uyku_textPrimary))
        })
        if (subtitle != null) {
            texts.addView(TextView(this).apply {
                text = subtitle
                typeface = uykuFont(R.font.inter_regular)
                textSize = 13f
                includeFontPadding = false
                setTextColor(uykuColor(R.attr.uyku_textMuted))
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = uykuDp(4) })
        }
        row.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply {
            marginStart = uykuDp(14); marginEnd = uykuDp(10)
        })
        return row
    }

    private fun switchRow(icon: Int, title: Int, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val row = optionRow(icon, getString(title), subtitle)
        val sw = UykuSwitch(this).apply {
            isChecked = checked
            contentDescription = getString(title)
            onCheckedChange = onChange
        }
        row.addView(sw)
        row.setOnClickListener { sw.performClick() }
        return row
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(uykuAlpha(uykuColor(R.attr.uyku_textPrimary, Color.BLACK), 0.10f))
        layoutParams = LinearLayout.LayoutParams(MATCH, maxOf(1, uykuDp(1) / 2)).apply { marginStart = uykuDp(58) }
    }

    private fun styleDays() {
        UykuDays.order.forEachIndexed { i, day ->
            val v = dayViews[i]
            val on = UykuDays.has(days, day)
            v.background = if (on) {
                UykuGlass.accentPill(this)
            } else {
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = uykuDpf(999f)
                    setColor(uykuColor(R.attr.uyku_trackFill, Color.TRANSPARENT))
                }
            }
            v.setTextColor(if (on) Color.WHITE else uykuColor(R.attr.uyku_textPrimary))
            val name = UykuFormat.dayShort(this, day)
            v.contentDescription = getString(if (on) R.string.uyku_edit_day_on else R.string.uyku_edit_day_off, name)
        }
    }

    private fun updateLabel() {
        labelValue.text = label.ifBlank { getString(R.string.uyku_edit_label_none) }
    }

    private fun draft(): UykuAlarm {
        val base = editing ?: UykuAlarm(id = -1, hour = 7, minute = 0)
        return base.copy(
            hour = wheel.hour, minute = wheel.minute, days = days, label = label.trim(),
            enabled = true, gentle = gentle, vibrate = vibrate, snoozeUntil = 0L,
        )
    }

    private fun updateRingsIn() {
        if (!::wheel.isInitialized || !::ringsIn.isInitialized) return
        val now = ZonedDateTime.now()
        val at = draft().nextTrigger(now) ?: return
        ringsIn.text = getString(R.string.uyku_edit_rings_in, UykuFormat.duration(this, minutesUntil(now, at)))
    }

    private fun minutesUntil(now: ZonedDateTime, at: ZonedDateTime): Int =
        ((Duration.between(now, at).seconds + 59) / 60).toInt().coerceAtLeast(0)

    /* ---------------- Save / delete ---------------- */

    private fun save() {
        val d = draft()
        val alarm = if (d.id < 0) d.copy(id = UykuStore.newAlarmId(this)) else d
        UykuStore.saveAlarm(this, alarm)
        reschedule()
        val now = ZonedDateTime.now()
        alarm.nextTrigger(now)?.let {
            Toast.makeText(this, getString(R.string.uyku_edit_saved, UykuFormat.duration(this, minutesUntil(now, it))),
                Toast.LENGTH_SHORT).show()
        }
        finish()
    }

    private fun confirmDelete() {
        val e = editing ?: return
        UykuSheet.show(
            this,
            getString(R.string.uyku_edit_delete),
            null,
            primary = getString(R.string.uyku_delete),
            onPrimary = {
                if (UykuStore.ringingId(this) == e.id) UykuScheduler.dismiss(this, e.id)
                UykuStore.deleteAlarm(this, e.id)
                reschedule()
                Toast.makeText(this, R.string.uyku_edit_deleted, Toast.LENGTH_SHORT).show()
                finish()
            },
            secondary = getString(R.string.uyku_cancel),
            onSecondary = {},
            destructive = true,
        )
    }

    private fun reschedule() {
        try {
            UykuScheduler.rescheduleAll(this)
        } catch (_: Exception) {
        }
    }

    /* ---------------- Layout helpers ---------------- */

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    private fun lp(top: Int = 0, start: Int = 0) = LinearLayout.LayoutParams(MATCH, WRAP).apply {
        topMargin = uykuDp(top)
        marginStart = uykuDp(start)
    }
}

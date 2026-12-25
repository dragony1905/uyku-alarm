package com.dragony.uykualarm.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.dragony.uykualarm.R
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.max

/**
 * Sleep per night: one vertical rounded bar per wake-up date (oldest left, today right),
 * accent gradient bars (nights under the goal a little softer), a dashed goal line with a
 * small label and day labels underneath. Shows [emptyText] when there is no data. Bars grow
 * in when the data changes.
 */
class UykuSleepChart @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var days: List<Pair<LocalDate, Int>> = emptyList()
    private var goal = 480
    private var grow = 1f
    private var animator: ValueAnimator? = null

    /** Shown in the middle when every day is 0. */
    var emptyText: CharSequence = ""
        set(value) {
            field = value
            invalidate()
        }

    /** Label next to the goal line, e.g. "Goal 8 h". */
    var goalLabel: CharSequence = ""
        set(value) {
            field = value
            invalidate()
        }

    private val accent = context.uykuColor(R.attr.uyku_accent, Color.BLUE)
    private val accent2 = context.uykuColor(R.attr.uyku_accent2, accent)
    private val muted = context.uykuColor(R.attr.uyku_textMuted, Color.GRAY)
    private val primary = context.uykuColor(R.attr.uyku_textPrimary, Color.BLACK)

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.uykuColor(R.attr.uyku_trackFill, 0x14000000)
    }
    private val goalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.uykuDpf(1.3f)
        color = uykuAlpha(muted, 0.75f)
        pathEffect = DashPathEffect(floatArrayOf(context.uykuDpf(5f), context.uykuDpf(4f)), 0f)
    }
    private val goalTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        textSize = context.uykuSpf(10.5f)
        typeface = context.uykuFont(R.font.inter_semibold)
        color = muted
        fontFeatureSettings = "tnum"
    }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = context.uykuSpf(11.5f)
        typeface = context.uykuFont(R.font.inter_medium)
        color = muted
        fontFeatureSettings = "tnum"
    }
    private val todayLabelPaint = TextPaint(labelPaint).apply {
        typeface = context.uykuFont(R.font.inter_semibold)
        color = primary
    }
    private val valuePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = context.uykuSpf(10.5f)
        typeface = context.uykuFont(R.font.inter_semibold)
        color = primary
        fontFeatureSettings = "tnum"
    }
    private val emptyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = context.uykuSpf(14f)
        typeface = context.uykuFont(R.font.inter_medium)
        color = muted
    }
    private val rect = RectF()

    /** [list] = minutes per wake-up date, oldest first (UykuStore.minutesByDay). */
    fun setData(list: List<Pair<LocalDate, Int>>, goalMinutes: Int, animate: Boolean) {
        val changed = list != days || goalMinutes != goal
        days = list
        goal = goalMinutes
        if (animate && changed && isAttachedToWindow) {
            startGrow()
        } else if (animate && changed) {
            // Not on screen yet (first onResume): grow once attached.
            pendingGrow = true
            grow = 0f
            invalidate()
        } else {
            if (animator?.isRunning != true) grow = 1f
            invalidate()
        }
    }

    private var pendingGrow = false

    private fun startGrow() {
        pendingGrow = false
        animator?.cancel()
        grow = 0f
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 650L
            interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener {
                grow = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (pendingGrow) startGrow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, resolveSize(context.uykuDp(190), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val n = days.size
        if (n == 0) return
        val w = width.toFloat()
        val labelH = context.uykuDpf(24f)
        val top = context.uykuDpf(22f)
        val bottom = height - labelH
        val full = bottom - top
        // The goal label sits in a gutter on the right, level with the goal line, so it never covers a bar.
        val gutter = if (goal > 0 && goalLabel.isNotEmpty()) {
            goalTextPaint.measureText(goalLabel, 0, goalLabel.length) + context.uykuDpf(8f)
        } else {
            0f
        }
        val plotW = w - gutter
        val slot = plotW / n
        val barW = (slot * if (n <= 7) 0.5f else 0.62f).coerceIn(context.uykuDpf(3f), context.uykuDpf(28f))
        val r = barW / 2f
        val maxMinutes = days.maxOf { it.second }
        val scaleMax = max(max(maxMinutes, goal), 60) * 1.08f
        val empty = maxMinutes <= 0

        // Tracks
        days.forEachIndexed { i, _ ->
            val cx = slot * i + slot / 2f
            rect.set(cx - barW / 2f, top, cx + barW / 2f, bottom)
            canvas.drawRoundRect(rect, r, r, trackPaint)
        }

        // Bars
        if (!empty) {
            days.forEachIndexed { i, (_, minutes) ->
                if (minutes <= 0) return@forEachIndexed
                val cx = slot * i + slot / 2f
                val h = (full * minutes / scaleMax * grow).coerceAtLeast(barW.coerceAtMost(full))
                rect.set(cx - barW / 2f, bottom - h, cx + barW / 2f, bottom)
                barPaint.shader = LinearGradient(0f, rect.top, 0f, rect.bottom, accent2, accent, Shader.TileMode.CLAMP)
                barPaint.alpha = if (minutes >= goal) 255 else 150
                canvas.drawRoundRect(rect, r, r, barPaint)
                if (n <= 7 && grow > 0.95f) {
                    val text = String.format(java.util.Locale.ROOT, "%d:%02d", minutes / 60, minutes % 60)
                    canvas.drawText(text, cx, rect.top - context.uykuDpf(5f), valuePaint)
                }
            }
        }

        // Goal line
        if (goal > 0) {
            val gy = bottom - full * goal / scaleMax
            canvas.drawLine(0f, gy, plotW, gy, goalPaint)
            if (goalLabel.isNotEmpty()) {
                val fm = goalTextPaint.fontMetrics
                val baselineY = gy - (fm.ascent + fm.descent) / 2f
                val x = when (goalTextPaint.textAlign) {
                    Paint.Align.RIGHT -> w
                    Paint.Align.CENTER -> plotW + gutter / 2f
                    else -> plotW + context.uykuDpf(6f)
                }
                canvas.drawText(goalLabel, 0, goalLabel.length, x, baselineY, goalTextPaint)
            }
        }

        // Day labels
        val baseline = height - context.uykuDpf(6f)
        days.forEachIndexed { i, (date, _) ->
            val isToday = i == n - 1
            val text: String? = if (n <= 7) {
                dayName(date.dayOfWeek)
            } else if ((n - 1 - i) % 5 == 0) {
                date.dayOfMonth.toString()
            } else {
                null
            }
            if (text != null) {
                val cx = slot * i + slot / 2f
                canvas.drawText(text, cx, baseline, if (isToday) todayLabelPaint else labelPaint)
            }
        }

        if (empty && emptyText.isNotEmpty()) {
            val fm = emptyPaint.fontMetrics
            val y = top + full / 2f - (fm.ascent + fm.descent) / 2f
            canvas.drawText(emptyText, 0, emptyText.length, w / 2f, y, emptyPaint)
        }
    }

    private fun dayName(d: DayOfWeek): String = context.getString(
        when (d) {
            DayOfWeek.MONDAY -> R.string.uyku_day_mon
            DayOfWeek.TUESDAY -> R.string.uyku_day_tue
            DayOfWeek.WEDNESDAY -> R.string.uyku_day_wed
            DayOfWeek.THURSDAY -> R.string.uyku_day_thu
            DayOfWeek.FRIDAY -> R.string.uyku_day_fri
            DayOfWeek.SATURDAY -> R.string.uyku_day_sat
            DayOfWeek.SUNDAY -> R.string.uyku_day_sun
        },
    )

    override fun onDetachedFromWindow() {
        animator?.cancel()
        pendingGrow = false
        grow = 1f
        super.onDetachedFromWindow()
    }
}

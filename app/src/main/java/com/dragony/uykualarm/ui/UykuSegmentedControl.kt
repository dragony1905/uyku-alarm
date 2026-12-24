package com.dragony.uykualarm.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.PathInterpolator
import com.dragony.uykualarm.R

/**
 * iOS-style segmented control drawn on a canvas: a recessed pill track with a raised thumb
 * that slides to the tapped segment. Labels use Inter (Medium, selected SemiBold).
 *
 * [setSegments] sets the labels, [setSelectedIndex] selects without calling the listener,
 * [setOnSegmentSelectedListener] is called only when the user picks a different segment.
 */
class UykuSegmentedControl @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val pad = context.uykuDpf(3f)
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val textPaintSelected = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    private var labels: List<String> = emptyList()
    private var selected = 0
    private var thumbPos = 0f
    private var animator: ValueAnimator? = null
    private var listener: ((Int) -> Unit)? = null
    private var clickFromTouch = false

    val selectedIndex: Int get() = selected

    init {
        isClickable = true
        isFocusable = true
        trackPaint.color = context.uykuColor(R.attr.uyku_trackFill, 0x14000000)
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeWidth = context.uykuDpf(1f)
        strokePaint.color = context.uykuColor(R.attr.uyku_glassStroke, Color.TRANSPARENT)
        thumbPaint.color = context.uykuColor(R.attr.uyku_thumbFill, Color.WHITE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val shadow = if (context.uykuIsNight()) 0x66000000 else 0x26000000
            thumbPaint.setShadowLayer(context.uykuDpf(4f), 0f, context.uykuDpf(1.5f), shadow)
        }
        val text = context.uykuColor(R.attr.uyku_textPrimary, Color.BLACK)
        textPaint.color = (text and 0x00FFFFFF) or (0xB3 shl 24)
        textPaint.typeface = context.uykuFont(R.font.inter_medium)
        textPaint.textSize = context.uykuSpf(14f)
        textPaint.textAlign = Paint.Align.CENTER
        textPaintSelected.color = text
        textPaintSelected.typeface = context.uykuFont(R.font.inter_semibold)
        textPaintSelected.textSize = context.uykuSpf(14f)
        textPaintSelected.textAlign = Paint.Align.CENTER
    }

    fun setSegments(list: List<String>) {
        labels = list
        selected = selected.coerceIn(0, (list.size - 1).coerceAtLeast(0))
        thumbPos = selected.toFloat()
        updateDescription()
        invalidate()
    }

    fun setSelectedIndex(index: Int, animate: Boolean = false) {
        if (labels.isEmpty()) {
            selected = index.coerceAtLeast(0)
            return
        }
        selected = index.coerceIn(0, labels.size - 1)
        updateDescription()
        if (animate && isLaidOut) slideTo(selected) else {
            animator?.cancel()
            thumbPos = selected.toFloat()
            invalidate()
        }
    }

    fun setOnSegmentSelectedListener(l: ((Int) -> Unit)?) {
        listener = l
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = resolveSize(context.uykuDp(240), widthMeasureSpec)
        val h = resolveSize(context.uykuDp(40), heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val half = strokePaint.strokeWidth / 2f
        rect.set(half, half, w - half, h - half)
        canvas.drawRoundRect(rect, h / 2f, h / 2f, trackPaint)
        canvas.drawRoundRect(rect, h / 2f, h / 2f, strokePaint)
        val n = labels.size
        if (n == 0) return

        val segW = (w - 2 * pad) / n
        val left = pad + segW * thumbPos
        rect.set(left, pad, left + segW, h - pad)
        val tr = (h - 2 * pad) / 2f
        canvas.drawRoundRect(rect, tr, tr, thumbPaint)

        val fm = textPaint.fontMetrics
        val baseline = h / 2f - (fm.ascent + fm.descent) / 2f
        val maxText = segW - context.uykuDpf(12f)
        labels.forEachIndexed { i, label ->
            val p = if (i == selected) textPaintSelected else textPaint
            val shown = TextUtils.ellipsize(label, p, maxText, TextUtils.TruncateAt.END)
            canvas.drawText(shown, 0, shown.length, pad + segW * (i + 0.5f), baseline, p)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || labels.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_UP -> {
                val segW = (width - 2 * pad) / labels.size
                val i = ((event.x - pad) / segW).toInt().coerceIn(0, labels.size - 1)
                clickFromTouch = true
                performClick()
                clickFromTouch = false
                pick(i)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /** A click that isn't a touch (TalkBack double tap, keyboard) moves to the next segment. */
    override fun performClick(): Boolean {
        val handled = super.performClick()
        if (!clickFromTouch && labels.isNotEmpty()) pick((selected + 1) % labels.size)
        return handled
    }

    private fun pick(i: Int) {
        if (i == selected) return
        selected = i
        updateDescription()
        slideTo(i)
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        listener?.invoke(i)
    }

    private fun slideTo(i: Int) {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(thumbPos, i.toFloat()).apply {
            duration = 280L
            interpolator = PathInterpolator(0.32f, 0.72f, 0f, 1f)
            addUpdateListener {
                thumbPos = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun updateDescription() {
        contentDescription = labels.getOrNull(selected)?.let { context.getString(R.string.uyku_selected, it) }
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.Button"
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }
}

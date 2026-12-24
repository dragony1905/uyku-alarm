package com.dragony.uykualarm.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.OverScroller
import com.dragony.uykualarm.R
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * iOS-style scroll wheel. Rows sit on a virtual cylinder: the centered row is full size in
 * Inter SemiBold inside a subtle glass band, rows further away shrink, squash and fade.
 * Drag, fling (snaps to the nearest row), tap a row to move to it, DPAD up/down and
 * accessibility scroll actions. A light tick is felt each time a new row passes the center.
 *
 * [setItems] sets the rows, [selectedIndex] jumps without animation, the listener from
 * [setOnSelectedListener] is called after the wheel settles on a new row (user moves only),
 * [cyclic] wraps around.
 */
class UykuWheelPicker @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var items: List<String> = emptyList()
    private val rowH = context.uykuDp(44).toFloat()

    /** Rows shown at once (odd). The contract default is 5. */
    var visibleRows: Int = 5
        set(value) {
            val v = if (value % 2 == 0) value + 1 else value
            if (field != v) {
                field = v.coerceAtLeast(3)
                requestLayout()
                invalidate()
            }
        }

    /** Wraps around (used for hours / minutes). */
    var cyclic: Boolean = false
        set(value) {
            if (field != value) {
                val keep = selectedIndex
                field = value
                jumpTo(keep)
            }
        }

    /** Draws the glass band behind the centered row. UykuTimeWheel draws one band for both wheels. */
    var drawHighlight: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    /** Spoken before the value, e.g. "Hour". */
    var accessibilityLabel: CharSequence? = null
        set(value) {
            field = value
            updateDescription()
        }

    /** Pixels scrolled; row i is centered when offset == i * rowH. */
    private var offset = 0f
    private var lastTickRow = 0
    private var lastNotified = 0
    private var pendingIndex = 0
    private var listener: ((Int) -> Unit)? = null

    private val scroller = OverScroller(context, DecelerateInterpolator(1.6f))
    private var settling = false
    private var velocityTracker: VelocityTracker? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val minFling = ViewConfiguration.get(context).scaledMinimumFlingVelocity
    private val maxFling = ViewConfiguration.get(context).scaledMaximumFlingVelocity
    private var downY = 0f
    private var lastY = 0f
    private var dragging = false

    private val textColor = context.uykuColor(R.attr.uyku_textPrimary, Color.BLACK)
    private val centerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = context.uykuFont(R.font.inter_semibold)
        textSize = context.uykuSpf(22f)
        textAlign = Paint.Align.CENTER
        color = textColor
        fontFeatureSettings = "tnum"
    }
    private val sidePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = context.uykuFont(R.font.inter_medium)
        textSize = context.uykuSpf(22f)
        textAlign = Paint.Align.CENTER
        color = textColor
        fontFeatureSettings = "tnum"
    }
    private val band: Drawable = UykuGlass.card(context, 14f)

    /** Radians between two neighbouring rows on the cylinder. */
    private val step = Math.toRadians(20.0).toFloat()
    private val radius = rowH / sin(step)

    init {
        isFocusable = true
        isClickable = true
        isFocusableInTouchMode = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    /* ---------------- Public API ---------------- */

    fun setItems(items: List<String>) {
        val keep = if (this.items.isEmpty()) pendingIndex else selectedIndex
        this.items = items
        jumpTo(keep)
        requestLayout()
    }

    var selectedIndex: Int
        get() {
            val n = items.size
            if (n == 0) return pendingIndex
            val pos = if (!scroller.isFinished) scroller.finalY.toFloat() else offset
            return indexAt(pos)
        }
        set(value) = jumpTo(value)

    fun setOnSelectedListener(l: ((Int) -> Unit)?) {
        listener = l
    }

    /** Moves [rows] rows (negative = up) with an animation; calls the listener when settled. */
    fun scrollByRows(rows: Int) {
        if (items.isEmpty() || rows == 0) return
        val currentRow = Math.round(targetOffset() / rowH)
        var target = (currentRow + rows).toFloat() * rowH
        if (!cyclic) target = target.coerceIn(0f, maxOffset())
        animateTo(target, 260)
    }

    /* ---------------- Position helpers ---------------- */

    private fun maxOffset(): Float = ((items.size - 1).coerceAtLeast(0)) * rowH

    private fun indexAt(pos: Float): Int {
        val n = items.size
        if (n == 0) return 0
        val row = Math.round(pos / rowH)
        return if (cyclic) Math.floorMod(row, n) else row.coerceIn(0, n - 1)
    }

    private fun targetOffset(): Float = if (!scroller.isFinished) scroller.finalY.toFloat() else offset

    private fun jumpTo(index: Int) {
        scroller.forceFinished(true)
        settling = false
        val n = items.size
        if (n == 0) pendingIndex = index
        val i = if (n == 0) 0 else if (cyclic) Math.floorMod(index, n) else index.coerceIn(0, n - 1)
        offset = i * rowH
        lastTickRow = i
        lastNotified = i
        updateDescription()
        invalidate()
    }

    /** Keeps a cyclic offset small so Int scroller math never overflows. */
    private fun normalize() {
        val n = items.size
        if (!cyclic || n == 0) return
        val span = n * rowH
        val shifted = offset - floor(offset / span) * span
        val delta = shifted - offset
        if (delta != 0f) {
            offset = shifted
            lastTickRow += (delta / rowH).roundToInt()
        }
    }

    private fun animateTo(target: Float, duration: Int) {
        scroller.forceFinished(true)
        val start = offset.roundToInt()
        scroller.startScroll(0, start, 0, target.roundToInt() - start, duration.coerceAtLeast(120))
        settling = true
        postInvalidateOnAnimation()
    }

    private fun snapNearest() {
        var target = Math.round(offset / rowH) * rowH
        if (!cyclic) target = target.coerceIn(0f, maxOffset())
        if (abs(target - offset) < 0.5f) {
            offset = target
            settled()
        } else {
            animateTo(target, 220)
        }
    }

    private fun fling(velocityY: Float) {
        scroller.forceFinished(true)
        val start = offset.roundToInt()
        val (minY, maxY) = if (cyclic) Int.MIN_VALUE / 4 to Int.MAX_VALUE / 4 else 0 to maxOffset().roundToInt()
        scroller.fling(0, start, 0, (-velocityY).roundToInt(), 0, 0, minY, maxY)
        var target = Math.round(scroller.finalY / rowH) * rowH
        if (!cyclic) target = target.coerceIn(0f, maxOffset())
        scroller.forceFinished(true)
        val rows = kotlin.math.abs(target - start) / rowH
        animateTo(target, (240f + rows * 55f).roundToInt().coerceIn(220, 1400))
    }

    private fun onOffsetChanged() {
        val row = Math.round(offset / rowH)
        if (row != lastTickRow) {
            lastTickRow = row
            if (cyclic || row in 0 until items.size) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }
        invalidate()
    }

    private fun settled() {
        settling = false
        normalize()
        val idx = indexAt(offset)
        updateDescription()
        invalidate()
        if (idx != lastNotified) {
            lastNotified = idx
            listener?.invoke(idx)
        }
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            offset = scroller.currY.toFloat()
            onOffsetChanged()
            postInvalidateOnAnimation()
        } else if (settling) {
            offset = scroller.finalY.toFloat()
            settled()
        }
    }

    /* ---------------- Measure & draw ---------------- */

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        var widest = centerPaint.measureText("00")
        for (s in items) widest = max(widest, centerPaint.measureText(s))
        val wantW = (widest + context.uykuDpf(28f)).roundToInt() + paddingLeft + paddingRight
        val wantH = (rowH * visibleRows).roundToInt() + paddingTop + paddingBottom
        setMeasuredDimension(resolveSize(wantW, widthMeasureSpec), resolveSize(wantH, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = (paddingLeft + (width - paddingRight)) / 2f
        val cy = (paddingTop + (height - paddingBottom)) / 2f
        if (drawHighlight) {
            val inset = context.uykuDp(4)
            band.setBounds(
                paddingLeft + inset,
                (cy - rowH / 2f).roundToInt(),
                width - paddingRight - inset,
                (cy + rowH / 2f).roundToInt(),
            )
            band.draw(canvas)
        }
        val n = items.size
        if (n == 0) return

        val maxText = (width - paddingLeft - paddingRight - context.uykuDpf(12f)).coerceAtLeast(1f)
        val fm = centerPaint.fontMetrics
        val baseShift = -(fm.ascent + fm.descent) / 2f
        val first = floor(offset / rowH).toInt() - 4
        val last = first + 9
        for (row in first..last) {
            if (!cyclic && (row < 0 || row >= n)) continue
            val dist = (row * rowH - offset) / rowH
            val angle = dist * step
            if (abs(angle) >= Math.PI / 2 * 0.98) continue
            val y = cy + radius * sin(angle)
            val squash = cos(angle)
            val ad = abs(dist)
            val alpha = ((1f - ad * 0.3f) * squash).coerceIn(0.06f, 1f)
            val scale = (1f - ad * 0.07f).coerceIn(0.78f, 1f)
            val paint = if (ad < 0.5f) centerPaint else sidePaint
            paint.alpha = (alpha * 255).roundToInt()
            val text = items[Math.floorMod(row, n)]
            val shown = TextUtils.ellipsize(text, paint, maxText / scale, TextUtils.TruncateAt.END)
            canvas.save()
            canvas.translate(cx, y)
            canvas.scale(scale, scale * squash)
            canvas.drawText(shown, 0, shown.length, 0f, baseShift, paint)
            canvas.restore()
        }
        centerPaint.alpha = 255
        sidePaint.alpha = 255
    }

    /* ---------------- Touch ---------------- */

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || items.isEmpty()) return false
        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain()
        velocityTracker?.addMovement(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // A vertical wheel owns vertical drags, even inside a scrolling sheet.
                parent?.requestDisallowInterceptTouchEvent(true)
                if (!scroller.isFinished) {
                    scroller.forceFinished(true)
                    settling = false
                    dragging = true
                } else {
                    dragging = false
                }
                normalize()
                downY = event.y
                lastY = event.y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val y = event.y
                if (!dragging && abs(y - downY) > touchSlop) {
                    dragging = true
                    lastY = y
                }
                if (dragging) {
                    var dy = y - lastY
                    if (!cyclic && (offset < 0f || offset > maxOffset())) dy *= 0.4f
                    offset -= dy
                    if (!cyclic) offset = offset.coerceIn(-rowH * 1.5f, maxOffset() + rowH * 1.5f)
                    lastY = y
                    onOffsetChanged()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    val vt = velocityTracker
                    vt?.computeCurrentVelocity(1000, maxFling.toFloat())
                    val vy = vt?.yVelocity ?: 0f
                    val outOfBounds = !cyclic && (offset < 0f || offset > maxOffset())
                    if (abs(vy) > minFling && !outOfBounds) fling(vy) else snapNearest()
                } else {
                    performClick()
                    val cy = (paddingTop + (height - paddingBottom)) / 2f
                    val rows = ((event.y - cy) / rowH).roundToInt()
                    if (rows != 0) scrollByRows(rows) else snapNearest()
                }
                dragging = false
                recycleTracker()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                snapNearest()
                recycleTracker()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    private fun recycleTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    /* ---------------- Keyboard & accessibility ---------------- */

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> if (canMove(-1)) {
                scrollByRows(-1)
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (canMove(1)) {
                scrollByRows(1)
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun canMove(dir: Int): Boolean {
        if (items.isEmpty()) return false
        if (cyclic) return true
        val i = selectedIndex
        return if (dir < 0) i > 0 else i < items.size - 1
    }

    private fun updateDescription() {
        val value = items.getOrNull(selectedIndexNow()) ?: return
        val label = accessibilityLabel
        contentDescription = if (label.isNullOrEmpty()) value else context.getString(R.string.uyku_wheel_desc, label, value)
    }

    private fun selectedIndexNow(): Int = indexAt(targetOffset())

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.NumberPicker"
        info.isScrollable = items.size > 1
        if (canMove(1)) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (canMove(-1)) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> if (canMove(1)) {
                jumpAndNotify(selectedIndex + 1)
                return true
            }
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> if (canMove(-1)) {
                jumpAndNotify(selectedIndex - 1)
                return true
            }
        }
        return super.performAccessibilityAction(action, arguments)
    }

    private fun jumpAndNotify(index: Int) {
        jumpTo(index)
        lastNotified = -1
        settled()
    }

    override fun onDetachedFromWindow() {
        if (!scroller.isFinished) {
            offset = scroller.finalY.toFloat()
            scroller.forceFinished(true)
            settled()
        }
        recycleTracker()
        super.onDetachedFromWindow()
    }
}

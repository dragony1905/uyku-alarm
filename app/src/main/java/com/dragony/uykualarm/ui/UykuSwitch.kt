package com.dragony.uykualarm.ui

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import com.dragony.uykualarm.R

/**
 * iOS-style on/off switch (51 x 31 dp) drawn on a canvas. The track fades from
 * ?attr/uyku_trackFill to ?attr/uyku_accent, the white thumb slides with a soft shadow and
 * stretches a little while pressed.
 *
 * [setChecked] / [isChecked] change the state without calling [onCheckedChange]; the callback
 * runs only when the user taps the switch. The state is not saved by the view: set it from the
 * stored preference in onCreate.
 */
class UykuSwitch @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val trackW = context.uykuDpf(51f)
    private val trackH = context.uykuDpf(31f)
    private val inset = context.uykuDpf(2f)
    private val stretch = context.uykuDpf(6f)

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackRect = RectF()
    private val thumbRect = RectF()
    private val evaluator = ArgbEvaluator()

    private val onColor: Int = context.uykuColor(R.attr.uyku_accent, 0xFF34C759.toInt())
    private val offColor: Int = context.uykuColor(R.attr.uyku_trackFill, 0x1F000000)
    private val offStroke: Int =
        uykuAlpha(context.uykuColor(R.attr.uyku_textPrimary, Color.BLACK), 0.07f)

    private var checkedState = false
    private var progress = 0f
    private var press = 0f
    private var animator: ValueAnimator? = null
    private var pressAnimator: ValueAnimator? = null
    private val useShadowLayer = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    /** Called only when the user changes the switch (tap, TalkBack double tap, keyboard). */
    var onCheckedChange: ((Boolean) -> Unit)? = null

    var isChecked: Boolean
        get() = checkedState
        set(value) = setChecked(value, isAttachedToWindow && isLaidOut)

    init {
        isClickable = true
        isFocusable = true
        isSaveEnabled = false
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeWidth = context.uykuDpf(1f)
        thumbPaint.color = Color.WHITE
        val shadow = if (context.uykuIsNight()) 0x59000000 else 0x33000000
        if (useShadowLayer) {
            thumbPaint.setShadowLayer(context.uykuDpf(3f), 0f, context.uykuDpf(1.5f), shadow)
        } else {
            shadowPaint.color = shadow
        }
    }

    /** Sets the state; [animate] slides the thumb. Never calls [onCheckedChange]. */
    fun setChecked(v: Boolean, animate: Boolean) {
        val target = if (v) 1f else 0f
        if (v == checkedState) {
            if (!animate && animator?.isRunning != true) {
                progress = target
                invalidate()
            }
            return
        }
        checkedState = v
        animator?.cancel()
        animator = null
        if (animate) {
            animator = ValueAnimator.ofFloat(progress, target).apply {
                duration = 260L
                interpolator = PathInterpolator(0.32f, 0.72f, 0f, 1f)
                addUpdateListener {
                    progress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            progress = target
            invalidate()
        }
    }

    fun toggle() {
        setChecked(!checkedState, true)
    }

    override fun performClick(): Boolean {
        val newValue = !checkedState
        setChecked(newValue, true)
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        onCheckedChange?.invoke(newValue)
        return super.performClick()
    }

    override fun setPressed(pressed: Boolean) {
        val was = isPressed
        super.setPressed(pressed)
        if (was == pressed) return
        pressAnimator?.cancel()
        pressAnimator = ValueAnimator.ofFloat(press, if (pressed) 1f else 0f).apply {
            duration = if (pressed) 140L else 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                press = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.45f
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = (trackW + 0.5f).toInt() + paddingLeft + paddingRight
        val h = (trackH + 0.5f).toInt() + paddingTop + paddingBottom
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val left = paddingLeft + (width - paddingLeft - paddingRight - trackW) / 2f
        val top = paddingTop + (height - paddingTop - paddingBottom - trackH) / 2f
        trackRect.set(left, top, left + trackW, top + trackH)
        val p = progress.coerceIn(0f, 1f)
        val radius = trackH / 2f

        trackPaint.color = evaluator.evaluate(p, offColor, onColor) as Int
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint)
        if (p < 1f) {
            strokePaint.color = uykuAlpha(offStroke, ((offStroke ushr 24) / 255f) * (1f - p))
            val half = strokePaint.strokeWidth / 2f
            trackRect.inset(half, half)
            canvas.drawRoundRect(trackRect, radius - half, radius - half, strokePaint)
        }

        val r = radius - inset
        val startX = left + inset + r
        val endX = left + trackW - inset - r
        val cx = startX + (endX - startX) * p
        val cy = top + radius
        val extra = stretch * press
        thumbRect.set(cx - r - extra * p, cy - r, cx + r + extra * (1f - p), cy + r)
        if (!useShadowLayer) {
            thumbRect.offset(0f, context.uykuDpf(1f))
            canvas.drawRoundRect(thumbRect, r, r, shadowPaint)
            thumbRect.offset(0f, -context.uykuDpf(1f))
        }
        canvas.drawRoundRect(thumbRect, r, r, thumbPaint)
    }

    override fun getAccessibilityClassName(): CharSequence = android.widget.Switch::class.java.name

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isCheckable = true
        info.isChecked = checkedState
    }

    override fun onInitializeAccessibilityEvent(event: AccessibilityEvent) {
        super.onInitializeAccessibilityEvent(event)
        event.isChecked = checkedState
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        pressAnimator?.cancel()
        pressAnimator = null
        progress = if (checkedState) 1f else 0f
        press = 0f
        super.onDetachedFromWindow()
    }
}

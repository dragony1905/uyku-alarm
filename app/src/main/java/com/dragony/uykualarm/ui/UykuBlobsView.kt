package com.dragony.uykualarm.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import com.dragony.uykualarm.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * The colorful light behind the glass: four large, soft blobs in the accent's colors that drift
 * slowly. Blurred with RenderEffect on Android 12+. Put it as the first match_parent child of a
 * screen's root. When ?attr/uyku_showBlobs is false (pure black / pure white) it hides itself.
 */
class UykuBlobsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private class Blob(
        val color: Int,
        val x: Float,
        val y: Float,
        val r: Float,
        val phase: Float,
        val driftX: Float,
        val driftY: Float,
    ) {
        var shader: Shader? = null
    }

    private val enabledByTheme = context.uykuBool(R.attr.uyku_showBlobs, true)
    private val blurred = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    private val blobs = listOf(
        Blob(color(R.attr.uyku_blob1), 0.10f, 0.08f, 0.58f, 0.00f, 0.12f, 0.06f),
        Blob(color(R.attr.uyku_blob2), 0.95f, 0.30f, 0.50f, 0.27f, 0.10f, 0.08f),
        Blob(color(R.attr.uyku_blob3), 0.15f, 0.72f, 0.46f, 0.52f, 0.11f, 0.05f),
        Blob(color(R.attr.uyku_blob4), 0.88f, 0.96f, 0.44f, 0.78f, 0.09f, 0.07f),
    )
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private var t = 0f
    private var animator: ValueAnimator? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
        isFocusable = false
        if (!enabledByTheme) {
            visibility = GONE
            setWillNotDraw(true)
        } else if (blurred) {
            UykuGlass.blur(this, 80f)
        }
    }

    private fun color(attr: Int): Int = context.uykuColor(attr, Color.TRANSPARENT)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!enabledByTheme) return
        val size = max(w, h).toFloat()
        val mid = if (blurred) 0.55f else 0.45f
        blobs.forEach { b ->
            val radius = max(1f, size * b.r)
            b.shader = RadialGradient(
                0f, 0f, radius,
                intArrayOf(b.color, scaleAlpha(b.color, 0.55f), b.color and 0x00FFFFFF),
                floatArrayOf(0f, mid, 1f),
                Shader.TileMode.CLAMP,
            )
        }
    }

    private fun scaleAlpha(color: Int, f: Float): Int {
        val a = ((color ushr 24) * f).toInt().coerceIn(0, 255)
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!enabledByTheme) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val size = max(w, h)
        for (b in blobs) {
            val shader = b.shader ?: continue
            val a = (2.0 * PI * (t + b.phase)).toFloat()
            val cx = w * (b.x + b.driftX * sin(a))
            val cy = h * (b.y + b.driftY * cos(a + 1.3f))
            val scale = 1f + 0.06f * sin(2f * a)
            paint.shader = shader
            canvas.save()
            canvas.translate(cx, cy)
            canvas.scale(scale, scale)
            canvas.drawCircle(0f, 0f, size * b.r, paint)
            canvas.restore()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startDrift()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        val a = animator ?: return
        if (visibility == VISIBLE) {
            if (a.isPaused) a.resume()
        } else if (a.isRunning) {
            a.pause()
        }
    }

    private fun startDrift() {
        if (!enabledByTheme || animator != null) return
        // Honors "Remove animations" (animator duration scale 0)
        if (!ValueAnimator.areAnimatorsEnabled()) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 22_000L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = LinearInterpolator()
            addUpdateListener {
                t = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }
}

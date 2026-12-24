package com.dragony.uykualarm.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.annotation.AttrRes
import androidx.annotation.ColorInt
import androidx.annotation.FontRes
import androidx.annotation.RequiresApi
import androidx.core.content.res.ResourcesCompat
import com.dragony.uykualarm.R
import com.google.android.material.color.MaterialColors

/* ---------------- Units, theme values, fonts ---------------- */

internal fun Context.uykuDp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

internal fun Context.uykuDpf(v: Float): Float = v * resources.displayMetrics.density

internal fun Context.uykuSpf(v: Float): Float =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

/** Resolves a color theme attribute such as R.attr.uyku_glassFill. */
@ColorInt
internal fun Context.uykuColor(@AttrRes attr: Int, @ColorInt fallback: Int = Color.MAGENTA): Int =
    MaterialColors.getColor(this, attr, fallback)

/** Resolves a boolean theme attribute such as R.attr.uyku_showBlobs. */
internal fun Context.uykuBool(@AttrRes attr: Int, fallback: Boolean): Boolean {
    val tv = TypedValue()
    if (!theme.resolveAttribute(attr, tv, true)) return fallback
    return if (tv.type == TypedValue.TYPE_INT_BOOLEAN) tv.data != 0 else fallback
}

internal fun Context.uykuIsNight(): Boolean =
    (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

/** One Inter weight from :core (R.font.inter_regular / _medium / _semibold / _bold). */
internal fun Context.uykuFont(@FontRes res: Int): Typeface =
    try {
        ResourcesCompat.getFont(this, res) ?: Typeface.DEFAULT
    } catch (e: Exception) {
        Typeface.DEFAULT
    }

/** Same color with a new alpha (0..1). */
@ColorInt
internal fun uykuAlpha(@ColorInt color: Int, alpha: Float): Int =
    (((alpha.coerceIn(0f, 1f) * 255f).toInt()) shl 24) or (color and 0x00FFFFFF)

/* ---------------- Motion ---------------- */

/**
 * Press feedback: shrinks to [scale] while held and springs back with a little overshoot.
 * Returns false so normal click handling still runs.
 */
@SuppressLint("ClickableViewAccessibility")
internal fun View.uykuPressSpring(scale: Float = 0.95f) {
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> v.animate()
                .scaleX(scale).scaleY(scale)
                .setDuration(110L)
                .setInterpolator(DecelerateInterpolator())
                .start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate()
                .scaleX(1f).scaleY(1f)
                .setDuration(420L)
                .setInterpolator(OvershootInterpolator(2.6f))
                .start()
        }
        false
    }
}

/* ---------------- Liquid Glass surfaces ---------------- */

internal object UykuGlass {

    /**
     * A glass card: translucent fill with a 1dp light stroke, and a sheen that fades out
     * towards the middle. In the plain black / white modes the theme makes the fill opaque
     * and the sheen transparent.
     */
    fun card(ctx: Context, radiusDp: Float = 26f): Drawable {
        val r = ctx.uykuDpf(radiusDp)
        val base = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = r
            setColor(ctx.uykuColor(R.attr.uyku_glassFill, Color.TRANSPARENT))
            setStroke(ctx.uykuDp(1), ctx.uykuColor(R.attr.uyku_glassStroke, Color.TRANSPARENT))
        }
        val sheenColor = ctx.uykuColor(R.attr.uyku_glassSheen, Color.TRANSPARENT)
        val sheen = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(sheenColor, sheenColor and 0x00FFFFFF, sheenColor and 0x00FFFFFF),
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = r
        }
        return LayerDrawable(arrayOf<Drawable>(base, sheen)).apply {
            val inset = ctx.uykuDp(1)
            setLayerInset(1, inset, inset, inset, inset)
        }
    }

    /** A fully rounded glass pill (height decides the radius). */
    fun pill(ctx: Context): Drawable = card(ctx, 999f)

    /** A round glass button background. */
    fun circle(ctx: Context): Drawable {
        val base = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ctx.uykuColor(R.attr.uyku_glassFill, Color.TRANSPARENT))
            setStroke(ctx.uykuDp(1), ctx.uykuColor(R.attr.uyku_glassStroke, Color.TRANSPARENT))
        }
        val sheenColor = ctx.uykuColor(R.attr.uyku_glassSheen, Color.TRANSPARENT)
        val sheen = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(sheenColor, sheenColor and 0x00FFFFFF),
        ).apply { shape = GradientDrawable.OVAL }
        return LayerDrawable(arrayOf<Drawable>(base, sheen)).apply {
            val inset = ctx.uykuDp(1)
            setLayerInset(1, inset, inset, inset, inset)
        }
    }

    /** The main call-to-action pill: accent gradient with a soft white sheen on top. */
    fun accentPill(ctx: Context): Drawable {
        val a1 = ctx.uykuColor(R.attr.uyku_accent, Color.BLUE)
        val a2 = ctx.uykuColor(R.attr.uyku_accent2, a1)
        val r = ctx.uykuDpf(999f)
        val base = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(a1, a2)).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = r
        }
        val sheen = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x40FFFFFF, 0x00FFFFFF, 0x00FFFFFF),
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = r
            setStroke(ctx.uykuDp(1), 0x33FFFFFF)
        }
        return LayerDrawable(arrayOf<Drawable>(base, sheen))
    }

    /** A small rounded-square tile tinted with the accent, behind a stat icon. */
    fun iconTile(ctx: Context, @ColorInt color: Int, radiusDp: Float = 12f): Drawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = ctx.uykuDpf(radiusDp)
            setColor(uykuAlpha(color, 0.16f))
        }

    /** Blurs the view's own drawing on Android 12+; no-op on older versions. */
    fun blur(view: View, radius: Float) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Api31.blur(view, radius)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private object Api31 {
        fun blur(view: View, radius: Float) {
            view.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
        }
    }
}

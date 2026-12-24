package com.dragony.uykualarm.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.dragony.uykualarm.R
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 24-hour time picker: an hour wheel (00–23) and a minute wheel (00–59), both cyclic,
 * with a ":" between them and one glass band across both centered rows.
 */
class UykuTimeWheel @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    private val hourWheel = UykuWheelPicker(context)
    private val minuteWheel = UykuWheelPicker(context)
    private val colon = TextView(context)
    private val band: Drawable = UykuGlass.card(context, 14f)
    private var listener: ((hour: Int, minute: Int) -> Unit)? = null

    val hour: Int get() = hourWheel.selectedIndex
    val minute: Int get() = minuteWheel.selectedIndex

    /** Rows shown by both wheels (odd, default 5). */
    var visibleRows: Int
        get() = hourWheel.visibleRows
        set(value) {
            hourWheel.visibleRows = value
            minuteWheel.visibleRows = value
        }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        val padH = context.uykuDp(6)
        setPadding(padH, 0, padH, 0)
        setWillNotDraw(false)

        hourWheel.setItems((0..23).map { String.format(Locale.ROOT, "%02d", it) })
        hourWheel.cyclic = true
        hourWheel.drawHighlight = false
        hourWheel.accessibilityLabel = context.getString(R.string.uyku_wheel_hour)

        minuteWheel.setItems((0..59).map { String.format(Locale.ROOT, "%02d", it) })
        minuteWheel.cyclic = true
        minuteWheel.drawHighlight = false
        minuteWheel.accessibilityLabel = context.getString(R.string.uyku_wheel_minute)

        colon.text = ":"
        colon.setTextColor(context.uykuColor(R.attr.uyku_textPrimary, Color.BLACK))
        colon.typeface = context.uykuFont(R.font.inter_semibold)
        colon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        colon.includeFontPadding = false
        colon.gravity = Gravity.CENTER
        colon.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        // Inter's colon sits a little low next to tabular digits; nudge it up.
        colon.translationY = -context.uykuDpf(1.5f)

        addView(hourWheel, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(colon, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginStart = context.uykuDp(2)
            marginEnd = context.uykuDp(2)
        })
        addView(minuteWheel, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        hourWheel.setOnSelectedListener { listener?.invoke(hour, minute) }
        minuteWheel.setOnSelectedListener { listener?.invoke(hour, minute) }
    }

    fun setTime(hour: Int, minute: Int) {
        hourWheel.selectedIndex = hour.coerceIn(0, 23)
        minuteWheel.selectedIndex = minute.coerceIn(0, 59)
    }

    fun setOnTimeChangedListener(l: ((hour: Int, minute: Int) -> Unit)?) {
        listener = l
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (hourWheel.height > 0) {
            val cy = hourWheel.top + hourWheel.height / 2f
            val half = context.uykuDpf(22f)
            val inset = context.uykuDp(2)
            band.setBounds(
                hourWheel.left + inset,
                (cy - half).roundToInt(),
                minuteWheel.right - inset,
                (cy + half).roundToInt(),
            )
            band.draw(canvas)
        }
        super.dispatchDraw(canvas)
    }
}

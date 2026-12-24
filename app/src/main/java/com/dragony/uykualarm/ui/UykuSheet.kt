package com.dragony.uykualarm.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.animation.PathInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.dragony.uykualarm.R

/**
 * Liquid Glass bottom sheets: a floating rounded glass card (over a solid base so text stays
 * readable) that slides up from the bottom with the screen dimmed behind it. A handle bar,
 * a title, optional content and one or two pill buttons.
 */
object UykuSheet {

    private const val RED = 0xFFFF3B30.toInt()
    private val easeOut = PathInterpolator(0.32f, 0.72f, 0f, 1f)
    private val easeIn = PathInterpolator(0.4f, 0f, 1f, 1f)

    /** Glass bottom sheet. The primary button runs [onPrimary] and closes the sheet. */
    fun show(
        activity: Activity,
        title: CharSequence,
        content: View?,
        primary: CharSequence,
        onPrimary: () -> Unit,
        secondary: CharSequence? = null,
        onSecondary: (() -> Unit)? = null,
        destructive: Boolean = false,
    ): Dialog = showValidated(
        activity, title, content, primary,
        { onPrimary(); true },
        secondary, onSecondary, destructive,
    )

    /**
     * Like [show], but the sheet only closes when [onPrimary] returns true (e.g. after a check
     * passed); returning false keeps it open.
     */
    fun showValidated(
        activity: Activity,
        title: CharSequence,
        content: View?,
        primary: CharSequence,
        onPrimary: () -> Boolean,
        secondary: CharSequence? = null,
        onSecondary: (() -> Unit)? = null,
        destructive: Boolean = false,
    ): Dialog {
        val ctx: Context = activity
        val dialog = SheetDialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = FrameLayout(ctx)
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val radius = 30f
            val solid = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = ctx.uykuDpf(radius)
                setColor(ctx.uykuColor(android.R.attr.colorBackground, Color.WHITE))
            }
            background = LayerDrawable(arrayOf(solid, UykuGlass.card(ctx, radius)))
            setPadding(ctx.uykuDp(20), ctx.uykuDp(8), ctx.uykuDp(20), ctx.uykuDp(20))
            isClickable = true // taps on the card never fall through to the dim
        }
        dialog.card = card
        val side = ctx.uykuDp(10)
        root.addView(card, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { setMargins(side, 0, side, side) })

        // Handle bar
        card.addView(View(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = ctx.uykuDpf(3f)
                setColor(uykuAlpha(ctx.uykuColor(R.attr.uyku_textMuted, Color.GRAY), 0.4f))
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(ctx.uykuDp(38), ctx.uykuDp(5)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })

        // Title
        card.addView(TextView(ctx, null, 0, R.style.Uyku_Text_Title).apply {
            text = title
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            ViewCompat.setAccessibilityHeading(this, true)
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = ctx.uykuDp(14) })

        // Content (scrolls if the screen is short; shrinks before the buttons do)
        if (content != null) {
            (content.parent as? ViewGroup)?.removeView(content)
            val scroll = ScrollView(ctx).apply {
                isFillViewport = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                isVerticalScrollBarEnabled = false
                clipToPadding = false
                addView(content, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                ))
            }
            card.addView(scroll, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f,
            ).apply { topMargin = ctx.uykuDp(16) })
        }

        // Buttons
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val primaryBtn = pillButton(ctx, primary, if (destructive) PillKind.DESTRUCTIVE else PillKind.PRIMARY)
        if (secondary != null) {
            val secondaryBtn = pillButton(ctx, secondary, PillKind.SECONDARY)
            secondaryBtn.setOnClickListener {
                if (dialog.closing) return@setOnClickListener
                onSecondary?.invoke()
                dialog.dismissAnimated()
            }
            row.addView(secondaryBtn, LinearLayout.LayoutParams(0, ctx.uykuDp(52), 1f))
            row.addView(View(ctx), LinearLayout.LayoutParams(ctx.uykuDp(10), 1))
        }
        primaryBtn.setOnClickListener {
            if (dialog.closing) return@setOnClickListener
            if (onPrimary()) dialog.dismissAnimated()
        }
        row.addView(primaryBtn, LinearLayout.LayoutParams(0, ctx.uykuDp(52), 1f))
        card.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = ctx.uykuDp(20) })

        // Navigation bar insets (only non-zero when the window draws behind the bar).
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            v.setPadding(nav.left, 0, nav.right, nav.bottom)
            insets
        }

        dialog.setContentView(root)
        dialog.setCanceledOnTouchOutside(true)
        dialog.setCancelable(true)
        dialog.show()
        dialog.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.BOTTOM)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(if (ctx.uykuIsNight()) 0.55f else 0.32f)
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            w.setWindowAnimations(0)
        }

        // Slide up + fade in
        card.alpha = 0f
        card.translationY = ctx.uykuDpf(320f)
        card.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(360L)
            .setInterpolator(easeOut)
            .start()
        return dialog
    }

    /** Text input sheet; [onDone] gets the trimmed text. Done on the keyboard submits too. */
    fun input(activity: Activity, title: CharSequence, initial: String, hint: CharSequence, onDone: (String) -> Unit) {
        val ctx: Context = activity
        val field = EditText(ctx).apply {
            setText(initial)
            this.hint = hint
            background = UykuGlass.pill(ctx)
            setPadding(ctx.uykuDp(20), ctx.uykuDp(15), ctx.uykuDp(20), ctx.uykuDp(15))
            typeface = ctx.uykuFont(R.font.inter_medium)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(ctx.uykuColor(R.attr.uyku_textPrimary, Color.BLACK))
            setHintTextColor(ctx.uykuColor(R.attr.uyku_textMuted, Color.GRAY))
            val accent = ctx.uykuColor(R.attr.uyku_accent, Color.BLUE)
            highlightColor = uykuAlpha(accent, 0.3f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                setTextCursorDrawable(GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = ctx.uykuDpf(1f)
                    setColor(accent)
                    setSize(ctx.uykuDp(2), ctx.uykuDp(20))
                })
            }
            setSingleLine(true)
            maxLines = 1
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSelection(text?.length ?: 0)
        }
        val box = FrameLayout(ctx).apply {
            setPadding(0, ctx.uykuDp(2), 0, ctx.uykuDp(2))
            addView(field, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }
        var submitted = false
        val dialog = show(
            activity, title, box,
            primary = activity.getString(R.string.uyku_done),
            onPrimary = {
                if (!submitted) {
                    submitted = true
                    hideKeyboard(field)
                    onDone(field.text?.toString()?.trim() ?: "")
                }
            },
            secondary = activity.getString(R.string.uyku_cancel),
            onSecondary = { hideKeyboard(field) },
        )
        field.setOnEditorActionListener { _, actionId, event ->
            val enter = event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_DONE || enter) {
                if (!submitted) {
                    submitted = true
                    hideKeyboard(field)
                    onDone(field.text?.toString()?.trim() ?: "")
                    dialog.cancel() // slides the sheet down
                }
                true
            } else {
                false
            }
        }
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
        )
        field.requestFocus()
        field.postDelayed({
            if (dialog.isShowing) {
                val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
            }
        }, 220L)
    }

    /** Wheel choice sheet over [items]; [onPick] gets the chosen index. */
    fun choose(activity: Activity, title: CharSequence, items: List<String>, selected: Int, onPick: (Int) -> Unit) {
        val wheel = UykuWheelPicker(activity).apply {
            setItems(items)
            selectedIndex = selected
            accessibilityLabel = title
        }
        show(
            activity, title, wheel,
            primary = activity.getString(R.string.uyku_done),
            onPrimary = { onPick(wheel.selectedIndex) },
            secondary = activity.getString(R.string.uyku_cancel),
        )
    }

    /** Time sheet with a 24-hour [UykuTimeWheel]. */
    fun time(activity: Activity, title: CharSequence, hour: Int, minute: Int, onPick: (Int, Int) -> Unit) {
        val wheel = UykuTimeWheel(activity).apply { setTime(hour, minute) }
        val box = FrameLayout(activity).apply {
            addView(wheel, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL,
            ))
        }
        show(
            activity, title, box,
            primary = activity.getString(R.string.uyku_done),
            onPrimary = { onPick(wheel.hour, wheel.minute) },
            secondary = activity.getString(R.string.uyku_cancel),
        )
    }

    /* ---------------- Helpers ---------------- */

    private enum class PillKind { PRIMARY, SECONDARY, DESTRUCTIVE }

    private fun pillButton(ctx: Context, label: CharSequence, kind: PillKind): TextView =
        TextView(ctx).apply {
            text = label
            gravity = Gravity.CENTER
            typeface = ctx.uykuFont(R.font.inter_semibold)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            includeFontPadding = false
            maxLines = 1
            setPadding(ctx.uykuDp(14), 0, ctx.uykuDp(14), 0)
            when (kind) {
                PillKind.PRIMARY -> {
                    background = UykuGlass.accentPill(ctx)
                    setTextColor(Color.WHITE)
                }
                PillKind.DESTRUCTIVE -> {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = ctx.uykuDpf(999f)
                        setColor(RED)
                    }
                    setTextColor(Color.WHITE)
                }
                PillKind.SECONDARY -> {
                    background = UykuGlass.pill(ctx)
                    setTextColor(ctx.uykuColor(R.attr.uyku_textPrimary, Color.BLACK))
                }
            }
            isClickable = true
            isFocusable = true
            uykuPressSpring(0.96f)
            ViewCompat.setAccessibilityDelegate(this, object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = "android.widget.Button"
                }
            })
        }

    /** A Dialog whose close (button, back, tap outside) slides the card down first. */
    private class SheetDialog(activity: Activity) : Dialog(activity) {
        var card: View? = null
        var closing = false
            private set

        fun dismissAnimated() = closeAnimated { safeDismiss() }

        override fun cancel() {
            closeAnimated { superCancel() }
        }

        private fun superCancel() {
            try {
                super.cancel()
            } catch (e: IllegalArgumentException) {
                // Window already gone (activity finished).
            }
        }

        private fun safeDismiss() {
            try {
                if (isShowing) dismiss()
            } catch (e: IllegalArgumentException) {
                // Window already gone (activity finished).
            }
        }

        private fun closeAnimated(end: () -> Unit) {
            if (closing) return
            closing = true
            val c = card
            if (c == null || !c.isAttachedToWindow) {
                end()
                return
            }
            val distance = if (c.height > 0) c.height.toFloat() + c.context.uykuDpf(24f) else c.context.uykuDpf(320f)
            c.animate()
                .alpha(0f)
                .translationY(distance)
                .setDuration(220L)
                .setInterpolator(easeIn)
                .withEndAction { end() }
                .start()
        }
    }

    private fun hideKeyboard(view: View) {
        val imm = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }
}

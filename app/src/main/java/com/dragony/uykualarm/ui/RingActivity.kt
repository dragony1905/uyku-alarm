package com.dragony.uykualarm.ui

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.dragony.uykualarm.R
import com.dragony.uykualarm.alarm.UykuRingService
import com.dragony.uykualarm.alarm.UykuScheduler
import com.dragony.uykualarm.data.UykuStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The ringing alarm, full screen and over the lock screen: big clock, Snooze, and a
 * slide-to-turn-off track. Back does nothing; the screen closes itself when the ring stops.
 */
class RingActivity : UykuBaseActivity() {

    companion object {
        const val EXTRA_ALARM_ID = "alarm_id"
    }

    private val handler = Handler(Looper.getMainLooper())
    private var alarmId = -1
    private var closed = false
    private var receiverOn = false

    private lateinit var timeView: TextView
    private lateinit var ampmView: TextView
    private lateinit var dateView: TextView
    private lateinit var labelView: TextView
    private lateinit var glow: View
    private lateinit var snoozeBtn: View
    private lateinit var snoozeText: TextView
    private lateinit var track: View
    private lateinit var fill: View
    private lateinit var hint: TextView
    private lateinit var thumb: ImageView

    private var glowAnim: ObjectAnimator? = null
    private var thumbAnim: ValueAnimator? = null
    private var thumbInset = 0

    private val stopReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val id = intent?.getIntExtra(UykuRingService.EXTRA_ALARM_ID, -1) ?: -1
            if (id == -1 || id == alarmId || UykuStore.ringingId(this@RingActivity) == -1) close()
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            updateClock()
            handler.postDelayed(this, 1000L - (System.currentTimeMillis() % 1000L) + 10L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreen()

        alarmId = pickAlarmId(intent)
        if (alarmId <= 0) {
            closed = true
            finish()
            return
        }
        setContentView(R.layout.uyku_activity_ring)

        timeView = findViewById(R.id.uyku_ring_time)
        ampmView = findViewById(R.id.uyku_ring_ampm)
        dateView = findViewById(R.id.uyku_ring_date)
        labelView = findViewById(R.id.uyku_ring_label)
        glow = findViewById(R.id.uyku_ring_glow)
        snoozeBtn = findViewById(R.id.uyku_ring_snooze)
        snoozeText = findViewById(R.id.uyku_ring_snooze_text)
        track = findViewById(R.id.uyku_ring_slide)
        fill = findViewById(R.id.uyku_ring_slide_fill)
        hint = findViewById(R.id.uyku_ring_slide_hint)
        thumb = findViewById(R.id.uyku_ring_thumb)

        applyInsets()
        setupGlass()
        setupSlider()
        bindAlarm()

        snoozeBtn.uykuPressSpring(0.96f)
        snoozeBtn.setOnClickListener { snooze() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // A ringing alarm can't be backed out of: Snooze or Turn off
            }
        })

        ContextCompat.registerReceiver(
            this, stopReceiver, IntentFilter(UykuRingService.ACTION_RING_STOPPED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        receiverOn = true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (closed) return
        val id = pickAlarmId(intent)
        if (id > 0 && id != alarmId) {
            alarmId = id
            resetThumb()
            bindAlarm()
        }
    }

    override fun onStart() {
        super.onStart()
        if (closed) return
        handler.removeCallbacks(tick)
        handler.post(tick)
        if (glowAnim?.isStarted != true) glowAnim?.start()
    }

    override fun onResume() {
        super.onResume()
        if (!closed && UykuStore.ringingId(this) == -1) close()
    }

    override fun onStop() {
        handler.removeCallbacks(tick)
        glowAnim?.cancel()
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        glowAnim?.cancel()
        thumbAnim?.cancel()
        if (receiverOn) {
            receiverOn = false
            try {
                unregisterReceiver(stopReceiver)
            } catch (e: Exception) {
            }
        }
        super.onDestroy()
    }

    /* ---------------- Setup ---------------- */

    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            val flags = WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            window.addFlags(flags)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** The intent's alarm, else the one ringing now; -1 when nothing rings. */
    private fun pickAlarmId(i: Intent?): Int {
        val ringing = UykuStore.ringingId(this)
        if (ringing <= 0) return -1
        val fromIntent = i?.getIntExtra(EXTRA_ALARM_ID, -1) ?: -1
        return if (fromIntent > 0 && fromIntent == ringing) fromIntent else ringing
    }

    private fun applyInsets() {
        val content = findViewById<View>(R.id.uyku_ring_content)
        val padH = uykuDp(24)
        val padV = uykuDp(20)
        ViewCompat.setOnApplyWindowInsetsListener(content) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(padH + b.left, padV + b.top, padH + b.right, padV + b.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(content)
    }

    private fun setupGlass() {
        val accent = uykuColor(R.attr.uyku_accent, Color.BLUE)
        val accent2 = uykuColor(R.attr.uyku_accent2, accent)

        findViewById<View>(R.id.uyku_ring_icon).background = UykuGlass.circle(this)
        snoozeBtn.background = UykuGlass.pill(this)

        val glowSize = uykuDpf(300f)
        glow.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setGradientType(GradientDrawable.RADIAL_GRADIENT)
            setGradientRadius(glowSize / 2f)
            setColors(intArrayOf(uykuAlpha(accent, 0.42f), uykuAlpha(accent, 0.14f), uykuAlpha(accent, 0f)))
        }
        glowAnim = ObjectAnimator.ofPropertyValuesHolder(
            glow,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.86f, 1.08f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.86f, 1.08f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.55f, 1f),
        ).apply {
            duration = 2600L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
        }

        track.background = UykuGlass.pill(this)
        fill.background = UykuGlass.accentPill(this)
        thumb.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(accent, accent2)).apply {
            shape = GradientDrawable.OVAL
            setStroke(uykuDp(1), 0x40FFFFFF)
        }
        thumb.elevation = uykuDpf(3f)
    }

    private fun bindAlarm() {
        val alarm = UykuStore.alarm(this, alarmId)
        labelView.text = alarm?.label?.trim()?.takeIf { it.isNotEmpty() } ?: getString(R.string.uyku_al_alarm)
        val minutes = UykuStore.snoozeMinutes(this)
        snoozeText.text = getString(R.string.uyku_al_snooze_pill, minutes)
        snoozeBtn.contentDescription = getString(R.string.uyku_al_snooze_cd, minutes)
        updateClock()
    }

    private fun updateClock() {
        val now = Date()
        val locale = currentLocale()
        val is24 = DateFormat.is24HourFormat(this)
        timeView.text = SimpleDateFormat(if (is24) "HH:mm" else "h:mm", locale).format(now)
        if (is24) {
            ampmView.visibility = View.GONE
        } else {
            ampmView.visibility = View.VISIBLE
            ampmView.text = SimpleDateFormat("a", locale).format(now)
        }
        dateView.text = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), locale).format(now)
    }

    private fun currentLocale(): Locale {
        val list = resources.configuration.locales
        return if (list.size() > 0) list[0] else Locale.getDefault()
    }

    /* ---------------- Slide to turn off ---------------- */

    @SuppressLint("ClickableViewAccessibility")
    private fun setupSlider() {
        thumbInset = uykuDp(6)
        // TalkBack / switch access: a double tap "clicks" the track
        track.setOnClickListener { turnOff() }
        ViewCompat.setAccessibilityDelegate(track, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Button"
            }
        })

        val grab = uykuDp(28)
        var downX = 0f
        var startTx = 0f
        var dragging = false
        // Finger touches never click: only a real drag to the end turns the alarm off
        track.setOnTouchListener { _, e ->
            val max = maxTravel()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val left = thumb.left + thumb.translationX
                    dragging = e.x >= left - grab && e.x <= left + thumb.width + grab
                    if (dragging) {
                        thumbAnim?.cancel()
                        downX = e.x
                        startTx = thumb.translationX
                        track.parent?.requestDisallowInterceptTouchEvent(true)
                        thumb.animate().scaleX(1.06f).scaleY(1.06f).setDuration(120L).start()
                    }
                }
                MotionEvent.ACTION_MOVE -> if (dragging) {
                    setThumb((startTx + e.x - downX).coerceIn(0f, max))
                }
                MotionEvent.ACTION_UP -> if (dragging) {
                    dragging = false
                    thumb.animate().scaleX(1f).scaleY(1f).setDuration(160L).start()
                    if (thumb.translationX >= max * 0.86f) {
                        setThumb(max)
                        turnOff()
                    } else {
                        springBack()
                    }
                }
                MotionEvent.ACTION_CANCEL -> if (dragging) {
                    dragging = false
                    thumb.animate().scaleX(1f).scaleY(1f).setDuration(160L).start()
                    springBack()
                }
            }
            true
        }
    }

    private fun maxTravel(): Float =
        (track.width - thumb.width - 2 * thumbInset).toFloat().coerceAtLeast(1f)

    private fun setThumb(tx: Float) {
        thumb.translationX = tx
        val f = (tx / maxTravel()).coerceIn(0f, 1f)
        hint.alpha = (1f - f * 1.6f).coerceIn(0f, 1f)
        fill.alpha = 0.3f + 0.7f * f
        val lp = fill.layoutParams
        val w = (thumbInset * 2 + thumb.width + tx).toInt().coerceAtLeast(1)
        if (lp.width != w) {
            lp.width = w
            fill.layoutParams = lp
        }
    }

    private fun springBack() {
        thumbAnim?.cancel()
        thumbAnim = ValueAnimator.ofFloat(thumb.translationX, 0f).apply {
            duration = 420L
            interpolator = OvershootInterpolator(1.4f)
            addUpdateListener { setThumb((it.animatedValue as Float).coerceAtLeast(0f)) }
            start()
        }
    }

    private fun resetThumb() {
        thumbAnim?.cancel()
        if (thumb.width > 0) setThumb(0f) else thumb.translationX = 0f
    }

    /* ---------------- Actions ---------------- */

    private fun snooze() {
        if (closed) return
        UykuScheduler.snooze(this, alarmId)
        close()
    }

    private fun turnOff() {
        if (closed) return
        UykuScheduler.dismiss(this, alarmId)
        close()
    }

    private fun close() {
        if (closed) return
        closed = true
        handler.removeCallbacksAndMessages(null)
        finishAndRemoveTask()
    }
}

package com.dragony.uykualarm.alarm

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.dragony.uykualarm.data.UykuAlarm
import com.dragony.uykualarm.data.UykuStore
import com.dragony.uykualarm.ui.RingActivity
import java.util.Calendar

/**
 * Rings one alarm: a foreground service (type mediaPlayback) that plays the chosen sound on the
 * alarm stream, gently rising for "gentle" alarms, vibrates, and shows the full-screen RingActivity.
 * Stops on Snooze / Turn off (stopService or the "stop" action) or by itself after
 * UykuStore.autoStopMinutes, which counts as a missed alarm.
 */
class UykuRingService : Service() {

    companion object {
        const val ACTION_STOP = "stop"
        const val ACTION_RING_STOPPED = "com.dragony.uykualarm.RING_STOPPED"
        const val EXTRA_ALARM_ID = "alarm_id"

        private const val VOL_MIN = 0.03f
        private const val STEP_MS = 250L

        /** Starts ringing [alarmId]; false when Android didn't allow the service to start. */
        fun start(ctx: Context, alarmId: Int): Boolean {
            val i = Intent(ctx, UykuRingService::class.java).putExtra(EXTRA_ALARM_ID, alarmId)
            return try {
                ContextCompat.startForegroundService(ctx, i)
                true
            } catch (e: Exception) {
                false
            }
        }

        fun stop(ctx: Context) {
            try {
                ctx.stopService(Intent(ctx, UykuRingService::class.java))
            } catch (e: Exception) {
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var currentId = -1
    private var ringing = false
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var focusRequest: AudioFocusRequest? = null
    private var fadeStart = 0L
    private var fadeMs = 0L

    private val alarmAttrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    /** Volume rises with an ease-in curve from VOL_MIN to full over fadeMs. */
    private val fadeTick = object : Runnable {
        override fun run() {
            val p = player ?: return
            val f = if (fadeMs <= 0L) 1f
            else ((SystemClock.elapsedRealtime() - fadeStart).toFloat() / fadeMs).coerceIn(0f, 1f)
            val v = VOL_MIN + (1f - VOL_MIN) * f * f
            try {
                p.setVolume(v, v)
            } catch (e: IllegalStateException) {
                return
            }
            if (f < 1f) handler.postDelayed(this, STEP_MS)
        }
    }

    private val softVibration = Runnable { startVibration(strong = false) }
    private val strongVibration = Runnable { startVibration(strong = true) }
    private val autoStop = Runnable { onAutoStop() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            finishRing()
            stopSelf()
            return START_NOT_STICKY
        }
        val id = intent?.getIntExtra(EXTRA_ALARM_ID, -1) ?: -1
        val alarm = if (id > 0) UykuStore.alarm(this, id) else null

        if (alarm == null || !alarm.enabled) {
            if (ringing) return START_NOT_STICKY // keep ringing the current one
            if (id > 0 && UykuStore.ringingId(this) == id) UykuStore.setRingingId(this, -1)
            // Started with startForegroundService: it must go foreground before it can stop
            val now = Calendar.getInstance()
            goForeground(
                UykuNotifier.ringNotification(
                    this, UykuAlarm(id = id.coerceAtLeast(0), hour = now.get(Calendar.HOUR_OF_DAY), minute = now.get(Calendar.MINUTE)),
                ),
                null,
            )
            finishRing()
            stopSelf()
            return START_NOT_STICKY
        }
        if (ringing && alarm.id == currentId) return START_NOT_STICKY
        if (ringing) replaceCurrent()
        startRing(alarm)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        finishRing()
        super.onDestroy()
    }

    /* ---------------- Ringing ---------------- */

    private fun startRing(alarm: UykuAlarm) {
        currentId = alarm.id
        ringing = true
        UykuStore.setRingingId(this, alarm.id)
        goForeground(UykuNotifier.ringNotification(this, alarm), alarm)
        acquireWakeLock()
        requestFocus()

        fadeMs = if (alarm.gentle) UykuStore.fadeSeconds(this) * 1000L else 0L
        fadeStart = SystemClock.elapsedRealtime()
        startPlayer(if (alarm.gentle) VOL_MIN else 1f)
        if (alarm.gentle) handler.post(fadeTick)

        if (alarm.vibrate) {
            if (alarm.gentle && fadeMs > 0L) {
                handler.postDelayed(softVibration, fadeMs / 3)
                handler.postDelayed(strongVibration, fadeMs)
            } else {
                startVibration(strong = true)
            }
        }
        handler.postDelayed(autoStop, UykuStore.autoStopMinutes(this) * 60_000L)
        launchScreen(alarm.id)
    }

    /** A second alarm fired while one rings: the old one stops quietly and the new one takes over. */
    private fun replaceCurrent() {
        val old = UykuStore.alarm(this, currentId)
        stopSound()
        if (old != null && !old.repeats && old.enabled) {
            UykuStore.saveAlarm(this, old.copy(enabled = false, snoozeUntil = 0L))
        }
        UykuNotifier.cancelFor(this, currentId)
        currentId = -1
        ringing = false
        UykuScheduler.rescheduleAll(this)
    }

    private fun onAutoStop() {
        val id = currentId
        val alarm = UykuStore.alarm(this, id)
        val minutes = UykuStore.autoStopMinutes(this)
        finishRing()
        if (alarm != null) {
            val updated = if (alarm.repeats) alarm.copy(snoozeUntil = 0L)
            else alarm.copy(enabled = false, snoozeUntil = 0L)
            if (updated != alarm) UykuStore.saveAlarm(this, updated)
            UykuNotifier.postMissed(this, alarm, minutes)
        }
        UykuScheduler.rescheduleAll(this)
        stopSelf()
    }

    /** Stops sound, vibration, timers, wake lock; tells the ring screen; leaves the foreground. */
    private fun finishRing() {
        val id = currentId
        val wasRinging = ringing
        stopSound()
        abandonFocus()
        releaseWakeLock()
        currentId = -1
        ringing = false
        if (wasRinging || UykuStore.ringingId(this) == id && id != -1) {
            UykuStore.setRingingId(this, -1)
        }
        if (wasRinging) {
            try {
                sendBroadcast(Intent(ACTION_RING_STOPPED).setPackage(packageName).putExtra(EXTRA_ALARM_ID, id))
            } catch (e: Exception) {
            }
        }
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {
        }
    }

    private fun goForeground(n: Notification, alarm: UykuAlarm?) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(UykuNotifier.ID_RING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(UykuNotifier.ID_RING, n)
            }
        } catch (e: Exception) {
            // Not allowed to be a foreground service now: at least show the alarm notification
            if (alarm != null) UykuNotifier.postRingFallback(this, alarm)
        }
    }

    private fun launchScreen(alarmId: Int) {
        try {
            startActivity(
                Intent(this, RingActivity::class.java)
                    .putExtra(RingActivity.EXTRA_ALARM_ID, alarmId)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            )
        } catch (e: Exception) {
            // Android may block it from the background; the full-screen notification opens it then
        }
    }

    /* ---------------- Sound ---------------- */

    private fun startPlayer(volume: Float) {
        val candidates = ArrayList<Uri>()
        val chosen = UykuStore.soundUri(this)
        if (chosen.isNotBlank()) {
            try {
                candidates.add(Uri.parse(chosen))
            } catch (e: Exception) {
            }
        }
        for (type in intArrayOf(RingtoneManager.TYPE_ALARM, RingtoneManager.TYPE_NOTIFICATION, RingtoneManager.TYPE_RINGTONE)) {
            try {
                RingtoneManager.getActualDefaultRingtoneUri(this, type)?.let { candidates.add(it) }
            } catch (e: Exception) {
            }
        }
        candidates.add(Settings.System.DEFAULT_ALARM_ALERT_URI)

        for (uri in candidates.distinct()) {
            val mp = MediaPlayer()
            try {
                mp.setAudioAttributes(alarmAttrs)
                mp.setDataSource(this, uri)
                mp.isLooping = true
                mp.prepare()
                mp.setVolume(volume, volume)
                mp.start()
                player = mp
                return
            } catch (e: Exception) {
                try {
                    mp.release()
                } catch (ignored: Exception) {
                }
            }
        }
        // No playable sound at all: the alarm still vibrates and shows the screen
    }

    private fun stopSound() {
        handler.removeCallbacksAndMessages(null)
        player?.let { p ->
            try {
                p.stop()
            } catch (e: Exception) {
            }
            try {
                p.release()
            } catch (e: Exception) {
            }
        }
        player = null
        try {
            vibrator?.cancel()
        } catch (e: Exception) {
        }
    }

    private fun requestFocus() {
        val am = getSystemService(AudioManager::class.java) ?: return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(alarmAttrs)
            .setOnAudioFocusChangeListener { /* an alarm keeps ringing */ }
            .build()
        try {
            am.requestAudioFocus(req)
            focusRequest = req
        } catch (e: Exception) {
        }
    }

    private fun abandonFocus() {
        val req = focusRequest ?: return
        focusRequest = null
        try {
            getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(req)
        } catch (e: Exception) {
        }
    }

    /* ---------------- Vibration ---------------- */

    @Suppress("DEPRECATION")
    private fun findVibrator(): Vibrator? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    } catch (e: Exception) {
        null
    }

    /** Soft: a light, slow pulse. Strong: a full, steady pattern. Both repeat. */
    @Suppress("DEPRECATION")
    private fun startVibration(strong: Boolean) {
        val v = vibrator ?: findVibrator()?.also { vibrator = it } ?: return
        if (!v.hasVibrator()) return
        val timings = if (strong) longArrayOf(0L, 700L, 500L) else longArrayOf(0L, 350L, 1400L)
        val amplitudes = if (strong) intArrayOf(0, 255, 0) else intArrayOf(0, 90, 0)
        val effect = if (v.hasAmplitudeControl()) VibrationEffect.createWaveform(timings, amplitudes, 1)
        else VibrationEffect.createWaveform(timings, 1)
        try {
            v.cancel()
            if (Build.VERSION.SDK_INT >= 33) {
                v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
            } else {
                v.vibrate(effect, alarmAttrs)
            }
        } catch (e: Exception) {
        }
    }

    /* ---------------- Wake lock ---------------- */

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        try {
            val pm = getSystemService(PowerManager::class.java) ?: return
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "uyku:ring").apply {
                setReferenceCounted(false)
                acquire((UykuStore.autoStopMinutes(this@UykuRingService) + 2) * 60_000L)
            }
        } catch (e: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (e: Exception) {
        }
        wakeLock = null
    }
}

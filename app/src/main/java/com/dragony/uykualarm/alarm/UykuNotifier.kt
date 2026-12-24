package com.dragony.uykualarm.alarm

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.dragony.uykualarm.R
import com.dragony.uykualarm.data.UykuAlarm
import com.dragony.uykualarm.data.UykuPrefs
import com.dragony.uykualarm.data.UykuStore
import com.dragony.uykualarm.ui.RingActivity
import java.time.Duration
import java.time.ZonedDateTime
import java.util.Calendar
import java.util.Date

/**
 * Uyku's notifications: the ringing alarm (shown by UykuRingService, which plays the sound itself,
 * so the channel is silent), the bedtime reminder, and quiet notes about snoozed / missed alarms.
 * Text follows the language chosen in the app.
 */
object UykuNotifier {

    const val CH_ALARM = "uyku_alarm"
    const val CH_BEDTIME = "uyku_bedtime"
    const val CH_INFO = "uyku_info"

    /** Id of the ring service's foreground notification. */
    const val ID_RING = 4711

    private const val TAG_RING = "uyku_ring"
    private const val TAG_SNOOZED = "uyku_snoozed"
    private const val TAG_MISSED = "uyku_missed"
    private const val TAG_BEDTIME = "uyku_bedtime"
    private const val ID_BEDTIME = 1

    private const val REQ_FULL = 300000
    private const val REQ_SNOOZE = 400000
    private const val REQ_DISMISS = 500000
    private const val REQ_SNOOZED_DISMISS = 600000
    private const val REQ_GOODNIGHT = 900001
    private const val REQ_OPEN = 910002

    private const val MAIN_ACTIVITY = "com.dragony.uykualarm.ui.MainActivity"
    private val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    fun createChannels(base: Context) {
        val ctx = UykuPrefs.localized(base)
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val alarm = NotificationChannel(
            CH_ALARM, ctx.getString(R.string.uyku_al_ch_alarm), NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = ctx.getString(R.string.uyku_al_ch_alarm_desc)
            // The ring service plays the sound and vibrates itself
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val bedtime = NotificationChannel(
            CH_BEDTIME, ctx.getString(R.string.uyku_al_ch_bedtime), NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = ctx.getString(R.string.uyku_al_ch_bedtime_desc)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val info = NotificationChannel(
            CH_INFO, ctx.getString(R.string.uyku_al_ch_info), NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = ctx.getString(R.string.uyku_al_ch_info_desc)
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        try {
            nm.createNotificationChannels(listOf(alarm, bedtime, info))
        } catch (e: Exception) {
        }
    }

    /** False when the user hasn't allowed notifications (Android 13+) or turned them off. */
    fun canPost(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(ctx).areNotificationsEnabled()
    }

    /** Android 14+ can take away full-screen alarms; true below that. */
    fun canFullScreen(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 34) return true
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return true
        return try {
            nm.canUseFullScreenIntent()
        } catch (e: Exception) {
            true
        }
    }

    /** The full-screen permission page (Android 14+), or null when it isn't needed. */
    fun fullScreenSettingsIntent(ctx: Context): Intent? {
        if (Build.VERSION.SDK_INT < 34 || canFullScreen(ctx)) return null
        return Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + ctx.packageName))
    }

    /* ---------------- Ringing ---------------- */

    /** The ringing alarm: full-screen RingActivity, Snooze and Turn off. */
    fun ringNotification(base: Context, alarm: UykuAlarm): Notification {
        val ctx = UykuPrefs.localized(base)
        createChannels(ctx)
        val full = fullScreenPending(ctx, alarm.id)
        val minutes = UykuStore.snoozeMinutes(ctx)
        val text = ctx.getString(R.string.uyku_al_ring_text, DateFormat.getTimeFormat(ctx).format(Date()))
        return NotificationCompat.Builder(ctx, CH_ALARM)
            .setSmallIcon(R.drawable.uyku_ic_stat_alarm)
            .setColor(UykuPrefs.accentColor(ctx))
            .setContentTitle(labelOf(ctx, alarm))
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setShowWhen(true)
            .setWhen(System.currentTimeMillis())
            .setContentIntent(full)
            .setFullScreenIntent(full, true)
            .addAction(
                R.drawable.uyku_ic_snooze,
                ctx.getString(R.string.uyku_al_snooze_min, minutes),
                receiverPending(ctx, UykuAlarmReceiver.ACTION_SNOOZE, REQ_SNOOZE + alarm.id, alarm.id),
            )
            .addAction(
                R.drawable.uyku_ic_close,
                ctx.getString(R.string.uyku_al_turn_off),
                receiverPending(ctx, UykuAlarmReceiver.ACTION_DISMISS, REQ_DISMISS + alarm.id, alarm.id),
            )
            .build()
    }

    /** Used when the ring service couldn't start: at least show the alarm screen. */
    fun postRingFallback(base: Context, alarm: UykuAlarm) {
        val ctx = UykuPrefs.localized(base)
        if (!canPost(ctx)) return
        post(ctx, TAG_RING, alarm.id, ringNotification(ctx, alarm))
    }

    /* ---------------- Snoozed / missed ---------------- */

    fun postSnoozed(base: Context, alarm: UykuAlarm) {
        val ctx = UykuPrefs.localized(base)
        if (!canPost(ctx) || alarm.snoozeUntil <= 0L) return
        createChannels(ctx)
        val time = DateFormat.getTimeFormat(ctx).format(Date(alarm.snoozeUntil))
        val n = NotificationCompat.Builder(ctx, CH_INFO)
            .setSmallIcon(R.drawable.uyku_ic_stat_alarm)
            .setColor(UykuPrefs.accentColor(ctx))
            .setContentTitle(ctx.getString(R.string.uyku_al_snoozed_title, time))
            .setContentText(ctx.getString(R.string.uyku_al_snoozed_text, labelOf(ctx, alarm)))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSilent(true)
            .setOngoing(false)
            .setAutoCancel(false)
            .setShowWhen(false)
            .setContentIntent(openApp(ctx))
            .addAction(
                R.drawable.uyku_ic_close,
                ctx.getString(R.string.uyku_al_dismiss),
                receiverPending(ctx, UykuAlarmReceiver.ACTION_DISMISS, REQ_SNOOZED_DISMISS + alarm.id, alarm.id),
            )
            .build()
        post(ctx, TAG_SNOOZED, alarm.id, n)
    }

    fun cancelSnoozed(ctx: Context, alarmId: Int) {
        try {
            NotificationManagerCompat.from(ctx).cancel(TAG_SNOOZED, alarmId)
        } catch (e: Exception) {
        }
    }

    /** Removes the snoozed note and a fallback ring notification of [alarmId]. */
    fun cancelFor(ctx: Context, alarmId: Int) {
        val nm = NotificationManagerCompat.from(ctx)
        try {
            nm.cancel(TAG_SNOOZED, alarmId)
            nm.cancel(TAG_RING, alarmId)
        } catch (e: Exception) {
        }
    }

    fun postMissed(base: Context, alarm: UykuAlarm, minutes: Int) {
        val ctx = UykuPrefs.localized(base)
        if (!canPost(ctx)) return
        createChannels(ctx)
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, alarm.hour)
            set(Calendar.MINUTE, alarm.minute)
            set(Calendar.SECOND, 0)
        }
        val time = DateFormat.getTimeFormat(ctx).format(cal.time)
        val text = ctx.getString(R.string.uyku_al_missed_text, time, minutes)
        val title = if (alarm.label.isBlank()) ctx.getString(R.string.uyku_al_missed_title)
        else ctx.getString(R.string.uyku_al_missed_title) + " · " + alarm.label.trim()
        val n = NotificationCompat.Builder(ctx, CH_INFO)
            .setSmallIcon(R.drawable.uyku_ic_stat_alarm)
            .setColor(UykuPrefs.accentColor(ctx))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(openApp(ctx))
            .build()
        post(ctx, TAG_MISSED, alarm.id, n)
    }

    /* ---------------- Bedtime ---------------- */

    fun postBedtime(base: Context) {
        val ctx = UykuPrefs.localized(base)
        if (!canPost(ctx)) return
        createChannels(ctx)
        val before = UykuStore.bedtimeBefore(ctx)
        val title = if (before > 0) ctx.getString(R.string.uyku_al_bed_soon, before)
        else ctx.getString(R.string.uyku_al_bed_now)

        val goal = UykuStore.goalMinutes(ctx)
        val bedAt = ZonedDateTime.now().plusMinutes(before.toLong()).withSecond(0).withNano(0)
        val next = UykuScheduler.next(ctx)
        val sleepMin = next?.let { Duration.between(bedAt, it.second).toMinutes() } ?: -1L
        val body = if (next != null && sleepMin in 60L..(16L * 60L)) {
            val alarmTime = DateFormat.getTimeFormat(ctx).format(Date(next.second.toInstant().toEpochMilli()))
            val got = duration(ctx, sleepMin.toInt())
            val main = if (before > 0) {
                val bedTime = DateFormat.getTimeFormat(ctx).format(Date(bedAt.toInstant().toEpochMilli()))
                ctx.getString(R.string.uyku_al_bed_alarm_by, bedTime, got, alarmTime)
            } else {
                ctx.getString(R.string.uyku_al_bed_alarm_now, got, alarmTime)
            }
            if (sleepMin < goal) main + " " + ctx.getString(R.string.uyku_al_bed_goal, duration(ctx, goal)) else main
        } else {
            ctx.getString(R.string.uyku_al_bed_goal_tonight, duration(ctx, goal))
        }

        val n = NotificationCompat.Builder(ctx, CH_BEDTIME)
            .setSmallIcon(R.drawable.uyku_ic_stat_alarm)
            .setColor(UykuPrefs.accentColor(ctx))
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(openApp(ctx))
            .addAction(
                R.drawable.uyku_ic_bed,
                ctx.getString(R.string.uyku_al_good_night),
                receiverPending(ctx, UykuAlarmReceiver.ACTION_GOODNIGHT, REQ_GOODNIGHT, -1),
            )
            .build()
        post(ctx, TAG_BEDTIME, ID_BEDTIME, n)
    }

    fun cancelBedtime(ctx: Context) {
        try {
            NotificationManagerCompat.from(ctx).cancel(TAG_BEDTIME, ID_BEDTIME)
        } catch (e: Exception) {
        }
    }

    /* ---------------- Helpers ---------------- */

    /** "8 h", "7 h 30 min", "45 min" with the shared strings. */
    fun duration(ctx: Context, minutes: Int): String {
        val m = minutes.coerceAtLeast(0)
        val h = m / 60
        val r = m % 60
        return when {
            h == 0 -> ctx.getString(R.string.uyku_minutes_only, r)
            r == 0 -> ctx.getString(R.string.uyku_hours_only, h)
            else -> ctx.getString(R.string.uyku_hours_minutes, h, r)
        }
    }

    private fun labelOf(ctx: Context, alarm: UykuAlarm): String =
        alarm.label.trim().ifEmpty { ctx.getString(R.string.uyku_al_alarm) }

    private fun post(ctx: Context, tag: String, id: Int, n: Notification) {
        try {
            NotificationManagerCompat.from(ctx).notify(tag, id, n)
        } catch (e: SecurityException) {
            // Permission was taken away in the meantime
        }
    }

    private fun fullScreenPending(ctx: Context, alarmId: Int): PendingIntent {
        val i = Intent(ctx, RingActivity::class.java)
            .putExtra(RingActivity.EXTRA_ALARM_ID, alarmId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        return PendingIntent.getActivity(ctx, REQ_FULL + alarmId, i, FLAGS)
    }

    private fun openApp(ctx: Context): PendingIntent {
        val i = Intent().setClassName(ctx, MAIN_ACTIVITY)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(ctx, REQ_OPEN, i, FLAGS)
    }

    private fun receiverPending(ctx: Context, action: String, req: Int, alarmId: Int): PendingIntent {
        val i = Intent(ctx, UykuAlarmReceiver::class.java)
            .setAction(action)
            .putExtra(UykuScheduler.EXTRA_ALARM_ID, alarmId)
        return PendingIntent.getBroadcast(ctx, req, i, FLAGS)
    }
}

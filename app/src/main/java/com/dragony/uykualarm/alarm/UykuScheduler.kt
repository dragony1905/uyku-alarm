package com.dragony.uykualarm.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.dragony.uykualarm.data.UykuAlarm
import com.dragony.uykualarm.data.UykuDays
import com.dragony.uykualarm.data.UykuStore
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * Registers every enabled alarm with AlarmManager.setAlarmClock (so the phone shows the alarm icon
 * and wakes up exactly on time) and the bedtime reminder. Snooze / turn off live here too.
 * Call [rescheduleAll] after ANY change to alarms or bedtime settings.
 */
object UykuScheduler {

    const val ACTION_FIRE = "com.dragony.uykualarm.FIRE"
    const val ACTION_BEDTIME = "com.dragony.uykualarm.BEDTIME"
    const val EXTRA_ALARM_ID = "alarm_id"

    private const val REQ_BEDTIME = 900000
    private const val REQ_SHOW = 910001
    private const val K_SCHEDULED = "scheduled_ids"
    private const val MAIN_ACTIVITY = "com.dragony.uykualarm.ui.MainActivity"

    private val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    /** (Re)registers every enabled alarm and the bedtime reminder; cancels everything else. */
    fun rescheduleAll(ctx: Context) = reschedule(ctx.applicationContext, firedId = -1, bedtimeFired = false)

    /** After [firedId] rang: its next ring is counted from one minute later, so it can't ring twice in a minute. */
    internal fun rescheduleAfterFire(ctx: Context, firedId: Int) =
        reschedule(ctx.applicationContext, firedId = firedId, bedtimeFired = false)

    /** After the bedtime reminder was shown: the next one is at least a minute away. */
    internal fun rescheduleAfterBedtime(ctx: Context) =
        reschedule(ctx.applicationContext, firedId = -1, bedtimeFired = true)

    /** Soonest upcoming ring (a snooze counts), or null when no alarm is on. */
    fun next(ctx: Context): Pair<UykuAlarm, ZonedDateTime>? {
        val now = ZonedDateTime.now()
        val ringing = UykuStore.ringingId(ctx)
        return UykuStore.alarms(ctx).mapNotNull { a ->
            val from = if (a.id == ringing) now.plusMinutes(1) else now
            a.nextTrigger(from)?.let { a to it }
        }.minByOrNull { it.second.toInstant().toEpochMilli() }
    }

    /** Stops ringing and rings again in UykuStore.snoozeMinutes. */
    fun snooze(ctx: Context, alarmId: Int) {
        val app = ctx.applicationContext
        val alarm = UykuStore.alarm(app, alarmId)
        UykuRingService.stop(app)
        if (UykuStore.ringingId(app) == alarmId) UykuStore.setRingingId(app, -1)
        UykuNotifier.cancelFor(app, alarmId)
        if (alarm == null) {
            rescheduleAll(app)
            return
        }
        val until = System.currentTimeMillis() + UykuStore.snoozeMinutes(app) * 60_000L
        val snoozed = alarm.copy(snoozeUntil = until, enabled = true)
        UykuStore.saveAlarm(app, snoozed)
        rescheduleAll(app)
        UykuNotifier.postSnoozed(app, snoozed)
    }

    /** Stops ringing; a once-alarm turns off; ends the sleep session when that setting is on. */
    fun dismiss(ctx: Context, alarmId: Int) {
        val app = ctx.applicationContext
        val alarm = UykuStore.alarm(app, alarmId)
        UykuRingService.stop(app)
        if (UykuStore.ringingId(app) == alarmId) UykuStore.setRingingId(app, -1)
        UykuNotifier.cancelFor(app, alarmId)
        if (alarm != null) {
            val updated = alarm.copy(snoozeUntil = 0L, enabled = alarm.enabled && alarm.repeats)
            if (updated != alarm) UykuStore.saveAlarm(app, updated)
        }
        if (UykuStore.endSessionOnDismiss(app) && UykuStore.sessionStart(app) > 0L) {
            UykuStore.endSession(app)
        }
        rescheduleAll(app)
    }

    fun canScheduleExact(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return false
        return try {
            am.canScheduleExactAlarms()
        } catch (e: Exception) {
            false
        }
    }

    /** The "Alarms & reminders" settings page, or null when it isn't needed. */
    fun exactAlarmSettingsIntent(ctx: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || canScheduleExact(ctx)) return null
        return Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + ctx.packageName))
    }

    /* ---------------- Internals ---------------- */

    private fun reschedule(ctx: Context, firedId: Int, bedtimeFired: Boolean) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val now = ZonedDateTime.now()
        val ringing = UykuStore.ringingId(ctx)
        val alarms = UykuStore.alarms(ctx)
        val prefs = UykuStore.prefs(ctx)

        val before = (prefs.getStringSet(K_SCHEDULED, null) ?: emptySet())
            .mapNotNull { it.toIntOrNull() }.toSet()
        val scheduled = HashSet<String>()

        for (a in alarms) {
            val from = if (a.id == firedId || a.id == ringing) now.plusMinutes(1) else now
            val next = a.nextTrigger(from)
            if (next != null) {
                setAlarm(ctx, am, a.id, next.toInstant().toEpochMilli())
                scheduled.add(a.id.toString())
            } else {
                cancelAlarm(ctx, am, a.id)
            }
        }
        // Alarms that were deleted since the last time
        val ids = alarms.map { it.id }.toSet()
        before.filter { it !in ids }.forEach { cancelAlarm(ctx, am, it) }
        prefs.edit().putStringSet(K_SCHEDULED, scheduled).apply()

        scheduleBedtime(ctx, am, if (bedtimeFired) now.plusMinutes(1) else now)
    }

    private fun firePending(ctx: Context, id: Int, flags: Int): PendingIntent? {
        val i = Intent(ctx, UykuAlarmReceiver::class.java)
            .setAction(ACTION_FIRE)
            .putExtra(EXTRA_ALARM_ID, id)
        return PendingIntent.getBroadcast(ctx, id, i, flags)
    }

    private fun showPending(ctx: Context): PendingIntent {
        val i = Intent().setClassName(ctx, MAIN_ACTIVITY)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(ctx, REQ_SHOW, i, FLAGS)
    }

    private fun setAlarm(ctx: Context, am: AlarmManager, id: Int, at: Long) {
        val op = firePending(ctx, id, FLAGS) ?: return
        try {
            if (canScheduleExact(ctx)) {
                am.setAlarmClock(AlarmManager.AlarmClockInfo(at, showPending(ctx)), op)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, op)
            }
        } catch (e: SecurityException) {
            inexact(am, at, op)
        } catch (e: Exception) {
            inexact(am, at, op)
        }
    }

    private fun inexact(am: AlarmManager, at: Long, op: PendingIntent) {
        try {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, op)
        } catch (e: Exception) {
            // Nothing more we can do; the app shows the permission row in Settings
        }
    }

    private fun cancelAlarm(ctx: Context, am: AlarmManager, id: Int) {
        val pi = firePending(ctx, id, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE) ?: return
        try {
            am.cancel(pi)
        } catch (e: Exception) {
        }
        pi.cancel()
    }

    private fun bedtimePending(ctx: Context, flags: Int): PendingIntent? {
        val i = Intent(ctx, UykuAlarmReceiver::class.java).setAction(ACTION_BEDTIME)
        return PendingIntent.getBroadcast(ctx, REQ_BEDTIME, i, flags)
    }

    private fun scheduleBedtime(ctx: Context, am: AlarmManager, from: ZonedDateTime) {
        val at = if (UykuStore.bedtimeOn(ctx)) nextBedtimeReminder(ctx, from) else null
        if (at == null) {
            val pi = bedtimePending(ctx, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE) ?: return
            try {
                am.cancel(pi)
            } catch (e: Exception) {
            }
            pi.cancel()
            return
        }
        val op = bedtimePending(ctx, FLAGS) ?: return
        val millis = at.toInstant().toEpochMilli()
        try {
            if (canScheduleExact(ctx)) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, op)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, op)
            }
        } catch (e: Exception) {
            inexact(am, millis, op)
        }
    }

    /** Bedtime minus bedtimeBefore, on a day in bedtimeDays (the bedtime's own weekday decides). */
    private fun nextBedtimeReminder(ctx: Context, from: ZonedDateTime): ZonedDateTime? {
        val time = LocalTime.of(UykuStore.bedtimeHour(ctx), UykuStore.bedtimeMinute(ctx))
        val days = UykuStore.bedtimeDays(ctx)
        val before = UykuStore.bedtimeBefore(ctx).toLong()
        var date = from.toLocalDate().minusDays(1)
        for (i in 0..8) {
            if (UykuDays.has(days, date.dayOfWeek)) {
                val bed = LocalDateTime.of(date, time).atZone(from.zone)
                val remind = bed.minusMinutes(before)
                if (remind.isAfter(from)) return remind
            }
            date = date.plusDays(1)
        }
        return null
    }
}

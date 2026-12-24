package com.dragony.uykualarm.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dragony.uykualarm.data.UykuStore

/**
 * Alarm time (FIRE), the bedtime reminder (BEDTIME) and the notification buttons
 * (Good night, Snooze, Turn off). Not exported: only Uyku's own PendingIntents reach it.
 */
class UykuAlarmReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_FIRE = UykuScheduler.ACTION_FIRE
        const val ACTION_BEDTIME = UykuScheduler.ACTION_BEDTIME
        const val ACTION_GOODNIGHT = "com.dragony.uykualarm.GOODNIGHT"
        const val ACTION_SNOOZE = "com.dragony.uykualarm.SNOOZE"
        const val ACTION_DISMISS = "com.dragony.uykualarm.DISMISS"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        val id = intent.getIntExtra(UykuScheduler.EXTRA_ALARM_ID, -1)
        when (intent.action) {
            ACTION_FIRE -> fire(ctx, id)
            ACTION_BEDTIME -> {
                // Already said "Good night": no need to remind
                if (UykuStore.sessionStart(ctx) <= 0L) UykuNotifier.postBedtime(ctx)
                UykuScheduler.rescheduleAfterBedtime(ctx)
            }
            ACTION_GOODNIGHT -> {
                if (UykuStore.sessionStart(ctx) <= 0L) UykuStore.startSession(ctx)
                UykuNotifier.cancelBedtime(ctx)
            }
            ACTION_SNOOZE -> if (id > 0) UykuScheduler.snooze(ctx, id)
            ACTION_DISMISS -> if (id > 0) UykuScheduler.dismiss(ctx, id)
        }
    }

    private fun fire(ctx: Context, id: Int) {
        val alarm = if (id > 0) UykuStore.alarm(ctx, id) else null
        if (alarm == null || !alarm.enabled) {
            // Deleted or turned off since it was scheduled
            UykuScheduler.rescheduleAll(ctx)
            return
        }
        if (alarm.snoozeUntil != 0L) UykuStore.saveAlarm(ctx, alarm.copy(snoozeUntil = 0L))
        UykuNotifier.cancelSnoozed(ctx, id)
        UykuNotifier.createChannels(ctx)
        // The ring screen and the schedule know at once which alarm rings
        UykuStore.setRingingId(ctx, id)
        if (!UykuRingService.start(ctx, id)) {
            UykuNotifier.postRingFallback(ctx, alarm.copy(snoozeUntil = 0L))
        }
        // A repeating alarm's next ring (counted from a minute later) gets registered right away
        UykuScheduler.rescheduleAfterFire(ctx, id)
    }
}

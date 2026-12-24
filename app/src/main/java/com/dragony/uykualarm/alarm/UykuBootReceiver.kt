package com.dragony.uykualarm.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dragony.uykualarm.data.UykuStore

/**
 * AlarmManager forgets everything on reboot and after an app update, and a clock or time-zone
 * change moves every ring: in all these cases the alarms are registered again.
 */
class UykuBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                // Nothing can be ringing right after a reboot or an update
                if (UykuStore.ringingId(ctx) != -1) UykuStore.setRingingId(ctx, -1)
                UykuNotifier.createChannels(ctx)
                UykuScheduler.rescheduleAll(ctx)
            }
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> UykuScheduler.rescheduleAll(ctx)
        }
    }
}

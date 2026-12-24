package com.dragony.uykualarm

import android.app.Application
import com.dragony.uykualarm.alarm.UykuNotifier
import com.dragony.uykualarm.alarm.UykuScheduler
import com.dragony.uykualarm.data.UykuPrefs

/** Startup: light/dark mode, notification channels, then put every alarm back with the system. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        UykuPrefs.applyNightMode(this)
        UykuNotifier.createChannels(this)
        try {
            UykuScheduler.rescheduleAll(this)
        } catch (_: Exception) {
        }
    }
}

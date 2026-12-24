package com.dragony.uykualarm.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

/**
 * Everything the app keeps, on the phone only, in "uyku_prefs":
 * alarms, sleep history, the open "going to sleep" session and the alarm / bedtime settings.
 * Callers that change alarms or bedtime settings must call UykuScheduler.rescheduleAll afterwards.
 */
object UykuStore {

    private const val FILE = "uyku_prefs"

    private const val K_ALARMS = "alarms"
    private const val K_ENTRIES = "entries"
    private const val K_NEXT_ID = "next_alarm_id"
    private const val K_SESSION = "sleep_session_start"
    private const val K_RINGING = "ringing_alarm_id"

    // Alarm settings
    private const val K_FADE = "fade_seconds"
    private const val K_SNOOZE = "snooze_minutes"
    private const val K_SOUND = "sound_uri"
    private const val K_SOUND_NAME = "sound_name"
    private const val K_AUTO_STOP = "auto_stop_minutes"
    private const val K_END_ON_DISMISS = "end_session_on_dismiss"

    // Bedtime settings
    private const val K_BED_ON = "bedtime_on"
    private const val K_BED_H = "bedtime_hour"
    private const val K_BED_M = "bedtime_minute"
    private const val K_BED_DAYS = "bedtime_days"
    private const val K_BED_BEFORE = "bedtime_before_minutes"
    private const val K_GOAL = "goal_minutes"

    val fadeChoices = listOf(30, 60, 120, 300)
    val snoozeChoices = listOf(5, 10, 15, 20)
    val beforeChoices = listOf(0, 15, 30, 60)
    val autoStopChoices = listOf(5, 10, 20)

    fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /* ---------------- Alarms ---------------- */

    fun alarms(ctx: Context): List<UykuAlarm> {
        val raw = prefs(ctx).getString(K_ALARMS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { alarmFrom(arr.getJSONObject(it)) }
                .sortedWith(compareBy({ it.hour }, { it.minute }, { it.id }))
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun alarm(ctx: Context, id: Int): UykuAlarm? = alarms(ctx).firstOrNull { it.id == id }

    /** Adds or replaces (by id). Use [newAlarmId] for a new alarm. */
    fun saveAlarm(ctx: Context, alarm: UykuAlarm) {
        val list = alarms(ctx).filter { it.id != alarm.id } + alarm
        writeAlarms(ctx, list)
    }

    fun deleteAlarm(ctx: Context, id: Int) = writeAlarms(ctx, alarms(ctx).filter { it.id != id })

    fun newAlarmId(ctx: Context): Int {
        val p = prefs(ctx)
        val id = p.getInt(K_NEXT_ID, 1)
        p.edit().putInt(K_NEXT_ID, id + 1).apply()
        return id
    }

    private fun writeAlarms(ctx: Context, list: List<UykuAlarm>) {
        val arr = JSONArray()
        list.forEach { arr.put(alarmJson(it)) }
        prefs(ctx).edit().putString(K_ALARMS, arr.toString()).apply()
    }

    private fun alarmJson(a: UykuAlarm) = JSONObject().apply {
        put("id", a.id); put("h", a.hour); put("m", a.minute); put("d", a.days)
        put("l", a.label); put("e", a.enabled); put("g", a.gentle); put("v", a.vibrate)
        put("s", a.snoozeUntil)
    }

    private fun alarmFrom(o: JSONObject) = UykuAlarm(
        id = o.getInt("id"),
        hour = o.optInt("h", 7).coerceIn(0, 23),
        minute = o.optInt("m", 0).coerceIn(0, 59),
        days = o.optInt("d", 0) and UykuDays.EVERY_DAY,
        label = o.optString("l", ""),
        enabled = o.optBoolean("e", true),
        gentle = o.optBoolean("g", true),
        vibrate = o.optBoolean("v", true),
        snoozeUntil = o.optLong("s", 0L),
    )

    /** The alarm that is ringing right now (set by the ring service), or -1. */
    fun ringingId(ctx: Context): Int = prefs(ctx).getInt(K_RINGING, -1)
    fun setRingingId(ctx: Context, id: Int) = prefs(ctx).edit().putInt(K_RINGING, id).apply()

    /* ---------------- Sleep history ---------------- */

    fun entries(ctx: Context): List<UykuEntry> {
        val raw = prefs(ctx).getString(K_ENTRIES, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                UykuEntry(o.getLong("id"), o.getLong("a"), o.getLong("b"), o.optInt("q", 0).coerceIn(0, 3))
            }.filter { it.end > it.start }.sortedByDescending { it.end }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Adds or replaces (by id). New entries can use System.currentTimeMillis() as id. */
    fun saveEntry(ctx: Context, entry: UykuEntry) {
        writeEntries(ctx, entries(ctx).filter { it.id != entry.id } + entry)
    }

    fun deleteEntry(ctx: Context, id: Long) = writeEntries(ctx, entries(ctx).filter { it.id != id })

    fun clearEntries(ctx: Context) {
        prefs(ctx).edit().remove(K_ENTRIES).remove(K_SESSION).apply()
    }

    private fun writeEntries(ctx: Context, list: List<UykuEntry>) {
        val arr = JSONArray()
        list.sortedByDescending { it.end }.take(730).forEach {
            arr.put(JSONObject().apply { put("id", it.id); put("a", it.start); put("b", it.end); put("q", it.quality) })
        }
        prefs(ctx).edit().putString(K_ENTRIES, arr.toString()).apply()
    }

    /**
     * Total sleep per wake-up date for the [days] days ending today (oldest first).
     * Several entries on one date (a nap) are added together.
     */
    fun minutesByDay(ctx: Context, days: Int, zone: ZoneId = ZoneId.systemDefault()): List<Pair<LocalDate, Int>> {
        val today = LocalDate.now(zone)
        val byDay = entries(ctx).groupBy { it.wakeDate(zone) }.mapValues { e -> e.value.sumOf { it.minutes } }
        return (days - 1 downTo 0).map { back ->
            val d = today.minusDays(back.toLong())
            d to (byDay[d] ?: 0)
        }
    }

    /* ---------------- "Going to sleep" session ---------------- */

    /** Epoch millis when the user tapped "Good night", or 0. */
    fun sessionStart(ctx: Context): Long = prefs(ctx).getLong(K_SESSION, 0L)

    fun startSession(ctx: Context, at: Long = System.currentTimeMillis()) =
        prefs(ctx).edit().putLong(K_SESSION, at).apply()

    fun cancelSession(ctx: Context) = prefs(ctx).edit().remove(K_SESSION).apply()

    /**
     * Closes the open session into a history entry (if it lasted at least 10 minutes).
     * Returns the saved entry, or null when nothing was open / it was too short.
     */
    fun endSession(ctx: Context, at: Long = System.currentTimeMillis()): UykuEntry? {
        val start = sessionStart(ctx)
        cancelSession(ctx)
        if (start <= 0L || at - start < 10 * 60_000L) return null
        // A session left open for days is not a night of sleep.
        if (at - start > 20 * 60 * 60_000L) return null
        val e = UykuEntry(id = at, start = start, end = at)
        saveEntry(ctx, e)
        return e
    }

    /* ---------------- Alarm settings ---------------- */

    fun fadeSeconds(ctx: Context): Int = prefs(ctx).getInt(K_FADE, 60).takeIf { it in fadeChoices } ?: 60
    fun setFadeSeconds(ctx: Context, v: Int) = prefs(ctx).edit().putInt(K_FADE, v).apply()

    fun snoozeMinutes(ctx: Context): Int = prefs(ctx).getInt(K_SNOOZE, 10).takeIf { it in snoozeChoices } ?: 10
    fun setSnoozeMinutes(ctx: Context, v: Int) = prefs(ctx).edit().putInt(K_SNOOZE, v).apply()

    /** "" = the phone's default alarm sound. */
    fun soundUri(ctx: Context): String = prefs(ctx).getString(K_SOUND, "") ?: ""
    fun soundName(ctx: Context): String = prefs(ctx).getString(K_SOUND_NAME, "") ?: ""
    fun setSound(ctx: Context, uri: String, name: String) =
        prefs(ctx).edit().putString(K_SOUND, uri).putString(K_SOUND_NAME, name).apply()

    /** An unanswered alarm goes quiet after this many minutes. */
    fun autoStopMinutes(ctx: Context): Int = prefs(ctx).getInt(K_AUTO_STOP, 10).takeIf { it in autoStopChoices } ?: 10
    fun setAutoStopMinutes(ctx: Context, v: Int) = prefs(ctx).edit().putInt(K_AUTO_STOP, v).apply()

    /** Turning an alarm off also ends an open "Good night" session. */
    fun endSessionOnDismiss(ctx: Context): Boolean = prefs(ctx).getBoolean(K_END_ON_DISMISS, true)
    fun setEndSessionOnDismiss(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean(K_END_ON_DISMISS, v).apply()

    /* ---------------- Bedtime ---------------- */

    fun bedtimeOn(ctx: Context): Boolean = prefs(ctx).getBoolean(K_BED_ON, false)
    fun setBedtimeOn(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean(K_BED_ON, v).apply()

    fun bedtimeHour(ctx: Context): Int = prefs(ctx).getInt(K_BED_H, 23).coerceIn(0, 23)
    fun bedtimeMinute(ctx: Context): Int = prefs(ctx).getInt(K_BED_M, 0).coerceIn(0, 59)
    fun setBedtime(ctx: Context, hour: Int, minute: Int) =
        prefs(ctx).edit().putInt(K_BED_H, hour).putInt(K_BED_M, minute).apply()

    fun bedtimeDays(ctx: Context): Int = prefs(ctx).getInt(K_BED_DAYS, UykuDays.EVERY_DAY).let {
        if (it and UykuDays.EVERY_DAY == 0) UykuDays.EVERY_DAY else it and UykuDays.EVERY_DAY
    }
    fun setBedtimeDays(ctx: Context, v: Int) = prefs(ctx).edit().putInt(K_BED_DAYS, v).apply()

    /** Reminder this many minutes before bedtime (0 = at bedtime). */
    fun bedtimeBefore(ctx: Context): Int = prefs(ctx).getInt(K_BED_BEFORE, 30).takeIf { it in beforeChoices } ?: 30
    fun setBedtimeBefore(ctx: Context, v: Int) = prefs(ctx).edit().putInt(K_BED_BEFORE, v).apply()

    /** Sleep goal per night, in minutes (default 8 h). */
    fun goalMinutes(ctx: Context): Int = prefs(ctx).getInt(K_GOAL, 480).coerceIn(240, 720)
    fun setGoalMinutes(ctx: Context, v: Int) = prefs(ctx).edit().putInt(K_GOAL, v.coerceIn(240, 720)).apply()

    /** Wipes history and the open session (alarms and settings stay). */
    fun resetHistory(ctx: Context) = clearEntries(ctx)
}

package com.dragony.uykualarm.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Day bits for repeating alarms and the bedtime reminder.
 * Monday = bit 0 ... Sunday = bit 6. 0 means "once" for an alarm.
 */
object UykuDays {
    const val NONE = 0
    const val WEEKDAYS = 0b0011111
    const val WEEKEND = 0b1100000
    const val EVERY_DAY = 0b1111111

    fun bit(day: DayOfWeek): Int = 1 shl (day.value - 1)
    fun has(days: Int, day: DayOfWeek): Boolean = days and bit(day) != 0
    fun toggle(days: Int, day: DayOfWeek): Int = days xor bit(day)

    /** Monday first, as used in Turkey and most of Europe. */
    val order: List<DayOfWeek> = DayOfWeek.values().toList()
}

/** One alarm. [days] = 0 rings once, then turns itself off. */
data class UykuAlarm(
    val id: Int,
    val hour: Int,
    val minute: Int,
    val days: Int = UykuDays.NONE,
    val label: String = "",
    val enabled: Boolean = true,
    /** Volume rises slowly over [UykuSettings.fadeSeconds]; off = full volume at once. */
    val gentle: Boolean = true,
    val vibrate: Boolean = true,
    /** Epoch millis of a snoozed ring, 0 when not snoozed. */
    val snoozeUntil: Long = 0L,
) {
    val repeats: Boolean get() = days != UykuDays.NONE

    /** Next ring time after [from] (a snooze wins if it is sooner). Null when off. */
    fun nextTrigger(from: ZonedDateTime = ZonedDateTime.now()): ZonedDateTime? {
        if (!enabled) return null
        val regular = nextRegular(from)
        if (snoozeUntil > from.toInstant().toEpochMilli()) {
            val snooze = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(snoozeUntil), from.zone)
            return if (regular == null || snooze.isBefore(regular)) snooze else regular
        }
        return regular
    }

    private fun nextRegular(from: ZonedDateTime): ZonedDateTime? {
        var day = from.toLocalDate()
        for (i in 0..7) {
            val candidate = LocalDateTime.of(day, java.time.LocalTime.of(hour, minute)).atZone(from.zone)
            if (candidate.isAfter(from) && (!repeats || UykuDays.has(days, day.dayOfWeek))) return candidate
            day = day.plusDays(1)
        }
        return null
    }
}

/** One night of sleep, entered by the user (or closed by the wake-up button / alarm). */
data class UykuEntry(
    val id: Long,
    /** Bedtime, epoch millis. */
    val start: Long,
    /** Wake-up time, epoch millis (always after [start]). */
    val end: Long,
    /** 0 = not rated, 1 = bad, 2 = okay, 3 = good. */
    val quality: Int = 0,
) {
    val minutes: Int get() = ((end - start) / 60_000L).toInt().coerceAtLeast(0)

    /** The night an entry belongs to is the date you woke up on. */
    fun wakeDate(zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        java.time.Instant.ofEpochMilli(end).atZone(zone).toLocalDate()
}

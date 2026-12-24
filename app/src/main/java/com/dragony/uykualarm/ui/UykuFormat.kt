package com.dragony.uykualarm.ui

import android.content.Context
import com.dragony.uykualarm.R
import com.dragony.uykualarm.data.UykuDays
import java.time.DayOfWeek
import java.util.Locale

/** Small text helpers shared by the main screen and the alarm editor. */
internal object UykuFormat {

    fun time(hour: Int, minute: Int): String = String.format(Locale.ROOT, "%02d:%02d", hour, minute)

    /** "7 h 30 min", "45 min", "8 h". */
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

    fun dayShort(ctx: Context, day: DayOfWeek): String = ctx.getString(
        when (day) {
            DayOfWeek.MONDAY -> R.string.uyku_day_mon
            DayOfWeek.TUESDAY -> R.string.uyku_day_tue
            DayOfWeek.WEDNESDAY -> R.string.uyku_day_wed
            DayOfWeek.THURSDAY -> R.string.uyku_day_thu
            DayOfWeek.FRIDAY -> R.string.uyku_day_fri
            DayOfWeek.SATURDAY -> R.string.uyku_day_sat
            DayOfWeek.SUNDAY -> R.string.uyku_day_sun
        }
    )

    /** "Every day", "Weekdays", "Weekends", "Once" or "Mon, Wed, Fri". */
    fun days(ctx: Context, days: Int): String = when (days and UykuDays.EVERY_DAY) {
        UykuDays.NONE -> ctx.getString(R.string.uyku_days_once)
        UykuDays.EVERY_DAY -> ctx.getString(R.string.uyku_days_every)
        UykuDays.WEEKDAYS -> ctx.getString(R.string.uyku_days_weekdays)
        UykuDays.WEEKEND -> ctx.getString(R.string.uyku_days_weekend)
        else -> UykuDays.order.filter { UykuDays.has(days, it) }.joinToString(", ") { dayShort(ctx, it) }
    }
}

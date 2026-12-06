package com.abdelrahmanashraf.horizonplan.domain.phone

import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** User choices for phone-time tracking. Off until the user turns it on. */
data class PhoneSettings(
    val enabled: Boolean = false,
    /** Soft daily goal for total phone time, in minutes (0 = no goal). */
    val dailyGoalMinutes: Int = 120,
    /** Mark a passed planned block as missed when you were on the phone for half of it or more. */
    val checkPlan: Boolean = true,
    /** Suggest a task during the hours you usually spend on the phone. */
    val reclaim: Boolean = true,
)

/** One continuous period with an app in the foreground, inside a single day. */
data class PhoneSession(
    val epochDay: Long,
    val packageName: String,
    val startMinute: Int,
    val endMinute: Int,
) {
    val minutes: Int get() = endMinute - startMinute
}

/** A foreground (true) / background (false) event for an app, or a screen-off event (packageName = null). */
data class UsageEvent(val timeMillis: Long, val packageName: String?, val foreground: Boolean)

data class AppUsage(val packageName: String, val minutes: Int, val opens: Int)

data class PhoneDay(val date: LocalDate, val minutes: Int, val apps: List<AppUsage>)

/** Phone statistics for an Insights period. */
data class PhonePeriod(
    val totalMinutes: Int,
    /** Average over days that have phone data (tracking may have started mid-period). */
    val dailyAverageMinutes: Int,
    val trackedDays: Int,
    val daysWithinGoal: Int,
    val goalMinutes: Int,
    val apps: List<AppUsage>,
    val byHour: List<Int>,
    val minutesByDay: Map<Long, Int>,
    /** Phone minutes that fell inside planned work blocks (done or missed). */
    val duringPlannedWork: Int,
)

/** Pure logic: event stream -> sessions -> statistics. No Android types, fully unit-tested. */
object PhoneUsageCalculator {

    /** Sessions shorter than this are ignored (notification peeks, app switch flicker). */
    private const val MIN_SESSION_SECONDS = 5L
    /** Two sessions of the same app this close count as one "open". */
    private const val REOPEN_GAP_MINUTES = 1

    const val PLAN_OVERLAP_THRESHOLD = 0.5
    const val RECLAIM_MIN_AVERAGE = 15
    const val RECLAIM_LOOKBACK_DAYS = 14

    /**
     * Builds per-day sessions from raw events. A session ends when its app goes to the background,
     * another app comes to the foreground, the screen turns off, or at [endMillis] (still open).
     * Sessions crossing midnight are split. [ignored] packages (this app, the launcher) are dropped.
     */
    fun sessions(
        events: List<UsageEvent>,
        endMillis: Long,
        zone: ZoneId,
        ignored: Set<String>,
    ): List<PhoneSession> {
        val out = mutableListOf<PhoneSession>()
        var openPackage: String? = null
        var openSince = 0L
        fun close(at: Long) {
            val pkg = openPackage ?: return
            if (pkg !in ignored && at - openSince >= MIN_SESSION_SECONDS * 1000) out += split(pkg, openSince, at, zone)
            openPackage = null
        }
        for (e in events.sortedBy { it.timeMillis }) {
            when {
                e.packageName == null -> close(e.timeMillis)
                e.foreground -> {
                    if (openPackage != e.packageName) {
                        close(e.timeMillis)
                        openPackage = e.packageName
                        openSince = e.timeMillis
                    }
                }
                e.packageName == openPackage -> close(e.timeMillis)
            }
        }
        close(endMillis)
        return out
    }

    private fun split(pkg: String, from: Long, to: Long, zone: ZoneId): List<PhoneSession> {
        val result = mutableListOf<PhoneSession>()
        var start = Instant.ofEpochMilli(from).atZone(zone)
        val end = Instant.ofEpochMilli(to).atZone(zone)
        while (start.toLocalDate() < end.toLocalDate()) {
            val minute = start.hour * 60 + start.minute
            if (minute < MINUTES_PER_DAY) result += PhoneSession(start.toLocalDate().toEpochDay(), pkg, minute, MINUTES_PER_DAY)
            start = start.toLocalDate().plusDays(1).atStartOfDay(zone)
        }
        val s = start.hour * 60 + start.minute
        val e = end.hour * 60 + end.minute
        if (e > s) result += PhoneSession(start.toLocalDate().toEpochDay(), pkg, s, e)
        return result
    }

    /** Minutes of [sessions] (any app) inside [from, to) of one day, without double counting. */
    fun minutesWithin(sessions: List<PhoneSession>, epochDay: Long, from: Int, to: Int): Int =
        merged(sessions.filter { it.epochDay == epochDay })
            .sumOf { (s, e) -> (minOf(e, to) - maxOf(s, from)).coerceAtLeast(0) }

    /** Union of the day's sessions as (start, end) minute ranges, sorted. Used for the timeline lane. */
    fun merged(sessions: List<PhoneSession>, joinGap: Int = 0): List<Pair<Int, Int>> {
        val out = mutableListOf<Pair<Int, Int>>()
        sessions.sortedBy { it.startMinute }.forEach { s ->
            val last = out.lastOrNull()
            if (last != null && s.startMinute <= last.second + joinGap) {
                out[out.lastIndex] = last.first to maxOf(last.second, s.endMinute)
            } else {
                out += s.startMinute to s.endMinute
            }
        }
        return out
    }

    fun day(sessions: List<PhoneSession>, date: LocalDate): PhoneDay {
        val list = sessions.filter { it.epochDay == date.toEpochDay() }
        return PhoneDay(date, merged(list).sumOf { it.second - it.first }, apps(list))
    }

    fun period(
        sessions: List<PhoneSession>,
        blocks: List<ScheduledBlock>,
        today: LocalDate,
        days: Int,
        goalMinutes: Int,
    ): PhonePeriod = period(sessions, blocks, today.minusDays(days - 1L), today, goalMinutes)

    fun period(
        sessions: List<PhoneSession>,
        blocks: List<ScheduledBlock>,
        fromDate: LocalDate,
        toDate: LocalDate,
        goalMinutes: Int,
    ): PhonePeriod {
        val from = fromDate.toEpochDay()
        val inPeriod = sessions.filter { it.epochDay in from..toDate.toEpochDay() }
        val byDay = inPeriod.groupBy { it.epochDay }.mapValues { (_, l) -> merged(l).sumOf { it.second - it.first } }
        val hours = IntArray(24)
        inPeriod.groupBy { it.epochDay }.values.forEach { l ->
            merged(l).forEach { (s, e) ->
                var m = s
                while (m < e) {
                    val next = minOf(e, (m / 60 + 1) * 60)
                    hours[(m / 60).coerceIn(0, 23)] += next - m
                    m = next
                }
            }
        }
        val work = blocks.filter { it.type != BlockType.BREAK && it.status != BlockStatus.PLANNED && it.epochDay in from..toDate.toEpochDay() }
        val total = byDay.values.sum()
        return PhonePeriod(
            totalMinutes = total,
            dailyAverageMinutes = if (byDay.isEmpty()) 0 else total / byDay.size,
            trackedDays = byDay.size,
            daysWithinGoal = if (goalMinutes <= 0) 0 else byDay.values.count { it <= goalMinutes },
            goalMinutes = goalMinutes,
            apps = apps(inPeriod),
            byHour = hours.toList(),
            minutesByDay = byDay,
            duringPlannedWork = work.sumOf { minutesWithin(inPeriod, it.epochDay, it.startMinute, it.endMinute) },
        )
    }

    /** Per-app minutes and opens, largest first. */
    fun apps(sessions: List<PhoneSession>): List<AppUsage> =
        sessions.groupBy { it.packageName }.map { (pkg, list) ->
            var opens = 0
            var lastEnd: Pair<Long, Int>? = null
            list.sortedWith(compareBy({ it.epochDay }, { it.startMinute })).forEach { s ->
                val prev = lastEnd
                if (prev == null || prev.first != s.epochDay || s.startMinute - prev.second > REOPEN_GAP_MINUTES) opens++
                lastEnd = s.epochDay to s.endMinute
            }
            AppUsage(pkg, list.sumOf { it.minutes }, opens)
        }.sortedWith(compareByDescending<AppUsage> { it.minutes }.thenBy { it.packageName })

    /**
     * Planned work blocks of [today] that already ended and were spent mostly on the phone.
     * Done blocks and breaks are never touched.
     */
    fun blocksLostToPhone(blocks: List<ScheduledBlock>, sessions: List<PhoneSession>, today: Long, nowMinute: Int): List<ScheduledBlock> =
        blocks.filter { b ->
            b.epochDay == today && b.status == BlockStatus.PLANNED && b.type != BlockType.BREAK &&
                b.endMinute <= nowMinute && b.durationMinutes > 0 &&
                minutesWithin(sessions, today, b.startMinute, b.endMinute) >= b.durationMinutes * PLAN_OVERLAP_THRESHOLD
        }

    /**
     * Average phone minutes per clock hour over the [RECLAIM_LOOKBACK_DAYS] days before [today]
     * (days without any phone data are skipped so a fresh install does not dilute the average).
     */
    fun hourlyAverage(sessions: List<PhoneSession>, today: LocalDate): List<Int> {
        val from = today.minusDays(RECLAIM_LOOKBACK_DAYS.toLong()).toEpochDay()
        val past = sessions.filter { it.epochDay in from until today.toEpochDay() }
        val days = past.map { it.epochDay }.distinct().size
        if (days == 0) return List(24) { 0 }
        val totals = IntArray(24)
        past.groupBy { it.epochDay }.values.forEach { daySessions ->
            merged(daySessions).forEach { (s, e) ->
                var m = s
                while (m < e) {
                    val hourEnd = minOf(e, (m / 60 + 1) * 60)
                    totals[(m / 60).coerceIn(0, 23)] += hourEnd - m
                    m = hourEnd
                }
            }
        }
        return totals.map { it / days }
    }

    /** The current hour, if you usually spend at least [RECLAIM_MIN_AVERAGE] minutes of it on the phone. */
    fun reclaimHint(sessions: List<PhoneSession>, today: LocalDate, nowMinute: Int): Int? {
        val avg = hourlyAverage(sessions, today)[(nowMinute / 60).coerceIn(0, 23)]
        return avg.takeIf { it >= RECLAIM_MIN_AVERAGE }
    }

    private const val MINUTES_PER_DAY = 1440
}

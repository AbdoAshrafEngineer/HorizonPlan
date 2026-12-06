package com.abdelrahmanashraf.horizonplan.domain.phone

import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneUsageCalculatorTest {

    private val zone = ZoneId.of("Africa/Cairo")
    private val today = LocalDate.of(2026, 12, 6)
    private val day = today.toEpochDay()

    private fun at(date: LocalDate, minute: Int) = date.atStartOfDay(zone).plusMinutes(minute.toLong()).toInstant().toEpochMilli()
    private fun fg(minute: Int, pkg: String, date: LocalDate = today) = UsageEvent(at(date, minute), pkg, true)
    private fun bg(minute: Int, pkg: String, date: LocalDate = today) = UsageEvent(at(date, minute), pkg, false)
    private fun screenOff(minute: Int) = UsageEvent(at(today, minute), null, false)

    private fun block(start: Int, minutes: Int, status: BlockStatus = BlockStatus.PLANNED, type: BlockType = BlockType.TASK) =
        ScheduledBlock(
            id = start.toLong(), epochDay = day, startMinute = start, durationMinutes = minutes, type = type,
            title = "b", category = Category.CODE, cognitiveLoad = 2, priority = 3, status = status, itemKey = "k$start",
        )

    // ------------------------------------------------------------------ events -> sessions
    @Test
    fun `switching apps, going to background and screen off all close a session`() {
        val events = listOf(
            fg(600, "a"), fg(610, "b"),          // a: 600-610 (closed by b)
            bg(620, "b"),                        // b: 610-620
            fg(630, "c"), screenOff(645),        // c: 630-645
        )
        val s = PhoneUsageCalculator.sessions(events, at(today, 700), zone, emptySet())
        assertEquals(listOf(Triple("a", 600, 610), Triple("b", 610, 620), Triple("c", 630, 645)), s.map { Triple(it.packageName, it.startMinute, it.endMinute) })
    }

    @Test
    fun `an app still open is counted until now and events may arrive unsorted`() {
        val s = PhoneUsageCalculator.sessions(listOf(fg(700, "a"), bg(650, "z")), at(today, 730), zone, emptySet())
        assertEquals(listOf(PhoneSession(day, "a", 700, 730)), s)
    }

    @Test
    fun `ignored packages and tiny sessions are dropped`() {
        val peek = UsageEvent(at(today, 800) + 2_000, "b", false)
        val events = listOf(fg(780, "launcher"), fg(790, "a"), bg(795, "a"), UsageEvent(at(today, 800), "b", true), peek)
        val s = PhoneUsageCalculator.sessions(events, at(today, 900), zone, setOf("launcher"))
        assertEquals(listOf(PhoneSession(day, "a", 790, 795)), s)
    }

    @Test
    fun `a session over midnight is split into two days`() {
        val yesterday = today.minusDays(1)
        val s = PhoneUsageCalculator.sessions(listOf(fg(1420, "a", yesterday), bg(30, "a")), at(today, 60), zone, emptySet())
        assertEquals(listOf(PhoneSession(day - 1, "a", 1420, 1440), PhoneSession(day, "a", 0, 30)), s)
    }

    @Test
    fun `no events gives no sessions`() {
        assertTrue(PhoneUsageCalculator.sessions(emptyList(), at(today, 60), zone, emptySet()).isEmpty())
    }

    // ------------------------------------------------------------------ statistics
    @Test
    fun `overlapping sessions are not double counted and opens merge quick returns`() {
        val sessions = listOf(
            PhoneSession(day, "a", 600, 630),
            PhoneSession(day, "b", 620, 640),   // overlaps a (split-screen / picture-in-picture)
            PhoneSession(day, "a", 630, 650),   // a restarts right away (new activity): same open
            PhoneSession(day, "a", 700, 710),   // a new open
        )
        assertEquals(60, PhoneUsageCalculator.day(sessions, today).minutes)
        val a = PhoneUsageCalculator.apps(sessions).first { it.packageName == "a" }
        assertEquals(60, a.minutes)
        assertEquals(2, a.opens)
        assertEquals(listOf(600 to 650, 700 to 710), PhoneUsageCalculator.merged(sessions, joinGap = 2))
    }

    @Test
    fun `only passed planned work blocks mostly spent on the phone are lost`() {
        val sessions = listOf(PhoneSession(day, "a", 600, 640), PhoneSession(day, "a", 720, 730))
        val blocks = listOf(
            block(600, 60),                              // 40/60 on phone -> lost
            block(700, 60),                              // 10/60 -> kept
            block(600, 30, status = BlockStatus.DONE),   // done blocks are never touched
            block(600, 30, type = BlockType.BREAK),      // breaks are not work
            block(720, 10).copy(id = 99),                // all on the phone, but still running at 725
        )
        val lost = PhoneUsageCalculator.blocksLostToPhone(blocks, sessions, day, nowMinute = 725)
        assertEquals(listOf(600L), lost.map { it.id })
        assertEquals(listOf(600L, 99L), PhoneUsageCalculator.blocksLostToPhone(blocks, sessions, day, nowMinute = 800).map { it.id })
    }

    @Test
    fun `reclaim hint uses the usual phone time of this hour over past days`() {
        val sessions = (1..4).map { PhoneSession(day - it, "a", 21 * 60, 21 * 60 + 40) } +
            PhoneSession(day - 30, "a", 9 * 60, 10 * 60) +   // too old to count
            PhoneSession(day, "a", 9 * 60, 9 * 60 + 59)      // today never counts toward "usual"
        assertEquals(40, PhoneUsageCalculator.reclaimHint(sessions, today, 21 * 60 + 5))
        assertNull(PhoneUsageCalculator.reclaimHint(sessions, today, 9 * 60 + 5))
        assertNull(PhoneUsageCalculator.reclaimHint(emptyList(), today, 21 * 60))
    }

    @Test
    fun `period stats count days, goal and phone time inside planned work`() {
        val sessions = listOf(
            PhoneSession(day, "a", 600, 690),        // 90 min, inside a missed block for 30
            PhoneSession(day - 1, "b", 1300, 1330),  // 30 min
            PhoneSession(day - 10, "a", 0, 500),     // outside a 7-day period
        )
        val blocks = listOf(block(660, 60, status = BlockStatus.MISSED), block(600, 30))  // planned blocks are ignored
        val p = PhoneUsageCalculator.period(sessions, blocks, today, days = 7, goalMinutes = 60)
        assertEquals(120, p.totalMinutes)
        assertEquals(2, p.trackedDays)
        assertEquals(60, p.dailyAverageMinutes)
        assertEquals(1, p.daysWithinGoal)
        assertEquals(30, p.duringPlannedWork)
        assertEquals(60, p.byHour[10])
        assertEquals(listOf("a", "b"), p.apps.map { it.packageName })
    }
}

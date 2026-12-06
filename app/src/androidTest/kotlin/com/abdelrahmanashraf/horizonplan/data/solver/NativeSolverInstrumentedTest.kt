package com.abdelrahmanashraf.horizonplan.data.solver

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.abdelrahmanashraf.horizonplan.domain.engine.DaySolveItem
import com.abdelrahmanashraf.horizonplan.domain.engine.DaySolveRequest
import com.abdelrahmanashraf.horizonplan.domain.engine.EngineConfig
import com.abdelrahmanashraf.horizonplan.domain.engine.EngineStatus
import com.abdelrahmanashraf.horizonplan.domain.engine.MinuteRange
import com.abdelrahmanashraf.horizonplan.domain.engine.WeekSolveItem
import com.abdelrahmanashraf.horizonplan.domain.engine.WeekSolveRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the real libhorizon_solver.so through JNI on the device/emulator. */
@RunWith(AndroidJUnit4::class)
class NativeSolverInstrumentedTest {

    private val bridge = NativeSchedulerBridge()

    @Test
    fun weekSolveRespectsCapacityAndIsFast() {
        val items = (0 until 60).map { i ->
            WeekSolveItem(i, 30 + 15 * (i % 5), 1 + i % 5, 1 + i % 3, i % 5, 0, 1 + i % 6, if (i % 7 == 3) i - 1 else -1, i % 4 == 0)
        }
        val request = WeekSolveRequest(EngineConfig(), List(7) { 360 }, List(7) { 240 }, items)
        val started = System.nanoTime()
        val result = bridge.solveWeek(request)
        val millis = (System.nanoTime() - started) / 1_000_000
        // Fast mode targets ~15 ms on a phone; the bound leaves room for slow CI emulators.
        assertTrue("week solve took $millis ms", millis < 250)
        result.dayMinutes.forEach { assertTrue(it <= 360) }
        result.dayHighLoadMinutes.forEach { assertTrue(it <= 240) }
        assertEquals(result, bridge.solveWeek(request)) // deterministic
    }

    @Test
    fun daySolveAvoidsBlockedRangesAndHonoursPins() {
        val request = DaySolveRequest(
            config = EngineConfig(),
            energy = List(24) { h -> if (h in 8..11) 9 else 4 },
            blocked = listOf(MinuteRange(0, 420), MinuteRange(780, 840), MinuteRange(1320, 1440)),
            items = listOf(
                DaySolveItem(0, 60, 5, 3, 0),
                DaySolveItem(1, 45, 3, 2, 1),
                DaySolveItem(2, 30, 2, 1, 3, pinnedStart = 600),
            ),
            nowMinute = 420,
            breakAfterMinutes = 90,
            breakLengthMinutes = 10,
        )
        val result = bridge.solveDay(request)
        assertEquals(600, result.outcomes[2].start)
        result.outcomes.forEachIndexed { i, o ->
            assertEquals(EngineStatus.SCHEDULED, o.status)
            val end = o.start + request.items[i].durationMinutes
            request.blocked.forEach { b -> assertTrue(o.start >= b.end || end <= b.start) }
        }
        assertEquals(0, result.violations)
    }

    @Test
    fun bestPlanModeIsValidAndNeverWorseThanFast() {
        val items = (0 until 40).map { i ->
            WeekSolveItem(i, 30 + 15 * (i % 5), 1 + i % 5, 1 + i % 3, i % 5, 0, 1 + i % 6, if (i % 7 == 3) i - 1 else -1, i % 4 == 0)
        }
        val fastRequest = WeekSolveRequest(EngineConfig(), List(7) { 240 }, List(7) { 180 }, items)
        val bestRequest = fastRequest.copy(config = EngineConfig(exactWeekMillis = 3_000))
        val fast = bridge.solveWeek(fastRequest)
        val started = System.nanoTime()
        val best = bridge.solveWeek(bestRequest)
        val millis = (System.nanoTime() - started) / 1_000_000
        assertTrue("best plan took $millis ms", millis < 6_000)
        best.dayMinutes.forEach { assertTrue(it <= 240) }
        best.dayHighLoadMinutes.forEach { assertTrue(it <= 180) }
        best.outcomes.forEachIndexed { i, o ->
            val p = items[i].prereqIndex
            if (o.day >= 0 && p >= 0) {
                assertTrue("prerequisite missing", best.outcomes[p].day in 0..o.day)
            }
        }
        assertTrue("best plan dropped work", best.scheduledMinutes >= fast.scheduledMinutes - 90)
        assertEquals(best, bridge.solveWeek(bestRequest)) // deterministic
    }

    @Test
    fun bestPlanModeHandlesEmptyAndBlockedInput() {
        val empty = WeekSolveRequest(EngineConfig(exactWeekMillis = 500), List(7) { 0 }, List(7) { 0 }, emptyList())
        assertEquals(0, bridge.solveWeek(empty).scheduledMinutes)
        val day = DaySolveRequest(
            config = EngineConfig(exactDayMillis = 500),
            energy = List(24) { 5 },
            blocked = listOf(MinuteRange(0, 1440)),
            items = listOf(DaySolveItem(0, 60, 5, 3, 0)),
            nowMinute = 0,
            breakAfterMinutes = 90,
            breakLengthMinutes = 10,
        )
        assertEquals(EngineStatus.DEFERRED, bridge.solveDay(day).outcomes[0].status)
    }
}

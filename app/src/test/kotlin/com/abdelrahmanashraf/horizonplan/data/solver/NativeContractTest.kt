package com.abdelrahmanashraf.horizonplan.data.solver

import com.abdelrahmanashraf.horizonplan.domain.engine.DaySolveItem
import com.abdelrahmanashraf.horizonplan.domain.engine.DaySolveRequest
import com.abdelrahmanashraf.horizonplan.domain.engine.EngineConfig
import com.abdelrahmanashraf.horizonplan.domain.engine.MinuteRange
import com.abdelrahmanashraf.horizonplan.domain.engine.WeekSolveItem
import com.abdelrahmanashraf.horizonplan.domain.engine.WeekSolveRequest
import com.abdelrahmanashraf.horizonplan.domain.model.SolverWeights
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** Locks the flat wire format shared with app/src/main/cpp/flat_codec.h. */
class NativeContractTest {

    @Test
    fun `params are laid out in contract order`() {
        val p = NativeContract.params(
            EngineConfig(seed = 7, maxIterations = 100, timeBudgetMicros = 5, weights = SolverWeights(1, 2, 3, 4, 5, 6, 7)),
            breakAfter = 90, breakLength = 10, nowMinute = 600, windowMinutes = 45, topK = 3, energyNow = 8,
        )
        assertArrayEquals(intArrayOf(7, 100, 5, 1, 2, 3, 4, 5, 6, 7, 90, 10, 600, 45, 3, 8), p)
        assertEquals(NativeContract.PARAM_COUNT, p.size)
    }

    @Test
    fun `week items use stride 11`() {
        val request = WeekSolveRequest(
            EngineConfig(), listOf(60), listOf(60),
            listOf(WeekSolveItem(4, 30, 5, 3, 2, 0, 6, -1, true, prevDay = 2, fixedDay = -1)),
        )
        assertArrayEquals(intArrayOf(4, 30, 5, 3, 2, 0, 6, -1, 1, 2, -1), NativeContract.weekItems(request))
    }

    @Test
    fun `decode week result`() {
        val raw = intArrayOf(
            NativeContract.VERSION, 2, 2, 90, 120, 0, 60, 30, 500, // header
            0, 0, 0, -1, 2, 1, // items
            60, 60, 0, 0, // days
        )
        val r = NativeContract.decodeWeek(raw)
        assertEquals(0, r.outcomes[0].day)
        assertEquals(2, r.outcomes[1].status)
        assertEquals(1, r.outcomes[1].reason)
        assertEquals(listOf(60, 0), r.dayMinutes)
        assertEquals(500, r.iterations)
    }

    @Test
    fun `day encode and decode`() {
        val request = DaySolveRequest(
            EngineConfig(), List(24) { 5 }, listOf(MinuteRange(0, 420)),
            listOf(DaySolveItem(0, 45, 3, 3, 0, pinnedStart = -1, prevStart = 540)), 480, 90, 10,
        )
        assertArrayEquals(intArrayOf(0, 45, 3, 3, 0, -1, 540, 0), NativeContract.dayItems(request))
        assertArrayEquals(intArrayOf(0, 420), NativeContract.blocked(request.blocked))
        val decoded = NativeContract.decodeDay(intArrayOf(2, 1, 1, 0, 42, 540, 0, 0, 585, 595, 0))
        assertEquals(540, decoded.outcomes.single().start)
        assertEquals(listOf(MinuteRange(585, 595)), decoded.breaks)
        assertEquals(emptyList<MinuteRange>(), decoded.outcomes.single().pieces)
    }

    @Test
    fun `day decode returns split pieces in time order`() {
        // header, 2 items, 0 breaks, then 3 pieces: item 0 at 900+40 and 980+50, item 1 none
        val raw = intArrayOf(2, 2, 0, 0, 7, 900, 0, 0, -1, 1, 6, 2, 0, 980, 50, 0, 900, 40)
        val decoded = NativeContract.decodeDay(raw)
        assertEquals(listOf(MinuteRange(900, 940), MinuteRange(980, 1030)), decoded.outcomes[0].pieces)
        assertEquals(emptyList<MinuteRange>(), decoded.outcomes[1].pieces)
    }

    @Test
    fun `older results without a pieces tail still decode`() {
        assertEquals(emptyList<MinuteRange>(), NativeContract.decodeDay(intArrayOf(2, 1, 0, 0, 1, 540, 0, 0)).outcomes.single().pieces)
    }

    @Test
    fun `decode quick ranking`() {
        assertEquals(listOf(2, 0), NativeContract.decodeQuick(intArrayOf(2, 2, 0)))
        assertEquals(emptyList<Int>(), NativeContract.decodeQuick(intArrayOf()))
    }
}

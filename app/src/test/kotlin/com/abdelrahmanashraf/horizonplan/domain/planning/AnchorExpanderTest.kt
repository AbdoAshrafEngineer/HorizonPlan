package com.abdelrahmanashraf.horizonplan.domain.planning

import com.abdelrahmanashraf.horizonplan.domain.engine.MinuteRange
import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class AnchorExpanderTest {

    private val sunday = LocalDate.of(2026, 12, 6)

    @Test
    fun `overnight anchors split across midnight`() {
        val sleep = Anchor(1, "Sleep", AnchorKind.SLEEP, 23 * 60, 7 * 60)
        assertEquals(listOf(MinuteRange(0, 420), MinuteRange(1380, 1440)), AnchorExpander.blockedRanges(listOf(sleep), sunday))
    }

    @Test
    fun `overnight tail only appears if the anchor occurred yesterday`() {
        // Friday-night only party: the Saturday morning tail exists, Sunday morning has nothing.
        val party = Anchor(1, "Late", AnchorKind.OTHER, 22 * 60, 2 * 60, dayMask = Anchor.maskOf(DayOfWeek.FRIDAY))
        val saturday = sunday.minusDays(1)
        assertEquals(listOf(MinuteRange(0, 120)), AnchorExpander.blockedRanges(listOf(party), saturday))
        assertEquals(emptyList<MinuteRange>(), AnchorExpander.blockedRanges(listOf(party), sunday))
    }

    @Test
    fun `day masks, dated one-offs and inactive anchors`() {
        val work = Anchor(1, "Work", AnchorKind.WORK, 540, 1020, dayMask = Anchor.maskOf(DayOfWeek.MONDAY))
        val oneOff = Anchor(2, "Dentist", AnchorKind.OTHER, 600, 660, specificEpochDay = sunday.toEpochDay())
        val off = Anchor(3, "Off", AnchorKind.OTHER, 0, 60, isActive = false)
        assertEquals(listOf(MinuteRange(600, 660)), AnchorExpander.blockedRanges(listOf(work, oneOff, off), sunday))
        assertEquals(listOf(MinuteRange(540, 1020)), AnchorExpander.blockedRanges(listOf(work, oneOff, off), sunday.plusDays(1)))
    }

    @Test
    fun `merge and free minutes`() {
        val merged = AnchorExpander.merge(listOf(MinuteRange(60, 120), MinuteRange(100, 200), MinuteRange(300, 310)))
        assertEquals(listOf(MinuteRange(60, 200), MinuteRange(300, 310)), merged)
        assertEquals(1440 - 150, AnchorExpander.freeMinutes(merged))
    }
}

package com.abdelrahmanashraf.horizonplan.domain.prayer

import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.Task
import com.abdelrahmanashraf.horizonplan.domain.model.UserSettings
import com.abdelrahmanashraf.horizonplan.domain.planning.HorizonSnapshot
import com.abdelrahmanashraf.horizonplan.domain.planning.PlanningCoordinator
import com.abdelrahmanashraf.horizonplan.testing.GreedyFakeEngine
import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrayerAnchorsTest {

    private val cairo = Cities.byId("cairo")!!.toLocation()
    private val settings = PrayerSettings(enabled = true, location = cairo, ramadanEnabled = true)
    private val sunday = LocalDate.of(2026, 12, 6)

    @Test
    fun `five prayer blocks with travel time on a normal day`() {
        val anchors = PrayerAnchors.forDate(sunday, settings)
        assertEquals(5, anchors.size)
        assertTrue(anchors.all { it.kind == AnchorKind.PRAYER && it.specificEpochDay == sunday.toEpochDay() && it.id < 0 })
        val t = PrayerAnchors.times(sunday, settings)!!
        val dhuhr = anchors.single { PrayerAnchors.blockOf(it.title) == PrayerBlock.DHUHR }
        assertEquals(t.dhuhr - 10, dhuhr.startMinute)
        assertEquals(t.dhuhr + 15 + 10, dhuhr.endMinute)
    }

    @Test
    fun `jumuah replaces dhuhr on friday and disabled prayers are skipped`() {
        val friday = sunday.with(DayOfWeek.FRIDAY)
        val anchors = PrayerAnchors.forDate(friday, settings.copy(enabledPrayers = Prayer.entries.toSet() - Prayer.FAJR))
        val blocks = anchors.mapNotNull { PrayerAnchors.blockOf(it.title) }
        assertTrue(PrayerBlock.JUMUAH in blocks)
        assertTrue(PrayerBlock.DHUHR !in blocks && PrayerBlock.FAJR !in blocks)
        val jumuah = anchors.single { PrayerAnchors.blockOf(it.title) == PrayerBlock.JUMUAH }
        assertEquals(10 + 45 + 10, jumuah.endMinute - jumuah.startMinute)
    }

    @Test
    fun `offsets shift a single prayer`() {
        val base = PrayerAnchors.times(sunday, settings)!!
        val shifted = PrayerAnchors.times(sunday, settings.copy(offsets = mapOf(Prayer.DHUHR to 4)))!!
        assertEquals(base.dhuhr + 4, shifted.dhuhr)
        assertEquals(base.asr, shifted.asr)
    }

    @Test
    fun `ramadan adds suhoor iftar taraweeh and lowers the deep work cap`() {
        val ramadanDay = LocalDate.of(2026, 3, 1)
        val blocks = PrayerAnchors.forDate(ramadanDay, settings).mapNotNull { PrayerAnchors.blockOf(it.title) }
        assertTrue(blocks.containsAll(listOf(PrayerBlock.SUHOOR, PrayerBlock.IFTAR, PrayerBlock.TARAWEEH)))
        assertEquals(180, PrayerAnchors.highLoadCap(ramadanDay, 240, settings))
        assertEquals(240, PrayerAnchors.highLoadCap(sunday, 240, settings))
    }

    @Test
    fun `disabled or location-less settings generate nothing`() {
        assertTrue(PrayerAnchors.forRange(PrayerSettings(), sunday, 7).isEmpty())
        assertTrue(PrayerAnchors.forRange(PrayerSettings(enabled = true), sunday, 7).isEmpty())
        assertEquals(35, PrayerAnchors.forRange(settings, sunday, 7).size)
    }

    @Test
    fun `planner never schedules work on top of prayer blocks`() {
        val prayerAnchors = PrayerAnchors.forRange(settings, sunday.minusDays(1), 8)
        val tasks = (1L..10L).map { Task(it, "T$it", 60, 60, sunday.toEpochDay() + 3, 3, 2, Category.CODE) }
        val snapshot = HorizonSnapshot(sunday, 8 * 60, tasks, emptyList(), prayerAnchors, emptyList(), UserSettings(prayer = settings))
        val outcome = PlanningCoordinator(GreedyFakeEngine()) { 0L }.planWeek(snapshot)
        val work = outcome.blocks.filter { it.type == BlockType.TASK }
        assertEquals(600, work.sumOf { it.durationMinutes })
        for (b in work) {
            prayerAnchors.filter { it.specificEpochDay == b.epochDay }.forEach { a ->
                assertTrue("${b.title} overlaps ${a.title}", b.endMinute <= a.startMinute || b.startMinute >= a.endMinute)
            }
        }
    }

    @org.junit.Test
    fun `ramadan mode is off by default`() {
        val plain = settings.copy(ramadanEnabled = false)
        val ramadanDay = LocalDate.of(2026, 3, 1)
        val blocks = PrayerAnchors.forDate(ramadanDay, plain).mapNotNull { PrayerAnchors.blockOf(it.title) }
        org.junit.Assert.assertFalse(blocks.contains(PrayerBlock.SUHOOR))
        assertEquals(240, PrayerAnchors.highLoadCap(ramadanDay, 240, plain))
        org.junit.Assert.assertFalse(PrayerSettings().ramadanEnabled)
    }
}

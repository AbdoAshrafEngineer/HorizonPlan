package com.abdelrahmanashraf.horizonplan.domain.prayer

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reference values from published 2026 timetables (see comments); tolerance a few minutes. */
class PrayerTimesCalculatorTest {

    private fun hm(h: Int, m: Int) = h * 60 + m

    private fun assertNear(label: String, expected: Int, actual: Int, tolerance: Int = 2) {
        assertTrue("$label expected ${expected / 60}:${expected % 60} got ${actual / 60}:${actual % 60}", kotlin.math.abs(expected - actual) <= tolerance)
    }

    @Test
    fun `cairo egyptian method matches published timetable`() {
        // al-habib.info, Bader district (30.169, 31.694), 1 Dec 2026, Egyptian General Authority.
        val loc = PrayerLocation("Bader", 30.169, 31.694, "Africa/Cairo", "EG")
        val t = PrayerTimesCalculator.calculate(LocalDate.of(2026, 12, 1), loc, CalcMethod.AUTO)
        assertNear("fajr", hm(5, 1), t.fajr)
        assertNear("sunrise", hm(6, 31), t.sunrise)
        assertNear("dhuhr", hm(11, 46), t.dhuhr, tolerance = 4) // Egyptian tables add a safety margin
        assertNear("asr", hm(14, 35), t.asr)
        assertNear("maghrib", hm(16, 54), t.maghrib)
        assertNear("isha", hm(18, 16), t.isha)
    }

    @Test
    fun `cairo muslim world league matches published timetable`() {
        // truecalendar.com, Cairo, 12 Dec 2026, MWL 18/17.
        val loc = PrayerLocation("Cairo", 30.0444, 31.2357, "Africa/Cairo", "EG")
        val t = PrayerTimesCalculator.calculate(LocalDate.of(2026, 12, 12), loc, CalcMethod.MUSLIM_WORLD_LEAGUE)
        assertNear("fajr", hm(5, 16), t.fajr)
        assertNear("sunrise", hm(6, 41), t.sunrise)
        assertNear("dhuhr", hm(11, 49), t.dhuhr)
        assertNear("asr", hm(14, 38), t.asr)
        assertNear("maghrib", hm(16, 56), t.maghrib)
        assertNear("isha", hm(18, 17), t.isha)
    }

    @Test
    fun `riyadh umm al qura matches published timetable`() {
        // halaltrip.com, Riyadh, 9 Nov 2026, Umm al-Qura.
        val loc = PrayerLocation("Riyadh", 24.7136, 46.6753, "Asia/Riyadh", "SA")
        val t = PrayerTimesCalculator.calculate(LocalDate.of(2026, 11, 9), loc, CalcMethod.AUTO)
        assertNear("fajr", hm(4, 45), t.fajr)
        assertNear("sunrise", hm(6, 5), t.sunrise)
        assertNear("dhuhr", hm(11, 37), t.dhuhr)
        assertNear("asr", hm(14, 46), t.asr)
        assertNear("maghrib", hm(17, 9), t.maghrib)
        assertEquals(t.maghrib + 90, t.isha)
    }

    @Test
    fun `hanafi asr is later and ramadan is detected from the hijri calendar`() {
        val loc = PrayerLocation("Cairo", 30.0444, 31.2357, "Africa/Cairo", "EG")
        val date = LocalDate.of(2026, 12, 12)
        val standard = PrayerTimesCalculator.calculate(date, loc, CalcMethod.EGYPTIAN)
        val hanafi = PrayerTimesCalculator.calculate(date, loc, CalcMethod.EGYPTIAN, hanafiAsr = true)
        assertTrue(hanafi.asr > standard.asr + 30)
        // Ramadan 1447 AH began around 18-19 Feb 2026.
        assertTrue(isRamadan(LocalDate.of(2026, 3, 1)))
        assertFalse(isRamadan(LocalDate.of(2026, 12, 5)))
    }

    @Test
    fun `country picks the official method`() {
        assertEquals(CalcMethod.EGYPTIAN, CalcMethod.forCountry("eg"))
        assertEquals(CalcMethod.UMM_AL_QURA, CalcMethod.forCountry("SA"))
        assertEquals(CalcMethod.DUBAI, CalcMethod.forCountry("AE"))
        assertEquals(CalcMethod.MUSLIM_WORLD_LEAGUE, CalcMethod.forCountry("GB"))
    }
}

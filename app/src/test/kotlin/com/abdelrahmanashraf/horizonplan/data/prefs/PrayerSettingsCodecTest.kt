package com.abdelrahmanashraf.horizonplan.data.prefs

import com.abdelrahmanashraf.horizonplan.domain.prayer.CalcMethod
import com.abdelrahmanashraf.horizonplan.domain.prayer.Prayer
import com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerLocation
import com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PrayerSettingsCodecTest {

    @Test
    fun `round trip keeps every field`() {
        val original = PrayerSettings(
            enabled = true,
            location = PrayerLocation("Cairo", 30.0444, 31.2357, "Africa/Cairo", "EG"),
            method = CalcMethod.EGYPTIAN,
            hanafiAsr = true,
            enabledPrayers = setOf(Prayer.FAJR, Prayer.MAGHRIB),
            prayerMinutes = 20,
            beforeMinutes = 5,
            afterMinutes = 15,
            offsets = mapOf(Prayer.ISHA to 3),
            ramadanEnabled = true,
            ramadanCapPercent = 60,
        )
        assertEquals(original, PrayerSettingsCodec.decode(PrayerSettingsCodec.encode(original)))
    }

    @Test
    fun `corrupt or empty data falls back to defaults`() {
        assertEquals(PrayerSettings(), PrayerSettingsCodec.decode("not json"))
        assertEquals(PrayerSettings(), PrayerSettingsCodec.decode(""))
    }

    @Test
    fun `settings saved before ramadan mode existed keep it off`() {
        val legacy = org.json.JSONObject(PrayerSettingsCodec.encode(PrayerSettings(enabled = true)))
            .apply { remove("ramadanEnabled") }.toString()
        assertFalse(PrayerSettingsCodec.decode(legacy).ramadanEnabled)
    }
}

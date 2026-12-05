package com.abdelrahmanashraf.horizonplan.domain.prayer

import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import java.time.DayOfWeek
import java.time.LocalDate

/** User preferences for prayer anchors (stored in DataStore). */
data class PrayerSettings(
    val enabled: Boolean = false,
    val location: PrayerLocation? = null,
    val method: CalcMethod = CalcMethod.AUTO,
    val hanafiAsr: Boolean = false,
    val enabledPrayers: Set<Prayer> = Prayer.entries.toSet(),
    val prayerMinutes: Int = 15,
    val jumuahEnabled: Boolean = true,
    val jumuahMinutes: Int = 45,
    /** Walking / wudu before, and returning after, every prayer block. */
    val beforeMinutes: Int = 10,
    val afterMinutes: Int = 10,
    /** Per-prayer ± minutes to match the local mosque. */
    val offsets: Map<Prayer, Int> = emptyMap(),
    /** Ramadan mode (Suhoor, Iftar, Taraweeh, lower deep-work cap). Off until the user turns it on. */
    val ramadanEnabled: Boolean = false,
    val suhoorEnabled: Boolean = true,
    val suhoorMinutes: Int = 30,
    val iftarEnabled: Boolean = true,
    val iftarMinutes: Int = 45,
    val taraweehEnabled: Boolean = true,
    val taraweehMinutes: Int = 60,
    val ramadanLowerCap: Boolean = true,
    val ramadanCapPercent: Int = 75,
) {
    val isActive: Boolean get() = enabled && location != null
}

/** Which kind of generated block an anchor title stands for (titles are localised in the UI). */
enum class PrayerBlock { FAJR, DHUHR, ASR, MAGHRIB, ISHA, JUMUAH, SUHOOR, IFTAR, TARAWEEH }

/**
 * Turns daily prayer times into dated anchors so the planner never schedules over them.
 * Generated anchors have negative ids and titles "prayer:<BLOCK>".
 */
object PrayerAnchors {
    const val TITLE_PREFIX = "prayer:"

    fun blockOf(title: String): PrayerBlock? =
        if (title.startsWith(TITLE_PREFIX)) runCatching { PrayerBlock.valueOf(title.removePrefix(TITLE_PREFIX)) }.getOrNull() else null

    /** Prayer times with the user's per-prayer offsets applied, or null when disabled. */
    fun times(date: LocalDate, settings: PrayerSettings): DailyPrayerTimes? {
        val location = settings.location ?: return null
        if (!settings.enabled) return null
        val raw = PrayerTimesCalculator.calculate(date, location, settings.method, settings.hanafiAsr)
        fun adj(p: Prayer, v: Int) = (v + (settings.offsets[p] ?: 0)).coerceIn(0, 24 * 60 - 1)
        return raw.copy(
            fajr = adj(Prayer.FAJR, raw.fajr),
            dhuhr = adj(Prayer.DHUHR, raw.dhuhr),
            asr = adj(Prayer.ASR, raw.asr),
            maghrib = adj(Prayer.MAGHRIB, raw.maghrib),
            isha = adj(Prayer.ISHA, raw.isha),
        )
    }

    fun forDate(date: LocalDate, settings: PrayerSettings): List<Anchor> {
        val t = times(date, settings) ?: return emptyList()
        val epoch = date.toEpochDay()
        val out = mutableListOf<Anchor>()
        var index = 0
        fun add(block: PrayerBlock, start: Int, end: Int) {
            val s = start.coerceIn(0, 24 * 60)
            val e = end.coerceIn(0, 24 * 60)
            if (e <= s) return
            out += Anchor(
                id = -(epoch * 20 + index++) - 1,
                title = TITLE_PREFIX + block.name,
                kind = AnchorKind.PRAYER,
                startMinute = s,
                endMinute = e,
                specificEpochDay = epoch,
            )
        }
        val friday = date.dayOfWeek == DayOfWeek.FRIDAY
        for (prayer in Prayer.entries) {
            if (prayer !in settings.enabledPrayers) continue
            val at = t.of(prayer)
            if (prayer == Prayer.DHUHR && friday && settings.jumuahEnabled) {
                add(PrayerBlock.JUMUAH, at - settings.beforeMinutes, at + settings.jumuahMinutes + settings.afterMinutes)
            } else {
                add(PrayerBlock.valueOf(prayer.name), at - settings.beforeMinutes, at + settings.prayerMinutes + settings.afterMinutes)
            }
        }
        if (settings.ramadanEnabled && isRamadan(date)) {
            if (settings.suhoorEnabled) add(PrayerBlock.SUHOOR, t.fajr - settings.suhoorMinutes, t.fajr)
            if (settings.iftarEnabled) add(PrayerBlock.IFTAR, t.maghrib, t.maghrib + settings.iftarMinutes)
            if (settings.taraweehEnabled) {
                val start = t.isha + settings.prayerMinutes
                add(PrayerBlock.TARAWEEH, start, start + settings.taraweehMinutes + settings.afterMinutes)
            }
        }
        return out
    }

    fun forRange(settings: PrayerSettings, from: LocalDate, days: Int): List<Anchor> =
        if (!settings.isActive) emptyList() else (0 until days).flatMap { forDate(from.plusDays(it.toLong()), settings) }

    /** Daily deep-work cap, reduced while fasting if the user asked for it. */
    fun highLoadCap(date: LocalDate, baseCap: Int, settings: PrayerSettings): Int =
        if (settings.isActive && settings.ramadanEnabled && settings.ramadanLowerCap && isRamadan(date)) baseCap * settings.ramadanCapPercent / 100 else baseCap
}

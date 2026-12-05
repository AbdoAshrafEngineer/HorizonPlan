package com.abdelrahmanashraf.horizonplan.domain.prayer

import java.time.LocalDate
import java.time.ZoneId
import java.time.chrono.HijrahDate
import java.time.temporal.ChronoField
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

enum class Prayer { FAJR, DHUHR, ASR, MAGHRIB, ISHA }

/**
 * Calculation conventions. [ishaMinutes] > 0 means Isha is a fixed interval after Maghrib
 * (Umm al-Qura adds 30 more minutes in Ramadan).
 */
enum class CalcMethod(val fajrAngle: Double, val ishaAngle: Double, val ishaMinutes: Int = 0) {
    AUTO(19.5, 17.5),
    EGYPTIAN(19.5, 17.5),
    UMM_AL_QURA(18.5, 0.0, ishaMinutes = 90),
    MUSLIM_WORLD_LEAGUE(18.0, 17.0),
    DUBAI(18.2, 18.2),
    KUWAIT(18.0, 17.5),
    QATAR(18.0, 0.0, ishaMinutes = 90),
    KARACHI(18.0, 18.0),
    NORTH_AMERICA(15.0, 15.0);

    companion object {
        /** Official convention per country (ISO 3166 alpha-2). */
        fun forCountry(countryCode: String): CalcMethod = when (countryCode.uppercase()) {
            "EG", "SD", "LY" -> EGYPTIAN
            "SA", "BH", "OM", "YE" -> UMM_AL_QURA
            "AE" -> DUBAI
            "KW" -> KUWAIT
            "QA" -> QATAR
            "PK", "IN", "BD", "AF" -> KARACHI
            "US", "CA" -> NORTH_AMERICA
            else -> MUSLIM_WORLD_LEAGUE
        }
    }
}

data class PrayerLocation(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val zoneId: String,
    val countryCode: String,
)

/** Times in minutes from local midnight. */
data class DailyPrayerTimes(
    val date: LocalDate,
    val fajr: Int,
    val sunrise: Int,
    val dhuhr: Int,
    val asr: Int,
    val maghrib: Int,
    val isha: Int,
) {
    fun of(prayer: Prayer): Int = when (prayer) {
        Prayer.FAJR -> fajr
        Prayer.DHUHR -> dhuhr
        Prayer.ASR -> asr
        Prayer.MAGHRIB -> maghrib
        Prayer.ISHA -> isha
    }
}

fun isRamadan(date: LocalDate): Boolean =
    runCatching { HijrahDate.from(date).get(ChronoField.MONTH_OF_YEAR) == 9 }.getOrDefault(false)

/**
 * Offline astronomical prayer-time calculation (standard sun-position formulas, as used by
 * PrayTimes/Adhan). Accurate to about a minute for latitudes below ~48°.
 */
object PrayerTimesCalculator {

    private const val SUNRISE_ANGLE = 0.833

    fun calculate(
        date: LocalDate,
        location: PrayerLocation,
        method: CalcMethod,
        hanafiAsr: Boolean = false,
    ): DailyPrayerTimes {
        val resolved = if (method == CalcMethod.AUTO) CalcMethod.forCountry(location.countryCode) else method
        val zone = runCatching { ZoneId.of(location.zoneId) }.getOrDefault(ZoneId.systemDefault())
        val offsetHours = zone.rules.getOffset(date.atTime(12, 0)).totalSeconds / 3600.0
        val jd = julianDay(date) - location.longitude / (15.0 * 24.0)
        val lat = location.latitude

        // Two passes: first with nominal day portions, then refined with the first result.
        var t = doubleArrayOf(5.0, 6.0, 12.0, 13.0, 18.0, 18.0)
        repeat(2) {
            val p = DoubleArray(6) { t[it] / 24.0 }
            t = doubleArrayOf(
                sunAngleTime(jd, p[0], lat, resolved.fajrAngle, ccw = true),
                sunAngleTime(jd, p[1], lat, SUNRISE_ANGLE, ccw = true),
                midDay(jd, p[2]),
                asrTime(jd, p[3], lat, if (hanafiAsr) 2.0 else 1.0),
                sunAngleTime(jd, p[4], lat, SUNRISE_ANGLE, ccw = false),
                if (resolved.ishaMinutes > 0) 0.0 else sunAngleTime(jd, p[5], lat, resolved.ishaAngle, ccw = false),
            )
        }
        val shift = offsetHours - location.longitude / 15.0
        val local = DoubleArray(6) { t[it] + shift }
        if (resolved.ishaMinutes > 0) {
            val extra = if (resolved == CalcMethod.UMM_AL_QURA && isRamadan(date)) 30 else 0
            local[5] = local[4] + (resolved.ishaMinutes + extra) / 60.0
        }
        fun minutes(h: Double) = (fixHour(h) * 60.0).roundToInt().coerceIn(0, 24 * 60 - 1)
        return DailyPrayerTimes(
            date = date,
            fajr = minutes(local[0]),
            sunrise = minutes(local[1]),
            dhuhr = minutes(local[2]),
            asr = minutes(local[3]),
            maghrib = minutes(local[4]),
            isha = minutes(local[5]),
        )
    }

    // ---------------------------------------------------------------- astronomy
    private fun julianDay(date: LocalDate): Double {
        var y = date.year
        var m = date.monthValue
        val d = date.dayOfMonth
        if (m <= 2) {
            y -= 1
            m += 12
        }
        val a = floor(y / 100.0)
        val b = 2 - a + floor(a / 4.0)
        return floor(365.25 * (y + 4716)) + floor(30.6001 * (m + 1)) + d + b - 1524.5
    }

    private class SunPosition(val declination: Double, val equation: Double)

    private fun sunPosition(jd: Double): SunPosition {
        val d = jd - 2451545.0
        val g = fixAngle(357.529 + 0.98560028 * d)
        val q = fixAngle(280.459 + 0.98564736 * d)
        val l = fixAngle(q + 1.915 * dsin(g) + 0.020 * dsin(2 * g))
        val e = 23.439 - 0.00000036 * d
        val ra = darctan2(dcos(e) * dsin(l), dcos(l)) / 15.0
        return SunPosition(declination = darcsin(dsin(e) * dsin(l)), equation = q / 15.0 - fixHour(ra))
    }

    private fun midDay(jd: Double, portion: Double): Double = fixHour(12 - sunPosition(jd + portion).equation)

    private fun sunAngleTime(jd: Double, portion: Double, lat: Double, angle: Double, ccw: Boolean): Double {
        val decl = sunPosition(jd + portion).declination
        val noon = midDay(jd, portion)
        val cosT = ((-dsin(angle) - dsin(decl) * dsin(lat)) / (dcos(decl) * dcos(lat))).coerceIn(-1.0, 1.0)
        val t = darccos(cosT) / 15.0
        return noon + if (ccw) -t else t
    }

    private fun asrTime(jd: Double, portion: Double, lat: Double, factor: Double): Double {
        val decl = sunPosition(jd + portion).declination
        val angle = -darccot(factor + dtan(abs(lat - decl)))
        return sunAngleTime(jd, portion, lat, angle, ccw = false)
    }

    private fun dsin(d: Double) = sin(Math.toRadians(d))
    private fun dcos(d: Double) = cos(Math.toRadians(d))
    private fun dtan(d: Double) = tan(Math.toRadians(d))
    private fun darcsin(x: Double) = Math.toDegrees(asin(x))
    private fun darccos(x: Double) = Math.toDegrees(acos(x))
    private fun darctan2(y: Double, x: Double) = Math.toDegrees(atan2(y, x))
    private fun darccot(x: Double) = Math.toDegrees(atan(1 / x))
    private fun fixAngle(a: Double) = a - 360.0 * floor(a / 360.0)
    private fun fixHour(h: Double) = h - 24.0 * floor(h / 24.0)
}

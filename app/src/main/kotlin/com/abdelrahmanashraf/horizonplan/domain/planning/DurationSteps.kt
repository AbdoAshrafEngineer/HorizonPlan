package com.abdelrahmanashraf.horizonplan.domain.planning

/** − / + steps for durations: 5 min under 15, then whole quarter hours ("20m" + → 30m, − → 15m). */
object DurationSteps {
    fun up(minutes: Int, max: Int = 16 * 60): Int = (if (minutes < 15) minutes + 5 else (minutes / 15 + 1) * 15).coerceAtMost(max)
    fun down(minutes: Int, min: Int = 5): Int = (if (minutes <= 15) minutes - 5 else ((minutes - 1) / 15) * 15).coerceAtLeast(min)

    /** Length of a fixed time; crosses midnight when end <= start (0 = same minute, i.e. empty). */
    fun span(start: Int, end: Int): Int = Math.floorMod(end - start, MINUTES_PER_DAY)

    /** New end after changing the length; wraps past midnight. */
    fun endFor(start: Int, minutes: Int): Int = Math.floorMod(start + minutes, MINUTES_PER_DAY)
}

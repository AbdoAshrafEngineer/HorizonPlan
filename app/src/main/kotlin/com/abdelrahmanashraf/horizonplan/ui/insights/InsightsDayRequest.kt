package com.abdelrahmanashraf.horizonplan.ui.insights

import java.time.LocalDate

/** A day the Insights screen should open on (set by the day page just before navigating there). */
object InsightsDayRequest {
    @Volatile var day: LocalDate? = null

    fun take(): LocalDate? = day.also { day = null }
}

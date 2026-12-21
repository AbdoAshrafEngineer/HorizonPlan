package com.abdelrahmanashraf.horizonplan.ui.today

import java.time.LocalDate

/** A day the Today page should open on (set by the Week page just before navigating there). */
object DayRequest {
    @Volatile var day: LocalDate? = null

    fun take(): LocalDate? = day.also { day = null }
}

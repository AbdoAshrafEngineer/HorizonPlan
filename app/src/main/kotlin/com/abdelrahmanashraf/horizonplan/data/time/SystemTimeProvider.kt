package com.abdelrahmanashraf.horizonplan.data.time

import com.abdelrahmanashraf.horizonplan.domain.repository.TimeProvider
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SystemTimeProvider @Inject constructor() : TimeProvider {
    override fun today(): LocalDate = LocalDate.now()
    override fun nowMinute(): Int = LocalTime.now().let { it.hour * 60 + it.minute }
    override fun millis(): Long = System.currentTimeMillis()
}

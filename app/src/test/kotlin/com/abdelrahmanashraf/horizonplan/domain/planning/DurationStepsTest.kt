package com.abdelrahmanashraf.horizonplan.domain.planning

import org.junit.Assert.assertEquals
import org.junit.Test

class DurationStepsTest {
    @Test fun upSnapsToQuarterHours() {
        assertEquals(10, DurationSteps.up(5)); assertEquals(15, DurationSteps.up(10))
        assertEquals(30, DurationSteps.up(15)); assertEquals(30, DurationSteps.up(20)); assertEquals(75, DurationSteps.up(60))
        assertEquals(960, DurationSteps.up(960)); assertEquals(1425, DurationSteps.up(1420, 1425))
    }

    @Test fun downSnapsAndStopsAtMin() {
        assertEquals(15, DurationSteps.down(20)); assertEquals(15, DurationSteps.down(30)); assertEquals(45, DurationSteps.down(60))
        assertEquals(10, DurationSteps.down(15)); assertEquals(5, DurationSteps.down(5)); assertEquals(15, DurationSteps.down(20, 15))
    }

    @Test fun spanAndEndWrapMidnight() {
        assertEquals(480, DurationSteps.span(23 * 60, 7 * 60))     // sleep 23:00–07:00
        assertEquals(60, DurationSteps.span(9 * 60, 10 * 60))
        assertEquals(0, DurationSteps.span(600, 600))
        assertEquals(30, DurationSteps.endFor(23 * 60 + 30, 60))    // 23:30 + 1h → 00:30
        assertEquals(17 * 60, DurationSteps.endFor(9 * 60, 8 * 60))
    }
}

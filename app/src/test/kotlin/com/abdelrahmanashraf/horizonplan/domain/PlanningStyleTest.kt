package com.abdelrahmanashraf.horizonplan.domain

import com.abdelrahmanashraf.horizonplan.domain.model.PlanningStyle
import com.abdelrahmanashraf.horizonplan.domain.model.SolverWeights
import com.abdelrahmanashraf.horizonplan.domain.model.WeightKey
import com.abdelrahmanashraf.horizonplan.domain.model.WeightLevel
import com.abdelrahmanashraf.horizonplan.domain.model.Weights
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlanningStyleTest {
    @Test fun balancedIsTheTunedDefault() = assertEquals(SolverWeights(), PlanningStyle.BALANCED.weights())

    @Test fun everyPresetIsRecognised() = PlanningStyle.entries.forEach { assertEquals(it, Weights.style(it.weights())) }

    @Test fun levelsRoundTrip() = WeightKey.entries.forEach { k ->
        WeightLevel.entries.forEach { l -> assertEquals(l, Weights.level(Weights.with(SolverWeights(), k, l), k)) }
    }

    @Test fun customMixHasNoStyle() =
        assertNull(Weights.style(Weights.with(SolverWeights(), WeightKey.ENERGY, WeightLevel.OFF)))

    @Test fun oldSliderValuesMapToNearestLevel() =
        assertEquals(WeightLevel.HIGH, Weights.level(SolverWeights(variance = 110), WeightKey.EVEN_WEEK))
}

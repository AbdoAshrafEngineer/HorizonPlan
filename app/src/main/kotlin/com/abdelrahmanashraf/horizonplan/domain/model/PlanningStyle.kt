package com.abdelrahmanashraf.horizonplan.domain.model

/**
 * Human-friendly layer over [SolverWeights]. Each weight has very different raw scales
 * (e.g. even-week 60 vs stability 2), so users pick a level relative to the tuned default.
 */
enum class WeightLevel(val factor: Double) { OFF(0.0), LOW(0.5), NORMAL(1.0), HIGH(2.0), MAX(3.0) }

enum class WeightKey { PRIORITY, LEARNING, EVEN_WEEK, ENERGY, FOCUS, STABILITY, URGENCY }

enum class PlanningStyle(val levels: Map<WeightKey, WeightLevel>) {
    BALANCED(emptyMap()),
    DEADLINES(mapOf(WeightKey.URGENCY to WeightLevel.MAX, WeightKey.PRIORITY to WeightLevel.HIGH, WeightKey.LEARNING to WeightLevel.LOW)),
    LEARNING(mapOf(WeightKey.LEARNING to WeightLevel.MAX)),
    CALM(mapOf(WeightKey.EVEN_WEEK to WeightLevel.MAX, WeightKey.STABILITY to WeightLevel.HIGH, WeightKey.FOCUS to WeightLevel.HIGH, WeightKey.URGENCY to WeightLevel.LOW)),
    DEEP_FOCUS(mapOf(WeightKey.FOCUS to WeightLevel.MAX, WeightKey.ENERGY to WeightLevel.HIGH));

    fun weights(): SolverWeights = WeightKey.entries.fold(SolverWeights()) { w, k ->
        Weights.with(w, k, levels[k] ?: WeightLevel.NORMAL)
    }
}

object Weights {
    private val defaults = SolverWeights()

    fun raw(w: SolverWeights, key: WeightKey): Int = when (key) {
        WeightKey.PRIORITY -> w.priority
        WeightKey.LEARNING -> w.learning
        WeightKey.EVEN_WEEK -> w.variance
        WeightKey.ENERGY -> w.energy
        WeightKey.FOCUS -> w.context
        WeightKey.STABILITY -> w.stability
        WeightKey.URGENCY -> w.urgency
    }

    fun with(w: SolverWeights, key: WeightKey, level: WeightLevel): SolverWeights {
        val v = Math.round(raw(defaults, key) * level.factor).toInt()
        return when (key) {
            WeightKey.PRIORITY -> w.copy(priority = v)
            WeightKey.LEARNING -> w.copy(learning = v)
            WeightKey.EVEN_WEEK -> w.copy(variance = v)
            WeightKey.ENERGY -> w.copy(energy = v)
            WeightKey.FOCUS -> w.copy(context = v)
            WeightKey.STABILITY -> w.copy(stability = v)
            WeightKey.URGENCY -> w.copy(urgency = v)
        }
    }

    /** Nearest level for any stored value (older free-form slider values included). */
    fun level(w: SolverWeights, key: WeightKey): WeightLevel {
        val base = raw(defaults, key).coerceAtLeast(1).toDouble()
        val ratio = raw(w, key) / base
        return WeightLevel.entries.minBy { kotlin.math.abs(it.factor - ratio) }
    }

    /** The preset the weights match exactly, or null for a custom mix. */
    fun style(w: SolverWeights): PlanningStyle? = PlanningStyle.entries.firstOrNull { it.weights() == w }
}

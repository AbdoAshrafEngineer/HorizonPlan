package com.abdelrahmanashraf.horizonplan.domain.voice

/** Instant task / fixed time / lesson guess; null when unavailable. */
fun interface TypeGuesser {
    fun guess(text: String): TypeClassifier.Guess?
}

package com.abdelrahmanashraf.horizonplan.domain.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Instant task / fixed time / lesson guess (~400 KB, no AI engine). Trained by ml/type_classifier.py on
 * Egyptian Arabic + English sentences; this file mirrors its features exactly (see that script's header),
 * and TypeClassifierTest checks both give the same probabilities.
 */
class TypeClassifier(weights: ByteArray) {

    data class Guess(val type: VoiceItemType, val confidence: Float)

    private val bias = FloatArray(CLASSES)
    private val w = FloatArray(BUCKETS * CLASSES)

    init {
        require(weights.size == (CLASSES + BUCKETS * CLASSES) * 4) { "type classifier: wrong weights size ${weights.size}" }
        val buf = ByteBuffer.wrap(weights).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        buf.get(bias)
        buf.get(w)
    }

    /** Probabilities in the order task, fixed, lesson. */
    fun probabilities(text: String): FloatArray {
        val feats = features(text)
        val z = DoubleArray(CLASSES) { bias[it].toDouble() }
        if (feats.isNotEmpty()) {
            val v = 1.0 / sqrt(feats.size.toDouble())
            val buckets = feats.mapTo(HashSet()) { bucket(it) }
            for (b in buckets) for (c in 0 until CLASSES) z[c] += w[b * CLASSES + c] * v
        }
        val max = z.max()
        val e = DoubleArray(CLASSES) { exp(z[it] - max) }
        val sum = e.sum()
        return FloatArray(CLASSES) { (e[it] / sum).toFloat() }
    }

    fun guess(text: String): Guess {
        val p = probabilities(text)
        val best = p.indices.maxBy { p[it] }
        return Guess(TYPES[best], p[best])
    }

    companion object {
        const val BUCKETS = 1 shl 15
        private const val CLASSES = 3
        private val TYPES = listOf(VoiceItemType.TASK, VoiceItemType.ANCHOR, VoiceItemType.LESSON)

        /** At or above this the guess is trusted on its own; below it the trained model is asked. */
        const val SURE = 0.8f

        internal fun tokens(text: String): List<String> {
            val t = VoiceTaskParser.normalize(text).map { if (it in '0'..'9') '0' else it }.joinToString("")
            val out = mutableListOf<String>()
            val cur = StringBuilder()
            for (ch in t) {
                if (Character.isLetterOrDigit(ch)) cur.append(ch) else if (cur.isNotEmpty()) { out += cur.toString(); cur.clear() }
            }
            if (cur.isNotEmpty()) out += cur.toString()
            return out
        }

        internal fun features(text: String): Set<String> {
            val toks = tokens(text)
            val feats = LinkedHashSet<String>()
            for (t in toks) {
                feats += "w:$t"
                val padded = " $t "
                for (n in 2..4) for (i in 0..padded.length - n) feats += "c:" + padded.substring(i, i + n)
            }
            for (i in 0 until toks.size - 1) feats += "b:" + toks[i] + "_" + toks[i + 1]
            return feats
        }

        /** FNV-1a 32 over UTF-16 code units, then mod [BUCKETS]. */
        internal fun bucket(feature: String): Int {
            var h = 0x811C9DC5.toInt()
            for (ch in feature) {
                h = h xor ch.code
                h *= 0x01000193
            }
            return ((h.toLong() and 0xFFFFFFFFL) % BUCKETS).toInt()
        }
    }
}

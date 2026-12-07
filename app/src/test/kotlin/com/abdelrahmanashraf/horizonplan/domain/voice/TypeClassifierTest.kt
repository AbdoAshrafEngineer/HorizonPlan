package com.abdelrahmanashraf.horizonplan.domain.voice

import java.io.File
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TypeClassifierTest {
    private val classifier = TypeClassifier(File("src/main/assets/models/type_classifier.bin").readBytes())

    /** Same probabilities as the Python trainer (ml/type_classifier.py) for the same sentences. */
    @Test fun matchesThePythonTrainer() {
        val fixtures = JSONArray(javaClass.classLoader!!.getResource("type_classifier_parity.json")!!.readText())
        for (i in 0 until fixtures.length()) {
            val f = fixtures.getJSONObject(i)
            val text = f.getString("text")
            val want = f.getJSONArray("p")
            val got = classifier.probabilities(text)
            for (c in 0 until 3) assertEquals("'$text' class $c", want.getDouble(c), got[c].toDouble(), 2e-4)
            val buckets = TypeClassifier.features(text).mapTo(HashSet()) { TypeClassifier.bucket(it) }.size
            assertEquals("'$text' feature buckets", f.getInt("features"), buckets)
        }
    }

    @Test fun readsTheThreeKinds() {
        assertEquals(VoiceItemType.TASK, classifier.guess("مهمه من الساعه 5:00 مساء للساعه 9:00 مساء").type)
        assertEquals(VoiceItemType.TASK, classifier.guess("عايز اخلص البيرول موديول ساعتين لحد يوم الأحد ومهم").type)
        assertEquals(VoiceItemType.ANCHOR, classifier.guess("الجيم من 6 ل 7 بالليل كل يوم").type)
        assertEquals(VoiceItemType.ANCHOR, classifier.guess("I work from 9 am to 5 pm on weekdays").type)
        assertEquals(VoiceItemType.LESSON, classifier.guess("كورس الكوتلن الدرس التالت 45 دقيقه").type)
        assertEquals(VoiceItemType.LESSON, classifier.guess("Kotlin course lesson 3 45 minutes").type)
    }

    /** Regression gate: the shipped classifier must stay >= 95% on real sentences it never trained on. */
    @Test fun keepsItsAccuracyOnRealSentences() {
        val names = mapOf("task" to VoiceItemType.TASK, "fixed" to VoiceItemType.ANCHOR, "lesson" to VoiceItemType.LESSON)
        val rows = File("../ml/data/test_real.jsonl").readLines().filter { it.isNotBlank() }.map { org.json.JSONObject(it) }
        val misses = rows.filter { classifier.guess(it.getString("text")).type != names.getValue(it.getString("type")) }.map { it.getString("text") }
        val accuracy = 1.0 - misses.size.toDouble() / rows.size
        assertTrue("accuracy $accuracy on ${rows.size} real sentences; misses: $misses", accuracy >= 0.95)
        // When it says it is sure, it must be right: that is what lets it skip the bigger model.
        val sureMisses = rows.filter {
            val g = classifier.guess(it.getString("text"))
            g.confidence >= TypeClassifier.SURE && g.type != names.getValue(it.getString("type"))
        }
        assertTrue("sure but wrong: ${sureMisses.map { it.getString("text") }}", sureMisses.isEmpty())
    }

    @Test fun emptyOrOddInputIsSafe() {
        val p = classifier.probabilities("")
        assertEquals(1.0, p.sum().toDouble(), 1e-5)
        assertTrue(classifier.guess("!!! ؟؟").confidence in 0f..1f)
    }
}

package com.abdelrahmanashraf.horizonplan.data.ai

import android.content.Context
import com.abdelrahmanashraf.horizonplan.domain.voice.TypeClassifier
import com.abdelrahmanashraf.horizonplan.domain.voice.TypeGuesser
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** The tiny classifier that ships in assets/models/type_classifier.bin (trained by ml/type_classifier.py). */
@Singleton
class AssetTypeGuesser @Inject constructor(@ApplicationContext private val context: Context) : TypeGuesser {
    private val classifier: TypeClassifier? by lazy {
        runCatching { TypeClassifier(context.assets.open("models/type_classifier.bin").use { it.readBytes() }) }.getOrNull()
    }

    override fun guess(text: String): TypeClassifier.Guess? = classifier?.let { c -> runCatching { c.guess(text) }.getOrNull() }
}

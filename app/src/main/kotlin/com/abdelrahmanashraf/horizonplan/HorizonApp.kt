package com.abdelrahmanashraf.horizonplan

import android.app.Application
import com.abdelrahmanashraf.horizonplan.data.ai.LocalModelStore
import com.abdelrahmanashraf.horizonplan.data.background.PlanCheckWorker
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class HorizonApp : Application() {
    @Inject lateinit var models: LocalModelStore

    override fun onCreate() {
        super.onCreate()
        // The AI model ships inside the app: unpack it once in the background.
        runCatching { models.prepare() }
        // Offline background check: missed work, calendar clashes, deadline risk, widget refresh.
        runCatching { PlanCheckWorker.schedule(this) }
    }
}

package com.abdelrahmanashraf.horizonplan

import android.app.Application
import com.abdelrahmanashraf.horizonplan.data.background.PlanCheckWorker
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class HorizonApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Offline background check: missed work, calendar clashes, deadline risk, widget refresh.
        runCatching { PlanCheckWorker.schedule(this) }
    }
}

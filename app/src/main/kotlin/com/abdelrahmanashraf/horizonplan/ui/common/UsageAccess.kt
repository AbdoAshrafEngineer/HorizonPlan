package com.abdelrahmanashraf.horizonplan.ui.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/** Opens the system "Usage access" page (straight to this app where the device supports it). */
fun openUsageAccessSettings(context: Context) {
    val direct = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${context.packageName}"))
    val list = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
    for (intent in listOf(direct, list, Intent(Settings.ACTION_SETTINGS))) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: ActivityNotFoundException) {
            // try the next, more generic page
        } catch (_: SecurityException) {
        }
    }
}

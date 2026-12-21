package com.abdelrahmanashraf.horizonplan

import android.os.Bundle
import android.util.Log
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.abdelrahmanashraf.horizonplan.data.AppInitializer
import com.abdelrahmanashraf.horizonplan.ui.navigation.HorizonNavHost
import com.abdelrahmanashraf.horizonplan.ui.theme.HorizonTheme
import dagger.hilt.android.AndroidEntryPoint
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

/**
 * Single activity. AppCompatActivity (not ComponentActivity) so per-app language changes via
 * AppCompatDelegate also work below Android 13.
 */
@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    @Inject lateinit var initializer: AppInitializer
    @Inject lateinit var settingsRepository: com.abdelrahmanashraf.horizonplan.domain.repository.SettingsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Seed on first run and roll the plan forward whenever the app returns to the foreground.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Again when midnight passes with the app open: yesterday closes and today gets its plan.
                while (true) {
                    val day = java.time.LocalDate.now()
                    try {
                        initializer.onAppStart()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Startup planning failed", e)
                    }
                    while (java.time.LocalDate.now() == day) kotlinx.coroutines.delay(30_000)
                }
            }
        }

        // Built once, outside composition (re-creating flow operators on recomposition leaks work).
        val themeModeFlow = settingsRepository.settings.map { it.themeMode }.distinctUntilChanged()
        setContent {
            val themeMode by themeModeFlow
                .collectAsState(initial = com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode.SYSTEM)
            val dark = when (themeMode) {
                com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode.LIGHT -> false
                com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode.DARK -> true
                com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
            }
            androidx.compose.runtime.LaunchedEffect(dark) {
                val style = if (dark) androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                else androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            HorizonTheme(darkTheme = dark) {
                HorizonNavHost()
            }
        }
    }

    private companion object {
        const val TAG = "HorizonPlan"
    }

    override fun onStop() {
        super.onStop()
        // Whatever changed in the app shows on the home-screen widget right away.
        com.abdelrahmanashraf.horizonplan.ui.widget.TodayWidget.refreshAsync(this)
    }

}

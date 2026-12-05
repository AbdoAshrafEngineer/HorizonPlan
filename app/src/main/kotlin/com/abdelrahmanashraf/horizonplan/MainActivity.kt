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

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Seed on first run and roll the plan forward whenever the app returns to the foreground.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    initializer.onAppStart()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Startup planning failed", e)
                }
            }
        }

        setContent {
            HorizonTheme {
                HorizonNavHost()
            }
        }
    }

    private companion object {
        const val TAG = "HorizonPlan"
    }
}

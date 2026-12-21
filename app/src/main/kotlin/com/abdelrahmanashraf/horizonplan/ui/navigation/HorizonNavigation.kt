@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.abdelrahmanashraf.horizonplan.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.CalendarViewWeek
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.ui.backlog.BacklogRoute
import com.abdelrahmanashraf.horizonplan.ui.insights.InsightsRoute
import com.abdelrahmanashraf.horizonplan.ui.settings.SettingsRoute
import com.abdelrahmanashraf.horizonplan.ui.today.TodayRoute
import com.abdelrahmanashraf.horizonplan.ui.week.WeekRoute
import kotlin.reflect.KClass
import kotlinx.serialization.Serializable

@Serializable data object TodayDestination
@Serializable data object WeekDestination
@Serializable data object BacklogDestination
@Serializable data object InsightsDestination
@Serializable data object SettingsDestination

private enum class TopLevel(
    val route: Any,
    val routeClass: KClass<*>,
    @param:StringRes val label: Int,
    val icon: ImageVector,
) {
    TODAY(TodayDestination, TodayDestination::class, R.string.nav_today, Icons.Outlined.Today),
    WEEK(WeekDestination, WeekDestination::class, R.string.nav_week, Icons.Outlined.CalendarViewWeek),
    BACKLOG(BacklogDestination, BacklogDestination::class, R.string.nav_backlog, Icons.Outlined.Checklist),
    INSIGHTS(InsightsDestination, InsightsDestination::class, R.string.nav_insights, Icons.Outlined.Insights),
    SETTINGS(SettingsDestination, SettingsDestination::class, R.string.nav_settings, Icons.Outlined.Tune),
}

/** Single-activity shell: adaptive bottom bar / rail / drawer + type-safe Navigation Compose graph. */
@Composable
fun HorizonNavHost(welcomeViewModel: WelcomeViewModel = hiltViewModel()) {
    val showWelcome by welcomeViewModel.showWelcome.collectAsStateWithLifecycle()
    if (showWelcome == true) com.abdelrahmanashraf.horizonplan.ui.voice.SetupGuide(onFinish = welcomeViewModel::dismiss)
    com.abdelrahmanashraf.horizonplan.ui.voice.VoiceSheetHost()
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val current = backStack?.destination

    NavigationSuiteScaffold(
        navigationSuiteItems = {
            TopLevel.entries.forEach { dest ->
                item(
                    modifier = androidx.compose.ui.Modifier.testTag("nav_${dest.name.lowercase()}"),
                    selected = current?.hierarchy?.any { it.hasRoute(dest.routeClass) } == true,
                    onClick = {
                        navController.navigate(dest.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    icon = { Icon(dest.icon, contentDescription = null) },
                    label = { com.abdelrahmanashraf.horizonplan.ui.common.FitText(stringResource(dest.label), style = androidx.compose.material3.MaterialTheme.typography.labelMedium, minSize = 7.sp) },
                )
            }
        },
    ) {
        // The mic lives in its own bar above the navigation: always visible, never on top of content.
        // Tablets / landscape: keep content at a readable width, centred.
        androidx.compose.foundation.layout.Box(
            androidx.compose.ui.Modifier.fillMaxSize(),
            contentAlignment = androidx.compose.ui.Alignment.TopCenter,
        ) {
        androidx.compose.foundation.layout.Column(
            androidx.compose.ui.Modifier.widthIn(max = MaxContentWidth).fillMaxHeight(),
        ) {
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.weight(1f)) {
        NavHost(navController = navController, startDestination = TodayDestination) {
            composable<TodayDestination> {
                TodayRoute(onOpenInsights = {
                    navController.navigate(InsightsDestination) {
                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                })
            }
            composable<WeekDestination> {
                WeekRoute(onOpenDay = { day ->
                    com.abdelrahmanashraf.horizonplan.ui.today.DayRequest.day = day
                    navController.navigate(TodayDestination) {
                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                })
            }
            composable<BacklogDestination> { BacklogRoute() }
            composable<InsightsDestination> { InsightsRoute() }
            composable<SettingsDestination> { SettingsRoute() }
        }
        }
        com.abdelrahmanashraf.horizonplan.ui.voice.VoiceBar()
        }
        }
    }
}

/** Widest a screen's content gets; beyond this lines get too long to scan. */
internal val MaxContentWidth = 960.dp

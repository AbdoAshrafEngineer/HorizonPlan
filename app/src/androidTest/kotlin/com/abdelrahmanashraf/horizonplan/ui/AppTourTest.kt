package com.abdelrahmanashraf.horizonplan.ui

import android.graphics.Bitmap
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.core.os.LocaleListCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.abdelrahmanashraf.horizonplan.MainActivity
import com.abdelrahmanashraf.horizonplan.data.background.BackgroundEntryPoint
import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import com.abdelrahmanashraf.horizonplan.domain.model.AppLanguage
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.LearningGoal
import com.abdelrahmanashraf.horizonplan.domain.model.LearningModule
import com.abdelrahmanashraf.horizonplan.domain.model.Task
import com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode
import com.abdelrahmanashraf.horizonplan.domain.prayer.Cities
import com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerSettings
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Opens the real app with real data and walks through every page in English and Arabic, saving screenshots. */
@RunWith(AndroidJUnit4::class)
class AppTourTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = EntryPointAccessors.fromApplication(instrumentation.targetContext.applicationContext, BackgroundEntryPoint::class.java)

    private fun settle() {
        compose.waitForIdle()
        Thread.sleep(700)
        compose.waitForIdle()
    }

    private fun shot(name: String) {
        settle()
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        val dir = File(instrumentation.targetContext.getExternalFilesDir(null), "screens").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tap(tag: String) {
        compose.onAllNodesWithTag(tag).onFirst().performClick()
        settle()
    }

    private fun back() {
        instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        settle()
    }

    private fun fontScale(scale: String) {
        instrumentation.uiAutomation.executeShellCommand("settings put system font_scale $scale").close()
        Thread.sleep(1500)
        settle()
    }

    private suspend fun seed(ar: Boolean) {
        app.tasks().observeTasks().first().forEach { app.tasks().delete(it.id) }
        app.learning().observeGoals().first().forEach { app.learning().delete(it.id) }
        app.anchors().observeAnchors().first().forEach { app.anchors().delete(it.id) }
        val today = app.time().today()
        fun t(en: String, arabic: String, minutes: Int, days: Long, priority: Int, category: Category, load: Int) =
            Task(title = if (ar) arabic else en, durationMinutes = minutes, deadlineEpochDay = today.plusDays(days).toEpochDay(), priority = priority, cognitiveLoad = load, category = category)
        app.anchors().save(Anchor(title = if (ar) "نوم" else "Sleep", kind = AnchorKind.SLEEP, startMinute = 0, endMinute = 6 * 60))
        app.anchors().save(Anchor(title = if (ar) "طبيب الأسنان" else "Dentist", kind = AnchorKind.OTHER, startMinute = 13 * 60, endMinute = 14 * 60, specificEpochDay = today.plusDays(1).toEpochDay()))
        val ids = listOf(
            t("Payroll module: salary rules and tests", "وحدة الرواتب: قواعد الراتب والاختبارات", 180, 3, 5, Category.CODE, 3),
            t("Reply to client emails", "الرد على رسائل العملاء", 30, 0, 3, Category.ADMIN, 1),
            t("Write project proposal", "كتابة عرض المشروع", 60, 1, 4, Category.WRITING, 2),
            t("Buy groceries", "شراء البقالة", 45, 2, 2, Category.ERRAND, 1),
            t("ZATCA invoice review", "مراجعة فواتير هيئة الزكاة", 60, 4, 4, Category.STUDY, 2),
        ).map { app.tasks().save(it) }
        app.learning().save(
            LearningGoal(
                skillName = if (ar) "أودو ٢٠" else "Odoo 20", weeklyTargetMinutes = 180, preferredSessionMinutes = 45,
                modules = listOf(LearningModule(title = if (ar) "الأساسيات" else "Basics", orderIndex = 0, totalMinutes = 120), LearningModule(title = if (ar) "التقارير" else "Reports", orderIndex = 1, totalMinutes = 180)),
            ),
        )
        app.settings().setPrayer(PrayerSettings(enabled = true, location = Cities.byId("cairo")?.toLocation()))
        app.schedule().planWeek()
        app.schedule().completeTask(ids[2], 75)
        app.schedule().logWork(today.minusDays(1), 10 * 60, 90, null, if (ar) "اجتماع التخطيط" else "Planning session", Category.ADMIN)
        app.schedule().logWork(today.minusDays(2), 11 * 60, 60, null, if (ar) "قراءة" else "Reading", Category.STUDY)
    }

    private fun walk(p: String) {
        tap("nav_today"); shot("${p}_01_today")
        val planned = runBlocking { app.schedule().observeDay(app.time().today()).first() }.firstOrNull { it.status == com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus.PLANNED && it.taskId != null }
        if (planned != null && compose.onAllNodesWithTag("block_${planned.id}").fetchSemanticsNodes().isNotEmpty()) {
            tap("block_${planned.id}"); shot("${p}_02_block"); back()
        }
        tap("log_work"); shot("${p}_03_log_work"); back()
        tap("nav_week"); shot("${p}_04_week")
        tap("nav_backlog"); shot("${p}_05_tasks")
        tap("add_item"); shot("${p}_06_task_editor"); back()
        tap("tab_learning"); shot("${p}_06b_learning")
        tap("voice_type")
        compose.onNodeWithTag("voice_type_field").performTextInput(if (p == "ar") "اجتماع مع العميل غدا من 3 الى 4" else "Finish the payroll module 2 hours by Sunday, important")
        shot("${p}_06c_type")
        tap("voice_type_send"); Thread.sleep(800); shot("${p}_06d_review")
        tap("voice_save"); Thread.sleep(2500); shot("${p}_06e_added"); tap("voice_undo"); Thread.sleep(1500)
        tap("nav_insights"); shot("${p}_07_insights")
        compose.onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipeUp() }
        shot("${p}_08_insights_more")
        tap("nav_settings")
        repeat(5) { i ->
            shot("${p}_1${i}_settings")
            compose.onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipeUp() }
        }
        tap("nav_today")
    }

    @Test fun tour() {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            runBlocking { app.settings().restartOnboarding() }
            shot("en_00_guide")
            for (lang in listOf(AppLanguage.ENGLISH, AppLanguage.ARABIC)) {
                runBlocking {
                    app.settings().markOnboarded()
                    app.settings().setThemeMode(if (lang == AppLanguage.ARABIC) ThemeMode.DARK else ThemeMode.LIGHT)
                    seed(lang == AppLanguage.ARABIC)
                }
                instrumentation.runOnMainSync { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(lang.tag)) }
                Thread.sleep(2500)
                walk(lang.tag)
            }
            instrumentation.runOnMainSync { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en")) }
            Thread.sleep(2000)
            fontScale("1.5")
            tap("nav_today"); shot("big_today")
            tap("nav_week"); shot("big_week")
            tap("nav_backlog"); shot("big_tasks")
        } finally {
            fontScale("1.0")
            scenario.close()
        }
    }
}

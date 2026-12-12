package com.abdelrahmanashraf.horizonplan.ui

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import com.abdelrahmanashraf.horizonplan.ui.theme.HorizonTheme
import com.abdelrahmanashraf.horizonplan.ui.today.TimelineAnchor
import com.abdelrahmanashraf.horizonplan.ui.today.TodayActions
import com.abdelrahmanashraf.horizonplan.ui.today.TodayPhone
import com.abdelrahmanashraf.horizonplan.ui.today.TodayScreen
import com.abdelrahmanashraf.horizonplan.ui.today.TodayUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

/** Renders the Today page with a realistic day and saves PNGs (pulled by CI for a visual check). */
@RunWith(AndroidJUnit4::class)
class TodayScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val day = LocalDate.of(2026, 12, 13)
    private fun b(id: Long, start: Int, dur: Int, title: String, cat: Category, status: BlockStatus = BlockStatus.PLANNED, pinned: Boolean = false, type: BlockType = BlockType.TASK) =
        ScheduledBlock(id = id, epochDay = day.toEpochDay(), startMinute = start, durationMinutes = dur, type = type, title = title, category = cat, cognitiveLoad = 3, priority = 3, itemKey = "T$id#0", status = status, isPinned = pinned)

    private val blocks = listOf(
        b(1, 8 * 60, 60, "Write project proposal", Category.WRITING, BlockStatus.DONE).copy(actualMinutes = 70),
        b(2, 9 * 60 + 15, 30, "Reply to client emails", Category.ADMIN, BlockStatus.MISSED),
        b(3, 10 * 60, 90, "Payroll module: salary rules and tests", Category.CODE),
        b(4, 11 * 60 + 30, 15, "Break", Category.ADMIN, type = BlockType.BREAK),
        b(5, 13 * 60 + 30, 45, "Odoo 19 course: lesson 4", Category.LEARNING, type = BlockType.LEARNING),
        b(6, 16 * 60, 60, "ZATCA invoice review", Category.STUDY, pinned = true),
        b(7, 17 * 60, 20, "Buy groceries", Category.ERRAND),
    )
    private val anchors = listOf(
        TimelineAnchor("Dhuhr", AnchorKind.PRAYER, 12 * 60, 12 * 60 + 20),
        TimelineAnchor("Team meeting", AnchorKind.MEETING, 14 * 60 + 30, 15 * 60 + 30),
        TimelineAnchor("Asr", AnchorKind.PRAYER, 15 * 60 + 30, 15 * 60 + 45),
    )

    private fun shot(name: String, dark: Boolean, date: LocalDate = day) {
        compose.setContent {
            HorizonTheme(darkTheme = dark, dynamicColor = false) {
                TodayScreen(
                    state = TodayUiState(
                        date = date, today = day, nowMinute = 10 * 60 + 40, blocks = blocks.map { it.copy(epochDay = date.toEpochDay()) }, anchors = anchors,
                        phone = TodayPhone(hasAccess = true, minutes = 95, goalMinutes = 120),
                    ),
                    actions = TodayActions(),
                )
            }
        }
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "screens").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun todayLight() = shot("today_light", dark = false)
    @Test fun todayDark() = shot("today_dark", dark = true)
    @Test fun pastDay() = shot("past_day", dark = false, date = day.minusDays(2))
}

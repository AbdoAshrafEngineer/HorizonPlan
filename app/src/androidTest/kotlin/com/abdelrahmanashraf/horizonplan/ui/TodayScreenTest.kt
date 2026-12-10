package com.abdelrahmanashraf.horizonplan.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import com.abdelrahmanashraf.horizonplan.ui.theme.HorizonTheme
import com.abdelrahmanashraf.horizonplan.ui.today.TodayActions
import com.abdelrahmanashraf.horizonplan.ui.today.TodayScreen
import com.abdelrahmanashraf.horizonplan.ui.today.TodayUiState
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TodayScreenTest {
    @get:Rule val compose = createComposeRule()

    private val block = ScheduledBlock(
        id = 42, epochDay = LocalDate.of(2026, 12, 6).toEpochDay(), startMinute = 9 * 60, durationMinutes = 60,
        type = BlockType.TASK, title = "Write proposal", category = Category.WRITING, cognitiveLoad = 3, priority = 4,
        itemKey = "T1#0", taskId = 1,
    )

    @Test
    fun showsBlocksAndOpensActionsOnTap() {
        var clicked: ScheduledBlock? = null
        var reoptimized = false
        compose.setContent {
            HorizonTheme(dynamicColor = false) {
                TodayScreen(
                    state = TodayUiState(date = LocalDate.of(2026, 12, 6), nowMinute = 8 * 60, blocks = listOf(block)),
                    actions = TodayActions(onBlockClick = { clicked = it }, onReoptimize = { reoptimized = true }),
                )
            }
        }
        compose.onNodeWithTag("focus_card").assertIsDisplayed()
        // The timeline scrolls; on small screens the block can start below the fold.
        compose.onNodeWithTag("block_42").performScrollTo().assertIsDisplayed()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertEquals(42L, clicked?.id)
        compose.onNodeWithTag("reoptimize").performClick()
        assertTrue(reoptimized)
    }

    @Test
    fun selectedBlockShowsMarkDone() {
        var completed = false
        compose.setContent {
            HorizonTheme(dynamicColor = false) {
                TodayScreen(
                    state = TodayUiState(date = LocalDate.of(2026, 12, 6), nowMinute = 8 * 60, blocks = listOf(block), selectedBlock = block),
                    actions = TodayActions(onComplete = { completed = true }),
                )
            }
        }
        compose.onNodeWithTag("mark_done").performClick()
        assertTrue(completed)
    }

    /** A block the app marked missed (time passed / phone in use) can still be completed. */
    @Test
    fun missedBlockCanStillBeMarkedDone() {
        var completed: ScheduledBlock? = null
        val missed = block.copy(status = com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus.MISSED)
        compose.setContent {
            HorizonTheme(dynamicColor = false) {
                TodayScreen(
                    state = TodayUiState(date = LocalDate.of(2026, 12, 6), nowMinute = 20 * 60, blocks = listOf(missed), selectedBlock = missed),
                    actions = TodayActions(onComplete = { completed = it }),
                )
            }
        }
        compose.onNodeWithTag("mark_done").performClick()
        assertTrue(completed?.id == missed.id)
    }

    @Test
    fun howLongDialogSendsThePrefilledRealTime() {
        var said: Int? = null
        compose.setContent {
            HorizonTheme(dynamicColor = false) {
                com.abdelrahmanashraf.horizonplan.ui.today.HowLongDialog(block = block, initialMinutes = 210, onDismiss = {}, onConfirm = { said = it })
            }
        }
        compose.onNodeWithTag("how_long_done").performClick()
        assertTrue(said == 210)
    }
}

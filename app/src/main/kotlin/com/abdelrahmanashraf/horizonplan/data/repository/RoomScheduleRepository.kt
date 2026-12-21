package com.abdelrahmanashraf.horizonplan.data.repository

import androidx.room.withTransaction
import com.abdelrahmanashraf.horizonplan.data.local.AnchorDao
import com.abdelrahmanashraf.horizonplan.data.local.HorizonDatabase
import com.abdelrahmanashraf.horizonplan.data.local.LearningDao
import com.abdelrahmanashraf.horizonplan.data.local.ScheduleDao
import com.abdelrahmanashraf.horizonplan.data.local.ScheduledBlockEntity
import com.abdelrahmanashraf.horizonplan.data.local.TaskDao
import com.abdelrahmanashraf.horizonplan.data.local.toDomain
import com.abdelrahmanashraf.horizonplan.data.local.toEntity
import com.abdelrahmanashraf.horizonplan.di.DefaultDispatcher
import com.abdelrahmanashraf.horizonplan.di.IoDispatcher
import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.PlanDiagnostics
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import com.abdelrahmanashraf.horizonplan.domain.planning.HORIZON_DAYS
import com.abdelrahmanashraf.horizonplan.domain.planning.HorizonSnapshot
import com.abdelrahmanashraf.horizonplan.domain.planning.MINUTES_PER_DAY
import com.abdelrahmanashraf.horizonplan.domain.planning.PlanItemFactory
import com.abdelrahmanashraf.horizonplan.domain.planning.PlanOutcome
import com.abdelrahmanashraf.horizonplan.domain.planning.PlanningCoordinator
import com.abdelrahmanashraf.horizonplan.domain.planning.QuickOption
import com.abdelrahmanashraf.horizonplan.domain.planning.SplitRules
import com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerAnchors
import com.abdelrahmanashraf.horizonplan.domain.repository.MoveResult
import com.abdelrahmanashraf.horizonplan.domain.repository.ScheduleRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.SettingsRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TimeProvider
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Single source of truth for the schedule. Reads a consistent snapshot on the IO dispatcher,
 * runs the native optimiser on Dispatchers.Default, and writes the outcome back in one
 * Room transaction. A mutex serialises planning so concurrent taps cannot interleave.
 */
@Singleton
class RoomScheduleRepository @Inject constructor(
    private val db: HorizonDatabase,
    private val scheduleDao: ScheduleDao,
    private val taskDao: TaskDao,
    private val learningDao: LearningDao,
    private val anchorDao: AnchorDao,
    private val settingsRepository: SettingsRepository,
    private val coordinator: PlanningCoordinator,
    private val calendar: com.abdelrahmanashraf.horizonplan.data.calendar.CalendarAnchorSource,
    private val time: TimeProvider,
    @param:IoDispatcher private val io: CoroutineDispatcher,
    @param:DefaultDispatcher private val default: CoroutineDispatcher,
) : ScheduleRepository {

    private val planningMutex: Mutex get() = db.planLock

    override fun observeDay(day: LocalDate): Flow<List<ScheduledBlock>> =
        scheduleDao.observeDay(day.toEpochDay()).map { list -> list.map { it.toDomain() } }

    override fun observeRange(from: LocalDate, toInclusive: LocalDate): Flow<List<ScheduledBlock>> =
        scheduleDao.observeRange(from.toEpochDay(), toInclusive.toEpochDay()).map { list -> list.map { it.toDomain() } }

    override fun observeLastPlan(): Flow<PlanDiagnostics?> = scheduleDao.observePlanRun().map { it?.toDomain() }

    override suspend fun planWeek(): PlanDiagnostics = planningMutex.withLock { planWeekLocked() }

    override suspend fun reoptimizeDay(day: LocalDate): PlanDiagnostics = planningMutex.withLock {
        reoptimizeLocked(day)
    }

    override suspend fun completeBlock(blockId: Long, actualMinutes: Int?) {
        planningMutex.withLock { completeLocked(blockId, actualMinutes) }
    }

    override suspend fun paceByCategory(): Map<com.abdelrahmanashraf.horizonplan.domain.model.Category, Double> = withContext(io) {
        val today = time.today().toEpochDay()
        com.abdelrahmanashraf.horizonplan.domain.planning.ActualTime.paceByCategory(scheduleDao.getDoneWithActual(today - 30, today).map { it.toDomain() })
    }

    private suspend fun completeLocked(blockId: Long, givenActual: Int? = null) {
        // Finished before its planned end? It moves to when it was really done, freeing its slot (see EarlyFinish).
        var freedSlot = false
        withContext(io) {
            db.withTransaction {
                val block = scheduleDao.getById(blockId) ?: return@withTransaction
                if (block.status == BlockStatus.DONE) return@withTransaction
                // A missed block can be marked done too (the user did it anyway); its moved copy is trimmed below.
                val wasMissed = block.status == BlockStatus.MISSED
                val todayDay = time.today().toEpochDay()
                val now = time.nowMinute()
                val actual = givenActual?.coerceIn(1, 24 * 60)
                    ?: com.abdelrahmanashraf.horizonplan.domain.planning.ActualTime.of(block.toDomain(), todayDay, now)
                val dayDone = if (block.epochDay > todayDay) todayDay else block.epochDay
                val early = if (givenActual != null) {
                    com.abdelrahmanashraf.horizonplan.domain.planning.ActualTime.doneAhead(block.toDomain(), actual, todayDay, now)
                } else {
                    com.abdelrahmanashraf.horizonplan.domain.planning.EarlyFinish.moved(block.toDomain(), todayDay, now)
                }
                val doneBlock = early ?: com.abdelrahmanashraf.horizonplan.domain.planning.ActualTime.stretched(
                    block.toDomain().copy(status = BlockStatus.DONE), actual, todayDay, now,
                )
                // Finished early (time freed: later work moves up) or ran over (later work it covers moves on): re-plan.
                freedSlot = early != null || (block.epochDay == todayDay && doneBlock.endMinute != block.startMinute + block.durationMinutes)
                scheduleDao.update(doneBlock.toEntity().copy(actualMinutes = actual))
                when (block.type) {
                    BlockType.TASK -> block.taskId?.let { taskId ->
                        val task = taskDao.getById(taskId) ?: return@let
                        val remaining = (task.remainingMinutes - block.durationMinutes).coerceAtLeast(0)
                        val done = remaining == 0
                        taskDao.update(task.copy(remainingMinutes = remaining, isCompleted = done))
                        if (done) scheduleDao.deletePlannedForTask(taskId)
                        else trimPlanned(scheduleDao.getPlannedForTask(taskId), remaining)
                    }
                    BlockType.LEARNING -> {
                        block.moduleId?.let { moduleId ->
                            val module = learningDao.getModule(moduleId) ?: return@let
                            val completed = (module.completedMinutes + block.durationMinutes).coerceAtMost(module.totalMinutes)
                            learningDao.updateModule(module.copy(completedMinutes = completed))
                            if (completed >= module.totalMinutes) scheduleDao.deletePlannedForModule(moduleId)
                            else trimPlanned(scheduleDao.getPlannedForModule(moduleId), module.totalMinutes - completed)
                        }
                        block.goalId?.let { goalId ->
                            val goal = learningDao.getGoal(goalId) ?: return@let
                            val settings = settingsRepository.current()
                            val weekStart = PlanItemFactory.weekStart(time.today(), settings.weekStartDay).toEpochDay()
                            // Work from an earlier week, marked done now, belongs to that week's target.
                            if (dayDone < weekStart) return@let
                            val base = if (goal.weekStartEpochDay == weekStart) goal.completedMinutesThisWeek else 0
                            learningDao.updateGoal(
                                goal.copy(completedMinutesThisWeek = base + block.durationMinutes, weekStartEpochDay = weekStart),
                            )
                            if (wasMissed) {
                                // The missed session was re-planned this week; done now, so that copy is no longer needed.
                                val planned = scheduleDao.getPlannedForGoal(goalId, weekStart, weekStart + 6)
                                trimPlanned(planned, planned.sumOf { it.durationMinutes } - block.durationMinutes)
                            }
                        }
                    }
                    BlockType.BREAK -> Unit
                }
                Unit
            }
        }
        // The freed time is used at once: later work moves up into it, and a task added later can still take it.
        if (freedSlot) planWeekLocked()
    }

    override suspend fun moveToDay(blockId: Long, date: LocalDate): MoveResult = planningMutex.withLock {
        val today = time.today()
        val target = date.coerceIn(today, today.plusDays(HORIZON_DAYS - 1L))
        val moved = withContext(io) {
            db.withTransaction {
                val block = scheduleDao.getById(blockId) ?: return@withTransaction null
                if (block.status != BlockStatus.PLANNED || block.type == BlockType.BREAK || block.epochDay == target.toEpochDay()) return@withTransaction null
                scheduleDao.update(
                    block.copy(epochDay = target.toEpochDay(), startMinute = firstStart(block, target, today), isPinned = false),
                )
                clearTaskPin(block.taskId)
                block to extendDeadline(block.taskId, target)
            }
        } ?: return@withLock MoveResult(null, null)
        val (block, newDeadline) = moved
        reoptimizeLocked(target)
        val from = LocalDate.ofEpochDay(block.epochDay)
        if (from >= today) reoptimizeLocked(from)  // the freed time on the old day is used by its other work
        MoveResult(landedOn(block, block.itemKey, target), newDeadline)
    }

    override suspend fun splitBlock(blockId: Long, moveMinutes: Int, date: LocalDate): MoveResult = planningMutex.withLock {
        val today = time.today()
        val target = date.coerceIn(today, today.plusDays(HORIZON_DAYS - 1L))
        val now = time.nowMinute()
        val key = "~s${time.millis()}"
        val moved = withContext(io) {
            db.withTransaction {
                val block = scheduleDao.getById(blockId) ?: return@withTransaction null
                if (block.status != BlockStatus.PLANNED || block.type == BlockType.BREAK) return@withTransaction null
                val max = SplitRules.maxMove(block.toDomain(), today.toEpochDay(), now)
                if (max < SplitRules.MIN_PART) return@withTransaction null  // too short, or it ran on while the dialog was open
                val move = moveMinutes.coerceIn(SplitRules.MIN_PART, max)
                val keep = block.durationMinutes - move
                // Both parts are locked: otherwise the next plan would join them again. "Unlock time" frees them.
                scheduleDao.update(block.copy(durationMinutes = keep, isPinned = true))
                val part = block.copy(id = 0, durationMinutes = move, isPinned = false, itemKey = block.itemKey + key)
                scheduleDao.insert(
                    part.copy(
                        epochDay = target.toEpochDay(),
                        startMinute = if (target.toEpochDay() == block.epochDay) {
                            (block.startMinute + keep).coerceAtMost(MINUTES_PER_DAY - move)
                        } else {
                            firstStart(part, target, today)
                        },
                    ),
                )
                clearTaskPin(block.taskId)
                block to extendDeadline(block.taskId, target)
            }
        } ?: return@withLock MoveResult(null, null)
        val (block, newDeadline) = moved
        reoptimizeLocked(target)
        val from = LocalDate.ofEpochDay(block.epochDay)
        if (from != target && from >= today) reoptimizeLocked(from)
        withContext(io) { plannedByKey(block.itemKey + key).forEach { scheduleDao.update(it.copy(isPinned = true)) } }
        MoveResult(landedOn(block, block.itemKey + key, target), newDeadline)
    }

    /** Same time of day when it is still ahead; the day's re-plan then finds the best free time. */
    private fun firstStart(block: ScheduledBlockEntity, target: LocalDate, today: LocalDate): Int {
        val start = if (target == today) maxOf(block.startMinute, nextFive(time.nowMinute())) else block.startMinute
        return start.coerceAtMost(MINUTES_PER_DAY - block.durationMinutes)
    }

    private fun nextFive(minute: Int) = ((minute + 4) / 5) * 5

    /** The block was moved by hand, so a fixed time set in the task editor must not pull it back. */
    private suspend fun clearTaskPin(taskId: Long?) {
        val task = taskId?.let { taskDao.getById(it) } ?: return
        if (task.isPinned) taskDao.update(task.copy(isPinned = false, pinnedStartMinute = null, pinnedEpochDay = null))
    }

    /** Work placed after its task's deadline takes the deadline with it; returns the new one. */
    private suspend fun extendDeadline(taskId: Long?, target: LocalDate): LocalDate? {
        val task = taskId?.let { taskDao.getById(it) } ?: return null
        if (task.deadlineEpochDay >= target.toEpochDay()) return null
        taskDao.update(task.copy(deadlineEpochDay = target.toEpochDay()))
        return target
    }

    private suspend fun plannedByKey(key: String): List<ScheduledBlockEntity> {
        val today = time.today().toEpochDay()
        return scheduleDao.getRange(today, today + HORIZON_DAYS - 1).filter { it.status == BlockStatus.PLANNED && it.itemKey == key }
    }

    /** The day the moved work really got: a full day passes it on, and then the user must hear the real day. */
    private suspend fun landedOn(block: ScheduledBlockEntity, key: String, target: LocalDate): LocalDate? {
        fun List<ScheduledBlockEntity>.day() =
            (firstOrNull { it.epochDay == target.toEpochDay() } ?: minByOrNull { it.epochDay })?.let { LocalDate.ofEpochDay(it.epochDay) }
        withContext(io) { plannedByKey(key) }.day()?.let { return it }
        // No gap before its deadline that week: let the planner place it anywhere it can.
        planWeekLocked()
        val today = time.today().toEpochDay()
        return withContext(io) { scheduleDao.getRange(today, today + HORIZON_DAYS - 1) }
            .filter { it.status == BlockStatus.PLANNED && (if (block.taskId != null) it.taskId == block.taskId else it.moduleId == block.moduleId) }
            .day()
    }

    override suspend fun completeTask(taskId: Long, actualMinutes: Int) {
        planningMutex.withLock {
            withContext(io) {
                db.withTransaction {
                    val task = taskDao.getById(taskId) ?: return@withTransaction
                    if (task.isCompleted) return@withTransaction
                    val now = time.nowMinute()
                    val actual = actualMinutes.coerceIn(1, MINUTES_PER_DAY)
                    val start = (now - actual).coerceAtLeast(0)
                    scheduleDao.deletePlannedForTask(taskId)
                    scheduleDao.insert(
                        ScheduledBlockEntity(
                            epochDay = time.today().toEpochDay(), startMinute = start, durationMinutes = (now - start).coerceAtLeast(1),
                            type = BlockType.TASK, title = task.title, category = task.category, cognitiveLoad = task.cognitiveLoad,
                            priority = task.priority, status = BlockStatus.DONE, isPinned = false, itemKey = "DONE${time.millis()}",
                            taskId = taskId, goalId = null, moduleId = null, actualMinutes = actual,
                            plannedMinutes = task.remainingMinutes.coerceAtLeast(1),
                        ),
                    )
                    taskDao.update(task.copy(remainingMinutes = 0, isCompleted = true))
                }
            }
            planWeekLocked()
        }
    }

    override suspend fun freeMinutesToday(): Int {
        val s = snapshot()
        val busy = com.abdelrahmanashraf.horizonplan.domain.planning.AnchorExpander.blockedRanges(s.anchors, s.today) +
            s.blocks.filter { it.epochDay == s.today.toEpochDay() && it.status != BlockStatus.MISSED }
                .map { com.abdelrahmanashraf.horizonplan.domain.engine.MinuteRange(it.startMinute, it.endMinute) }
        return com.abdelrahmanashraf.horizonplan.domain.voice.VoiceCapturePlanner.freeMinutes(busy, s.nowMinute)
    }

    override suspend fun undoDone(blockId: Long) {
        planningMutex.withLock {
            val changed = withContext(io) {
                db.withTransaction {
                    val block = scheduleDao.getById(blockId) ?: return@withTransaction false
                    if (block.status != BlockStatus.DONE) return@withTransaction false
                    giveBackWork(block)
                    val planned = block.plannedMinutes ?: block.durationMinutes
                    val today = time.today().toEpochDay()
                    val passed = block.epochDay < today || (block.epochDay == today && block.startMinute + planned <= time.nowMinute())
                    scheduleDao.update(
                        block.copy(
                            status = if (passed) BlockStatus.MISSED else BlockStatus.PLANNED,
                            durationMinutes = planned.coerceAtMost(MINUTES_PER_DAY - block.startMinute),
                            actualMinutes = null, plannedMinutes = null,
                        ),
                    )
                    true
                }
            }
            if (changed) planWeekLocked()
        }
    }

    override suspend fun deleteBlock(blockId: Long) {
        planningMutex.withLock {
            val replan = withContext(io) {
                db.withTransaction {
                    val block = scheduleDao.getById(blockId) ?: return@withTransaction false
                    if (block.status == BlockStatus.DONE) giveBackWork(block)
                    scheduleDao.deleteByIds(listOf(blockId))
                    block.status != BlockStatus.MISSED
                }
            }
            if (replan) planWeekLocked()
        }
    }

    override suspend fun editDone(blockId: Long, startMinute: Int, actualMinutes: Int) {
        planningMutex.withLock {
            val today = time.today().toEpochDay()
            val now = time.nowMinute()
            val onToday = withContext(io) {
                val block = scheduleDao.getById(blockId) ?: return@withContext false
                if (block.status != BlockStatus.DONE) return@withContext false
                val actual = actualMinutes.coerceIn(1, MINUTES_PER_DAY)
                var start = startMinute.coerceIn(0, MINUTES_PER_DAY - 1)
                if (block.epochDay == today && start + actual > now) start = (now - actual).coerceAtLeast(0)
                scheduleDao.update(
                    block.copy(
                        startMinute = start,
                        durationMinutes = actual.coerceAtMost((if (block.epochDay == today) now else MINUTES_PER_DAY) - start).coerceAtLeast(1),
                        actualMinutes = actual,
                        plannedMinutes = block.plannedMinutes ?: block.durationMinutes,
                    ),
                )
                block.epochDay >= today
            }
            if (onToday) planWeekLocked()
        }
    }

    override suspend fun logWork(
        date: LocalDate, startMinute: Int, minutes: Int, taskId: Long?, title: String,
        category: com.abdelrahmanashraf.horizonplan.domain.model.Category,
    ) {
        planningMutex.withLock {
            val day = date.toEpochDay()
            val mins = minutes.coerceIn(5, MINUTES_PER_DAY)
            // Work already done cannot end later than now.
            val latest = if (date == time.today()) (time.nowMinute() - mins).coerceAtLeast(0) else MINUTES_PER_DAY - mins
            val start = startMinute.coerceIn(0, latest)
            withContext(io) {
                db.withTransaction {
                    val existing = taskId?.let { taskDao.getById(it) }
                    val id = if (existing != null) {
                        val remaining = (existing.remainingMinutes - mins).coerceAtLeast(0)
                        taskDao.update(existing.copy(remainingMinutes = remaining, isCompleted = remaining == 0))
                        if (remaining == 0) scheduleDao.deletePlannedForTask(existing.id)
                        else trimPlanned(scheduleDao.getPlannedForTask(existing.id), remaining)
                        existing.id
                    } else {
                        taskDao.upsert(
                            com.abdelrahmanashraf.horizonplan.data.local.TaskEntity(
                                title = title.trim(), durationMinutes = mins, remainingMinutes = 0, deadlineEpochDay = day,
                                priority = 3, cognitiveLoad = 2, category = category, isCompleted = true, isPinned = false,
                                pinnedStartMinute = null, pinnedEpochDay = null, createdAtMillis = time.millis(),
                            ),
                        )
                    }
                    scheduleDao.insert(
                        ScheduledBlockEntity(
                            epochDay = day, startMinute = start, durationMinutes = mins, type = BlockType.TASK,
                            title = existing?.title ?: title.trim(), category = existing?.category ?: category,
                            cognitiveLoad = existing?.cognitiveLoad ?: 2, priority = existing?.priority ?: 3,
                            status = BlockStatus.DONE, isPinned = false, itemKey = "LOG${time.millis()}", taskId = id,
                            goalId = null, moduleId = null, actualMinutes = mins, plannedMinutes = mins,
                        ),
                    )
                }
            }
            if (day >= time.today().toEpochDay()) planWeekLocked()
        }
    }

    /** Caller is inside a transaction. A done block no longer counts: its minutes go back to the task, lesson or goal. */
    private suspend fun giveBackWork(block: com.abdelrahmanashraf.horizonplan.data.local.ScheduledBlockEntity) {
        val planned = block.plannedMinutes ?: block.durationMinutes
        when (block.type) {
            BlockType.TASK -> block.taskId?.let { taskDao.getById(it) }?.let { task ->
                taskDao.update(
                    task.copy(remainingMinutes = (task.remainingMinutes + planned).coerceAtMost(task.durationMinutes), isCompleted = false),
                )
            }
            BlockType.LEARNING -> {
                block.moduleId?.let { learningDao.getModule(it) }?.let { m ->
                    learningDao.updateModule(m.copy(completedMinutes = (m.completedMinutes - planned).coerceAtLeast(0)))
                }
                block.goalId?.let { learningDao.getGoal(it) }?.let { g ->
                    val weekStart = PlanItemFactory.weekStart(time.today(), settingsRepository.current().weekStartDay).toEpochDay()
                    if (g.weekStartEpochDay == weekStart && block.epochDay >= weekStart) {
                        learningDao.updateGoal(g.copy(completedMinutesThisWeek = (g.completedMinutesThisWeek - planned).coerceAtLeast(0)))
                    }
                }
            }
            BlockType.BREAK -> Unit
        }
    }

    /** Caller is inside a transaction. Removes planned minutes beyond what is left, latest blocks first. */
    private suspend fun trimPlanned(planned: List<com.abdelrahmanashraf.horizonplan.data.local.ScheduledBlockEntity>, remainingMinutes: Int) {
        val result = com.abdelrahmanashraf.horizonplan.domain.planning.PlanTrim.trim(planned.map { it.toDomain() }, remainingMinutes)
        if (result.delete.isNotEmpty()) scheduleDao.deleteByIds(result.delete)
        result.shorten.forEach { scheduleDao.update(it.toEntity()) }
    }

    override suspend fun setPinned(blockId: Long, pinned: Boolean) {
        planningMutex.withLock {
            val block = withContext(io) { scheduleDao.getById(blockId) } ?: return
            withContext(io) {
                scheduleDao.update(block.copy(isPinned = pinned))
                if (!pinned) clearTaskPin(block.taskId)
            }
            if (pinned) reoptimizeLocked(LocalDate.ofEpochDay(block.epochDay))
        }
    }

    override suspend fun shiftBlock(blockId: Long, newStartMinute: Int) {
        planningMutex.withLock {
            val block = withContext(io) { scheduleDao.getById(blockId) } ?: return
            var start = newStartMinute.coerceIn(0, MINUTES_PER_DAY - block.durationMinutes)
            // A time that is already over would turn it into missed work at once: start it now instead.
            val now = time.nowMinute()
            if (block.epochDay == time.today().toEpochDay() && start + block.durationMinutes <= now) {
                start = nextFive(now).coerceAtMost(MINUTES_PER_DAY - block.durationMinutes)
            }
            withContext(io) { scheduleDao.update(block.copy(startMinute = start, isPinned = true)) }
            reoptimizeLocked(LocalDate.ofEpochDay(block.epochDay))
        }
    }

    override suspend fun quickOptions(windowMinutes: Int): List<QuickOption> {
        val snapshot = snapshot()
        return withContext(default) { coordinator.quickOptions(snapshot, windowMinutes) }
    }

    override suspend fun applyQuickOption(option: QuickOption) {
        planningMutex.withLock {
            val today = time.today()
            val start = (((time.nowMinute() + 4) / 5) * 5).coerceAtMost(MINUTES_PER_DAY - option.minutes)
            withContext(io) {
                db.withTransaction {
                    val source = option.sourceBlockId?.let { scheduleDao.getById(it) }
                    if (source != null) {
                        scheduleDao.update(source.copy(epochDay = today.toEpochDay(), startMinute = start, isPinned = true))
                    } else {
                        scheduleDao.insert(
                            ScheduledBlockEntity(
                                epochDay = today.toEpochDay(), startMinute = start, durationMinutes = option.minutes,
                                type = option.type, title = option.title, category = option.category,
                                cognitiveLoad = option.load, priority = option.priority, status = BlockStatus.PLANNED,
                                isPinned = true, itemKey = option.key, taskId = option.taskId,
                                goalId = option.goalId, moduleId = option.moduleId,
                            ),
                        )
                    }
                }
            }
            reoptimizeLocked(today)
        }
    }

    override suspend fun rollOverIfNeeded() {
        planningMutex.withLock {
            val today = time.today()
            withContext(io) {
                db.withTransaction {
                    scheduleDao.markMissedBefore(today.toEpochDay())
                    scheduleDao.deletePlannedBreaksBefore(today.toEpochDay())
                }
            }
            val last = withContext(io) { scheduleDao.getPlanRun() }
            if (last == null || last.startEpochDay != today.toEpochDay()) planWeekLocked()
        }
    }

    // ------------------------------------------------------------------ internals
    override suspend fun makeRoomForAnchor(anchorId: Long): com.abdelrahmanashraf.horizonplan.domain.repository.AnchorRoom = planningMutex.withLock {
        val s = snapshot()
        val anchor = s.anchors.firstOrNull { it.id == anchorId && it.isActive }
            ?: return@withLock com.abdelrahmanashraf.horizonplan.domain.repository.AnchorRoom("", 0, emptyList())
        val others = s.anchors.filter { it !== anchor }
        var moved = 0
        val clashes = mutableListOf<String>()
        var overflow = false
        val changedDays = mutableListOf<Long>()
        val newBlocks = mutableListOf<com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock>()
        for (d in 0 until HORIZON_DAYS) {
            val date = s.today.plusDays(d.toLong())
            val ranges = com.abdelrahmanashraf.horizonplan.domain.planning.AnchorExpander.blockedRanges(listOf(anchor), date)
            if (ranges.isEmpty()) continue
            val day = date.toEpochDay()
            val result = com.abdelrahmanashraf.horizonplan.domain.planning.AnchorMove.push(
                blocks = s.blocks.filter { it.epochDay == day },
                anchorRanges = ranges,
                otherBusy = com.abdelrahmanashraf.horizonplan.domain.planning.AnchorExpander.blockedRanges(others, date),
                nowMinute = if (d == 0) s.nowMinute else 0,
            )
            clashes += result.pinnedClashes.map { it.title }
            if (!result.changed) continue
            moved += (result.moved + result.overflow).count { it.type != BlockType.BREAK }
            overflow = overflow || result.overflow.any { it.type != BlockType.BREAK }
            changedDays += day
            newBlocks += result.blocks
        }
        if (changedDays.isNotEmpty()) {
            withContext(io) {
                db.withTransaction {
                    scheduleDao.deleteDays(changedDays)
                    scheduleDao.insertAll(newBlocks.map { it.toEntity() })
                }
            }
        }
        // Work that no longer fits that day goes back to the planner.
        if (overflow) planWeekLocked()
        com.abdelrahmanashraf.horizonplan.domain.repository.AnchorRoom(anchor.title, moved, clashes.distinct())
    }

    private suspend fun planWeekLocked(): PlanDiagnostics {
        val snapshot = snapshot()
        val outcome = withContext(default) { coordinator.planWeek(snapshot) }
        persist(outcome, storeDiagnostics = true)
        return outcome.diagnostics
    }

    private suspend fun reoptimizeLocked(day: LocalDate): PlanDiagnostics {
        val snapshot = snapshot()
        val index = (day.toEpochDay() - snapshot.today.toEpochDay()).toInt()
        if (index !in 0 until HORIZON_DAYS) return planWeekLocked()
        val outcome = withContext(default) { coordinator.reoptimizeDay(snapshot, index) }
        persist(outcome, storeDiagnostics = false)
        return outcome.diagnostics
    }

    private suspend fun snapshot(): HorizonSnapshot = withContext(io) {
        val events = calendar.current()
        val today = time.today()
        val from = today.toEpochDay()
        val settings = settingsRepository.current()
        HorizonSnapshot(
            today = today,
            nowMinute = time.nowMinute(),
            tasks = taskDao.getAll().map { it.toDomain() },
            goals = learningDao.getGoals().map { it.toDomain() },
            anchors = anchorDao.getAll().map { it.toDomain() } +
                PrayerAnchors.forRange(settings.prayer, today.minusDays(1), HORIZON_DAYS + 1) + events,
            blocks = scheduleDao.getRange(from, from + HORIZON_DAYS - 1).map { it.toDomain() },
            settings = settings,
        )
    }

    private suspend fun persist(outcome: PlanOutcome, storeDiagnostics: Boolean) = withContext(io) {
        db.withTransaction {
            scheduleDao.markMissedBefore(time.today().toEpochDay())
            if (outcome.days.isNotEmpty()) scheduleDao.deleteDays(outcome.days)
            scheduleDao.insertAll(outcome.blocks.map { it.toEntity() })
            if (storeDiagnostics) scheduleDao.upsertPlanRun(outcome.diagnostics.toEntity())
        }
    }
}

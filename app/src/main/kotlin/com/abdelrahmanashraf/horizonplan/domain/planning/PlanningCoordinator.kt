package com.abdelrahmanashraf.horizonplan.domain.planning

import com.abdelrahmanashraf.horizonplan.domain.engine.DaySolveItem
import com.abdelrahmanashraf.horizonplan.domain.engine.DaySolveRequest
import com.abdelrahmanashraf.horizonplan.domain.engine.EngineConfig
import com.abdelrahmanashraf.horizonplan.domain.engine.EngineStatus
import com.abdelrahmanashraf.horizonplan.domain.engine.MinuteRange
import com.abdelrahmanashraf.horizonplan.domain.engine.NO_DAY
import com.abdelrahmanashraf.horizonplan.domain.engine.QuickCandidate
import com.abdelrahmanashraf.horizonplan.domain.engine.QuickWindowRequest
import com.abdelrahmanashraf.horizonplan.domain.engine.SchedulerEngine
import com.abdelrahmanashraf.horizonplan.domain.engine.WeekSolveItem
import com.abdelrahmanashraf.horizonplan.domain.engine.WeekSolveRequest
import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.CognitiveLoad
import com.abdelrahmanashraf.horizonplan.domain.model.DeferReason
import com.abdelrahmanashraf.horizonplan.domain.model.DeferStatus
import com.abdelrahmanashraf.horizonplan.domain.model.DeferredItem
import com.abdelrahmanashraf.horizonplan.domain.model.LearningGoal
import com.abdelrahmanashraf.horizonplan.domain.model.PlanDiagnostics
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import com.abdelrahmanashraf.horizonplan.domain.model.Task
import com.abdelrahmanashraf.horizonplan.domain.model.UserSettings
import com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerAnchors
import java.time.LocalDate

/** Everything the planner needs, read from storage in one go. */
data class HorizonSnapshot(
    val today: LocalDate,
    val nowMinute: Int,
    val tasks: List<Task>,
    val goals: List<LearningGoal>,
    val anchors: List<Anchor>,
    /** Blocks with epochDay in [today, today + 6], any status. */
    val blocks: List<ScheduledBlock>,
    val settings: UserSettings,
)

/** New content for [days]: the repository replaces every block on those days with [blocks]. */
data class PlanOutcome(
    val days: List<Long>,
    val blocks: List<ScheduledBlock>,
    val diagnostics: PlanDiagnostics,
)

data class QuickOption(
    val key: String,
    val title: String,
    val minutes: Int,
    val category: Category,
    val load: Int,
    val priority: Int,
    val type: BlockType,
    val sourceBlockId: Long?,
    val taskId: Long?,
    val goalId: Long?,
    val moduleId: Long?,
)

/**
 * Orchestrates the two-tier optimisation:
 *   1. week tier assigns task chunks / learning sessions to days,
 *   2. day tier fixes exact start minutes; anything that does not fit is pushed to the
 *      next feasible day (cascade) or reported as deferred.
 * Pure Kotlin: storage and threading live in the repository.
 */
class PlanningCoordinator(
    private val engine: SchedulerEngine,
    private val clockMillis: () -> Long = System::currentTimeMillis,
) {

    companion object {
        /** Share of free time offered to the week tier; the rest absorbs breaks and fragmentation. */
        const val CAPACITY_FACTOR = 0.9
        const val QUICK_TOP_K = 3
    }

    private fun engineConfig(s: HorizonSnapshot): EngineConfig {
        val best = s.settings.planMode == com.abdelrahmanashraf.horizonplan.domain.model.PlanMode.BEST
        return EngineConfig(
            weights = s.settings.weights,
            exactWeekMillis = if (best) 3_000 else 0,
            exactDayMillis = if (best) 800 else 0,
        )
    }

    // ------------------------------------------------------------------ plan week
    fun planWeek(s: HorizonSnapshot): PlanOutcome {
        val startedAt = clockMillis()
        val config = engineConfig(s)
        val split = classify(s)

        // Task pins set from the task editor become fixed blocks (once).
        for (task in s.tasks) {
            val pinDay = task.pinnedEpochDay ?: continue
            val pinStart = task.pinnedStartMinute ?: continue
            if (task.isCompleted || !task.isPinned) continue
            val d = dayIndexOf(s, pinDay) ?: continue
            val alreadyThere = (split.fixed + split.kept).any { it.taskId == task.id && it.epochDay == pinDay }
            if (alreadyThere) continue
            val minutes = task.remainingMinutes - split.fixed.filter { it.taskId == task.id }.sumOf { it.durationMinutes }
            if (minutes <= 0) continue
            if (d == 0 && pinStart + minutes <= s.nowMinute) continue
            split.fixed += ScheduledBlock(
                epochDay = pinDay, startMinute = pinStart, durationMinutes = minutes, type = BlockType.TASK,
                title = task.title, category = task.category, cognitiveLoad = task.cognitiveLoad,
                priority = task.priority, isPinned = true, itemKey = "T${task.id}#pin", taskId = task.id,
            )
        }

        val lockedTask = split.fixed.filter { it.type == BlockType.TASK && it.taskId != null }
            .groupBy { it.taskId!! }.mapValues { e -> e.value.sumOf { it.durationMinutes } }
        val lockedGoal = split.fixed.filter { it.type == BlockType.LEARNING && it.goalId != null }
            .groupBy { it.goalId!! }.mapValues { e -> e.value.sumOf { it.durationMinutes } }
        val lockedModule = split.fixed.filter { it.type == BlockType.LEARNING && it.moduleId != null }
            .groupBy { it.moduleId!! }.mapValues { e -> e.value.sumOf { it.durationMinutes } }

        val items = PlanItemFactory.taskItems(s.tasks, s.today, lockedTask) +
            PlanItemFactory.learningItems(s.goals, s.today, s.settings.weekStartDay, lockedGoal, lockedModule)
        val indexByKey = items.withIndex().associate { it.value.key to it.index }

        // Capacity per day after anchors, completed work, fixed blocks and (today) the past.
        val capacity = IntArray(HORIZON_DAYS)
        val highCap = IntArray(HORIZON_DAYS)
        for (d in 0 until HORIZON_DAYS) {
            val date = s.today.plusDays(d.toLong())
            val occupied = occupiedOn(s, date, split, d)
            val free = AnchorExpander.freeMinutes(occupied)
            capacity[d] = ((free * CAPACITY_FACTOR).toInt() / 5) * 5
            val usedHigh = (split.kept + split.fixed)
                .filter { it.epochDay == date.toEpochDay() && it.type != BlockType.BREAK && it.status != BlockStatus.MISSED && it.cognitiveLoad >= CognitiveLoad.HIGH }
                .sumOf { it.durationMinutes }
            val cap = PrayerAnchors.highLoadCap(date, s.settings.highLoadCapMinutes, s.settings.prayer)
            highCap[d] = (cap - usedHigh).coerceAtLeast(0)
        }

        val weekResult = engine.solveWeek(
            WeekSolveRequest(
                config = config,
                capacity = capacity.toList(),
                highLoadCap = highCap.toList(),
                items = items.mapIndexed { i, item ->
                    WeekSolveItem(
                        id = i,
                        durationMinutes = item.durationMinutes,
                        priority = item.priority,
                        load = item.load,
                        categoryId = item.category.nativeId,
                        earliestDay = item.earliestDay,
                        deadlineDay = item.deadlineDay,
                        prereqIndex = item.prereqKey?.let { indexByKey[it] } ?: -1,
                        isLearning = item.type == BlockType.LEARNING,
                        prevDay = split.prev[item.key]?.first ?: NO_DAY,
                    )
                },
            ),
        )

        val deferred = mutableListOf<DeferredItem>()
        val dayItems = Array(HORIZON_DAYS) { mutableListOf<PlanItem>() }
        items.forEachIndexed { i, item ->
            val outcome = weekResult.outcomes[i]
            if (outcome.status == EngineStatus.SCHEDULED && outcome.day in 0 until HORIZON_DAYS) {
                dayItems[outcome.day] += item
            } else {
                deferred += DeferredItem(
                    title = item.title,
                    minutes = item.durationMinutes,
                    priority = item.priority,
                    status = if (outcome.status == EngineStatus.DEADLINE_CONFLICT) DeferStatus.DEADLINE_CONFLICT else DeferStatus.DEFERRED,
                    reason = DeferReason.fromCode(outcome.reason),
                )
            }
        }

        val newBlocks = cascade(
            s = s, config = config, split = split, dayItems = dayItems,
            firstDay = 0, solveEveryDay = true, existingItemsFor = { emptyList() }, deferred = deferred,
        )

        val days = (0 until HORIZON_DAYS).map { s.today.toEpochDay() + it }
        return PlanOutcome(
            days = days,
            blocks = split.kept + split.fixed + newBlocks,
            diagnostics = PlanDiagnostics(
                runAtMillis = clockMillis(),
                startEpochDay = s.today.toEpochDay(),
                totalDemandMinutes = weekResult.totalDemand,
                totalCapacityMinutes = weekResult.totalCapacity,
                overCapacityMinutes = weekResult.overCapacity,
                scheduledMinutes = newBlocks.filter { it.type != BlockType.BREAK }.sumOf { it.durationMinutes },
                deferred = deferred.sortedWith(compareByDescending<DeferredItem> { it.status.ordinal }.thenByDescending { it.priority }),
                solveMillis = clockMillis() - startedAt,
            ),
        )
    }

    // ------------------------------------------------------------------ re-optimise one day
    /**
     * Warm-start re-optimisation of one day (today: from "now" onward). Missed blocks earlier today
     * are marked MISSED and their work is re-inserted. Overflow cascades into the following days.
     */
    fun reoptimizeDay(s: HorizonSnapshot, dayIndex: Int = 0): PlanOutcome {
        val startedAt = clockMillis()
        val config = engineConfig(s)
        val split = classify(s)
        val dayItems = Array(HORIZON_DAYS) { mutableListOf<PlanItem>() }
        dayItems[dayIndex] += existingItems(s, split, dayIndex)
        // Work from blocks missed earlier today goes back into today's pool.
        if (dayIndex == 0) dayItems[0] += split.missedToday.mapNotNull { itemFromBlock(s, it) }

        val deferred = mutableListOf<DeferredItem>()
        val touched = sortedSetOf<Int>()
        val newBlocks = cascade(
            s = s, config = config, split = split, dayItems = dayItems, firstDay = dayIndex,
            solveEveryDay = false, existingItemsFor = { d -> existingItems(s, split, d) },
            deferred = deferred, touched = touched,
        )
        val days = touched.map { s.today.toEpochDay() + it }
        val keep = (split.kept + split.fixed).filter { b -> days.contains(b.epochDay) }
        val demand = dayItems[dayIndex].sumOf { it.durationMinutes }
        return PlanOutcome(
            days = days,
            blocks = keep + newBlocks,
            diagnostics = PlanDiagnostics(
                runAtMillis = clockMillis(),
                startEpochDay = s.today.toEpochDay(),
                totalDemandMinutes = demand,
                totalCapacityMinutes = AnchorExpander.freeMinutes(occupiedOn(s, s.today.plusDays(dayIndex.toLong()), split, dayIndex)),
                overCapacityMinutes = deferred.sumOf { it.minutes },
                scheduledMinutes = newBlocks.filter { it.type != BlockType.BREAK }.sumOf { it.durationMinutes },
                deferred = deferred,
                solveMillis = clockMillis() - startedAt,
            ),
        )
    }

    // ------------------------------------------------------------------ quick window
    fun quickOptions(s: HorizonSnapshot, windowMinutes: Int): List<QuickOption> {
        val todayEpoch = s.today.toEpochDay()
        val options = mutableListOf<QuickOption>()
        val deadlines = mutableListOf<Int>()

        // 1) Already planned, not started, movable blocks anywhere in the horizon.
        s.blocks.filter {
            it.status == BlockStatus.PLANNED && !it.isPinned && it.type != BlockType.BREAK &&
                it.durationMinutes <= windowMinutes &&
                (it.epochDay > todayEpoch || it.startMinute >= s.nowMinute)
        }.forEach { b ->
            options += QuickOption(b.itemKey, b.title, b.durationMinutes, b.category, b.cognitiveLoad, b.priority, b.type, b.id, b.taskId, b.goalId, b.moduleId)
            deadlines += deadlineDayOf(s, b) ?: (b.epochDay - todayEpoch).toInt()
        }
        // 2) Backlog work with no block yet: a piece that fits the window.
        for (task in s.tasks) {
            if (task.isCompleted) continue
            val planned = s.blocks.filter { it.taskId == task.id && it.status == BlockStatus.PLANNED }.sumOf { it.durationMinutes }
            val pending = task.remainingMinutes - planned
            if (pending <= 0) continue
            val minutes = minOf(pending, windowMinutes)
            if (minutes < PlanItemFactory.MIN_SESSION && pending >= PlanItemFactory.MIN_SESSION) continue
            options += QuickOption(
                key = "T${task.id}#q${todayEpoch * MINUTES_PER_DAY + s.nowMinute}",
                title = task.title, minutes = TaskChunker.roundUpTo5(minutes), category = task.category,
                load = task.cognitiveLoad, priority = task.priority, type = BlockType.TASK,
                sourceBlockId = null, taskId = task.id, goalId = null, moduleId = null,
            )
            deadlines += (task.deadlineEpochDay - todayEpoch).toInt()
        }
        if (options.isEmpty()) return emptyList()

        val ranked = engine.rankQuickWindow(
            QuickWindowRequest(
                config = EngineConfig(weights = s.settings.weights),
                energy = s.settings.energy.hourly,
                nowMinute = s.nowMinute,
                windowMinutes = windowMinutes,
                topK = QUICK_TOP_K,
                candidates = options.mapIndexed { i, o ->
                    QuickCandidate(i, o.minutes, o.priority, o.load, o.category.nativeId, deadlines[i])
                },
            ),
        )
        return ranked.mapNotNull { options.getOrNull(it) }
    }

    // ================================================================== internals
    private class Split(
        val kept: MutableList<ScheduledBlock> = mutableListOf(),
        val fixed: MutableList<ScheduledBlock> = mutableListOf(),
        /** Movable PLANNED blocks (by day) that will be re-planned. */
        val movable: MutableMap<Int, MutableList<ScheduledBlock>> = mutableMapOf(),
        /** Warm start: item key -> (day index, start minute) from the previous plan. */
        val prev: MutableMap<String, Pair<Int, Int>> = mutableMapOf(),
        val missedToday: MutableList<ScheduledBlock> = mutableListOf(),
    )

    private fun classify(s: HorizonSnapshot): Split {
        val split = Split()
        val start = s.today.toEpochDay()
        for (b in s.blocks) {
            val d = (b.epochDay - start).toInt()
            if (d !in 0 until HORIZON_DAYS) continue
            val past = d == 0 && b.endMinute <= s.nowMinute
            val inProgress = d == 0 && b.startMinute < s.nowMinute && !past
            when {
                b.status != BlockStatus.PLANNED -> split.kept += b
                b.type == BlockType.BREAK -> if (past) split.kept += b.copy(status = BlockStatus.DONE)
                past -> {
                    val missed = b.copy(status = BlockStatus.MISSED)
                    split.kept += missed
                    split.missedToday += missed
                }
                inProgress || b.isPinned -> split.fixed += b
                else -> {
                    split.movable.getOrPut(d) { mutableListOf() } += b
                    split.prev[b.itemKey] = d to b.startMinute
                }
            }
        }
        return split
    }

    private fun dayIndexOf(s: HorizonSnapshot, epochDay: Long): Int? =
        (epochDay - s.today.toEpochDay()).toInt().takeIf { it in 0 until HORIZON_DAYS }

    /** Minutes unavailable for new work on [date]: anchors, done work, fixed blocks and (today) the past. */
    private fun occupiedOn(s: HorizonSnapshot, date: LocalDate, split: Split, d: Int): List<MinuteRange> {
        val epoch = date.toEpochDay()
        val ranges = AnchorExpander.blockedRanges(s.anchors, date).toMutableList()
        (split.kept + split.fixed)
            .filter { it.epochDay == epoch && it.status != BlockStatus.MISSED && it.type != BlockType.BREAK }
            .forEach { ranges += MinuteRange(it.startMinute, it.endMinute.coerceAtMost(MINUTES_PER_DAY)) }
        if (d == 0 && s.nowMinute > 0) ranges += MinuteRange(0, s.nowMinute)
        return AnchorExpander.merge(ranges)
    }

    private fun existingItems(s: HorizonSnapshot, split: Split, d: Int): List<PlanItem> =
        split.movable[d].orEmpty().mapNotNull { itemFromBlock(s, it) }

    private fun deadlineDayOf(s: HorizonSnapshot, b: ScheduledBlock): Int? {
        val taskId = b.taskId ?: return null
        val task = s.tasks.firstOrNull { it.id == taskId } ?: return null
        return (task.deadlineEpochDay - s.today.toEpochDay()).toInt()
    }

    /** Rebuilds a plan item from an existing block (used by warm-start re-optimisation). */
    private fun itemFromBlock(s: HorizonSnapshot, b: ScheduledBlock): PlanItem? {
        if (b.type == BlockType.BREAK) return null
        val deadline = when (b.type) {
            BlockType.TASK -> {
                val task = s.tasks.firstOrNull { it.id == b.taskId } ?: return null
                if (task.isCompleted) return null
                (task.deadlineEpochDay - s.today.toEpochDay()).toInt()
            }
            else -> {
                val goal = s.goals.firstOrNull { it.id == b.goalId } ?: return null
                val module = goal.modules.firstOrNull { it.id == b.moduleId }
                if (module != null && module.isComplete) return null
                val d = (b.epochDay - s.today.toEpochDay()).toInt()
                PlanItemFactory.weekSegments(s.today, s.settings.weekStartDay)
                    .firstOrNull { d in it.firstDay..it.lastDay }?.lastDay ?: (HORIZON_DAYS - 1)
            }
        }
        return PlanItem(
            key = b.itemKey, title = b.title, durationMinutes = b.durationMinutes, priority = b.priority,
            load = b.cognitiveLoad, category = b.category, type = b.type, earliestDay = 0, deadlineDay = deadline,
            taskId = b.taskId, goalId = b.goalId, moduleId = b.moduleId,
        )
    }

    /**
     * Runs the day tier from [firstDay] onward. Items a day cannot hold move to the next day
     * (until their deadline); days only get solved when they have work (or [solveEveryDay]).
     */
    private fun cascade(
        s: HorizonSnapshot,
        config: EngineConfig,
        split: Split,
        dayItems: Array<MutableList<PlanItem>>,
        firstDay: Int,
        solveEveryDay: Boolean,
        existingItemsFor: (Int) -> List<PlanItem>,
        deferred: MutableList<DeferredItem>,
        touched: MutableSet<Int> = mutableSetOf(),
    ): List<ScheduledBlock> {
        val out = mutableListOf<ScheduledBlock>()
        for (d in firstDay until HORIZON_DAYS) {
            val mustSolve = solveEveryDay || d == firstDay || dayItems[d].isNotEmpty()
            if (!mustSolve) continue
            if (d != firstDay && !solveEveryDay && d !in touched) {
                // Pulling a new day into the cascade: re-plan its existing movable work too.
                dayItems[d].addAll(0, existingItemsFor(d))
            }
            touched += d
            val (placed, unplaced) = solveDayWithChains(s, config, split, d, dayItems[d])
            out += placed
            for (item in unplaced) {
                val limit = if (item.deadlineDay < 0) HORIZON_DAYS - 1 else minOf(HORIZON_DAYS - 1, item.deadlineDay)
                if (d + 1 <= limit) {
                    dayItems[d + 1] += item
                } else {
                    deferred += DeferredItem(
                        title = item.title,
                        minutes = item.durationMinutes,
                        priority = item.priority,
                        status = if (item.deadlineDay in 0 until HORIZON_DAYS) DeferStatus.DEADLINE_CONFLICT else DeferStatus.DEFERRED,
                        reason = DeferReason.NO_GAP,
                    )
                }
            }
        }
        return out
    }

    /** Solves one day; if an item misses out, its same-day successors are pulled out too and the day is re-solved. */
    private fun solveDayWithChains(
        s: HorizonSnapshot,
        config: EngineConfig,
        split: Split,
        d: Int,
        items: List<PlanItem>,
    ): Pair<List<ScheduledBlock>, List<PlanItem>> {
        var active = items
        var warm: Map<String, Int> = emptyMap()
        val dropped = mutableListOf<PlanItem>()
        repeat(2) { attempt ->
            val result = solveSingleDay(s, config, split, d, active, warm)
            val unplacedKeys = active.filterIndexed { i, _ -> result.starts[i] < 0 }.map { it.key }.toMutableSet()
            // Transitive successors (same day) of anything unplaced must move with it.
            var grew = true
            while (grew) {
                grew = false
                for (item in active) {
                    if (item.key !in unplacedKeys && item.prereqKey != null && item.prereqKey in unplacedKeys) {
                        unplacedKeys += item.key
                        grew = true
                    }
                }
            }
            val unplacedNow = active.filterIndexed { i, it -> result.starts[i] < 0 || it.key in unplacedKeys }
            val successorsPlaced = active.withIndex().any { (i, it) -> it.key in unplacedKeys && result.starts[i] >= 0 }
            if (!successorsPlaced || attempt == 1) {
                dropped += unplacedNow
                val placed = active.withIndex()
                    .filter { (i, it) -> result.starts[i] >= 0 && it.key !in unplacedKeys }
                    .map { (i, it) -> it to result.starts[i] }
                val pieces = active.withIndex()
                    .filter { (i, it) -> result.pieces[i].isNotEmpty() && it.key !in unplacedKeys }
                    .associate { (i, it) -> it.key to result.pieces[i] }
                return toBlocks(s, d, relabelChains(placed, pieces.keys), result.breaks, pieces) to dropped
            }
            warm = active.withIndex().filter { (i, _) -> result.starts[i] >= 0 }.associate { (i, it) -> it.key to result.starts[i] }
            dropped += unplacedNow
            active = active.filter { it.key !in unplacedKeys }
        }
        error("unreachable")
    }

    private class DayRun(val starts: IntArray, val breaks: List<MinuteRange>, val pieces: List<List<MinuteRange>>)

    private fun solveSingleDay(
        s: HorizonSnapshot,
        config: EngineConfig,
        split: Split,
        d: Int,
        items: List<PlanItem>,
        warm: Map<String, Int>,
    ): DayRun {
        val date = s.today.plusDays(d.toLong())
        val epoch = date.toEpochDay()
        val blocked = AnchorExpander.blockedRanges(s.anchors, date).toMutableList()
        split.kept.filter { it.epochDay == epoch && it.status == BlockStatus.DONE && it.type != BlockType.BREAK }
            .forEach { blocked += MinuteRange(it.startMinute, it.endMinute.coerceAtMost(MINUTES_PER_DAY)) }
        val fixed = split.fixed.filter { it.epochDay == epoch }

        val solveItems = items.mapIndexed { i, item ->
            val prev = warm[item.key] ?: split.prev[item.key]?.takeIf { it.first == d }?.second ?: -1
            DaySolveItem(
                i, item.durationMinutes, item.priority, item.load, item.category.nativeId, pinnedStart = -1, prevStart = prev,
                minPiece = if (item.splittable) s.settings.splitMinPiece.coerceAtLeast(0) else 0,
            )
        } + fixed.mapIndexed { j, b ->
            DaySolveItem(items.size + j, b.durationMinutes, b.priority, b.cognitiveLoad, b.category.nativeId, pinnedStart = b.startMinute)
        }
        val result = engine.solveDay(
            DaySolveRequest(
                config = config,
                energy = s.settings.energy.hourly,
                blocked = AnchorExpander.merge(blocked),
                items = solveItems,
                nowMinute = if (d == 0) s.nowMinute else 0,
                breakAfterMinutes = s.settings.breakAfterMinutes,
                breakLengthMinutes = s.settings.breakLengthMinutes,
            ),
        )
        val starts = IntArray(items.size) { i ->
            val o = result.outcomes[i]
            if (o.status == EngineStatus.SCHEDULED) o.start else -1
        }
        val pieces = List(items.size) { i -> if (starts[i] >= 0) result.outcomes[i].pieces else emptyList() }
        return DayRun(starts, result.breaks, pieces)
    }

    /**
     * Chunks/sessions of the same task or module are interchangeable pieces; the day tier does not
     * model order inside a day, so give the earliest start to the earliest piece when lengths match.
     */
    private fun relabelChains(placed: List<Pair<PlanItem, Int>>, splitKeys: Set<String> = emptySet()): List<Pair<PlanItem, Int>> {
        val result = placed.toMutableList()
        // Split items keep their own pieces, so they never trade places with another chunk.
        val groups = placed.indices.filter { placed[it].first.key !in splitKeys }.groupBy { idx ->
            val item = placed[idx].first
            item.taskId?.let { "T$it" } ?: item.moduleId?.let { "M$it" } ?: item.key
        }
        for ((_, idxs) in groups) {
            if (idxs.size < 2) continue
            val items = idxs.map { placed[it].first }
            if (items.map { it.durationMinutes }.distinct().size != 1) continue
            val byOrder = items.sortedBy { pieceIndex(it.key) }
            val starts = idxs.map { placed[it].second }.sorted()
            idxs.forEachIndexed { k, idx -> result[idx] = byOrder[k] to starts[k] }
        }
        return result
    }

    private fun pieceIndex(key: String): Int = key.substringAfterLast('#').toIntOrNull() ?: Int.MAX_VALUE

    private fun toBlocks(
        s: HorizonSnapshot,
        d: Int,
        placed: List<Pair<PlanItem, Int>>,
        breaks: List<MinuteRange>,
        pieces: Map<String, List<MinuteRange>> = emptyMap(),
    ): List<ScheduledBlock> {
        val epoch = s.today.toEpochDay() + d
        val blocks = placed.flatMap { (item, start) ->
            // A split item becomes one block per piece; the first keeps the item key (warm start).
            val ranges = pieces[item.key]?.takeIf { it.size > 1 } ?: listOf(MinuteRange(start, start + item.durationMinutes))
            ranges.mapIndexed { k, r ->
                ScheduledBlock(
                    epochDay = epoch, startMinute = r.start, durationMinutes = r.length, type = item.type,
                    title = item.title, category = item.category, cognitiveLoad = item.load, priority = item.priority,
                    itemKey = if (k == 0) item.key else "${item.key}~$k",
                    taskId = item.taskId, goalId = item.goalId, moduleId = item.moduleId,
                )
            }
        }
        val breakBlocks = breaks.map { r ->
            ScheduledBlock(
                epochDay = epoch, startMinute = r.start, durationMinutes = r.length, type = BlockType.BREAK,
                title = "Break", category = Category.ADMIN, cognitiveLoad = CognitiveLoad.LOW, priority = 1,
                itemKey = "B$epoch#${r.start}",
            )
        }
        return blocks + breakBlocks
    }
}

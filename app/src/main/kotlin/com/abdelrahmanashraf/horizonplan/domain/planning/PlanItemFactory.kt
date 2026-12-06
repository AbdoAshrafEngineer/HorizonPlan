package com.abdelrahmanashraf.horizonplan.domain.planning

import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.LearningGoal
import com.abdelrahmanashraf.horizonplan.domain.model.LearningModule
import com.abdelrahmanashraf.horizonplan.domain.model.Task
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlin.math.ceil
import kotlin.math.roundToInt

const val HORIZON_DAYS = 7

/** One schedulable piece of work: a task chunk or a learning session. Day indices are relative to "today". */
data class PlanItem(
    val key: String,
    val title: String,
    val durationMinutes: Int,
    val priority: Int,
    val load: Int,
    val category: Category,
    val type: BlockType,
    val earliestDay: Int,
    val deadlineDay: Int,
    val prereqKey: String? = null,
    val taskId: Long? = null,
    val goalId: Long? = null,
    val moduleId: Long? = null,
    /** May be split into pieces inside a day to fill gaps. */
    val splittable: Boolean = false,
)

/** Splits long tasks into chunks of 30..90 minutes (multiples of 5) so they can spread across blocks/days. */
object TaskChunker {
    const val MAX_CHUNK = 90
    const val MIN_CHUNK = 30

    fun chunkSizes(pendingMinutes: Int): List<Int> {
        if (pendingMinutes <= 0) return emptyList()
        if (pendingMinutes <= MAX_CHUNK) return listOf(roundUpTo5(pendingMinutes))
        val n = ceil(pendingMinutes / MAX_CHUNK.toDouble()).toInt()
        val sizes = (0 until n).map { i ->
            roundTo5(pendingMinutes * (i + 1) / n.toDouble()) - roundTo5(pendingMinutes * i / n.toDouble())
        }
        return sizes.filter { it > 0 }
    }

    fun roundUpTo5(minutes: Int): Int = ((minutes + 4) / 5) * 5
    private fun roundTo5(value: Double): Int = (value / 5.0).roundToInt() * 5
}

object PlanItemFactory {

    const val MIN_SESSION = 15

    fun weekStart(date: LocalDate, weekStartDay: DayOfWeek): LocalDate =
        date.with(TemporalAdjusters.previousOrSame(weekStartDay))

    fun taskKey(taskId: Long, chunk: Int) = "T$taskId#$chunk"
    fun sessionKey(moduleId: Long, index: Int) = "L$moduleId#$index"

    /**
     * @param lockedTaskMinutes minutes of each task already fixed in the horizon (pinned or in-progress blocks)
     */
    fun taskItems(
        tasks: List<Task>,
        today: LocalDate,
        lockedTaskMinutes: Map<Long, Int>,
    ): List<PlanItem> {
        val out = mutableListOf<PlanItem>()
        for (task in tasks) {
            if (task.isCompleted) continue
            val pending = task.remainingMinutes - (lockedTaskMinutes[task.id] ?: 0)
            val sizes = TaskChunker.chunkSizes(pending)
            val deadlineDay = (task.deadlineEpochDay - today.toEpochDay()).toInt()
            var prev: String? = null
            sizes.forEachIndexed { index, size ->
                val key = taskKey(task.id, index)
                val title = if (sizes.size > 1) "${task.title} (${index + 1}/${sizes.size})" else task.title
                out += PlanItem(
                    key = key,
                    title = title,
                    durationMinutes = size,
                    priority = task.priority,
                    load = task.cognitiveLoad,
                    category = task.category,
                    type = BlockType.TASK,
                    earliestDay = 0,
                    deadlineDay = deadlineDay,
                    prereqKey = prev,
                    taskId = task.id,
                    splittable = task.allowSplit,
                )
                prev = key
            }
        }
        return out
    }

    /**
     * Generates learning sessions for the rolling horizon. The weekly target applies per calendar
     * week (starting at [weekStartDay]); horizon days that fall into next week get a pro-rated target.
     *
     * @param lockedGoalMinutes learning minutes already fixed in the horizon per goal (pinned / in progress)
     * @param lockedModuleMinutes same, per module
     */
    fun learningItems(
        goals: List<LearningGoal>,
        today: LocalDate,
        weekStartDay: DayOfWeek,
        lockedGoalMinutes: Map<Long, Int>,
        lockedModuleMinutes: Map<Long, Int>,
    ): List<PlanItem> {
        val out = mutableListOf<PlanItem>()
        val segments = weekSegments(today, weekStartDay)
        val currentWeekStart = weekStart(today, weekStartDay).toEpochDay()

        for (goal in goals) {
            val modules = orderedModules(goal.modules)
            val moduleRemaining = modules.associate { m ->
                m.id to (m.remainingMinutes - (lockedModuleMinutes[m.id] ?: 0)).coerceAtLeast(0)
            }.toMutableMap()
            val sessionCounter = mutableMapOf<Long, Int>()
            var prevKey: String? = null
            var locked = lockedGoalMinutes[goal.id] ?: 0

            segments.forEachIndexed { segIndex, seg ->
                val baseTarget = if (segIndex == 0) {
                    goal.weeklyTargetMinutes - goal.completedIn(currentWeekStart)
                } else {
                    TaskChunker.roundUpTo5(ceil(goal.weeklyTargetMinutes * seg.length / 7.0).toInt())
                }
                // Locked minutes are credited to the first segment that still needs them.
                var target = baseTarget
                val credit = minOf(locked, target.coerceAtLeast(0))
                target -= credit
                locked -= credit

                while (target >= MIN_SESSION) {
                    val module = modules.firstOrNull { (moduleRemaining[it.id] ?: 0) > 0 } ?: break
                    val moduleLeft = moduleRemaining.getValue(module.id)
                    var length = minOf(goal.preferredSessionMinutes, moduleLeft, target)
                    if (length < MIN_SESSION) {
                        // Finish a short module tail; otherwise stop for this segment.
                        if (moduleLeft < MIN_SESSION) length = moduleLeft else break
                    }
                    length = TaskChunker.roundUpTo5(length)
                    val index = sessionCounter.getOrDefault(module.id, 0)
                    sessionCounter[module.id] = index + 1
                    val key = sessionKey(module.id, index)
                    out += PlanItem(
                        key = key,
                        title = "${goal.skillName} · ${module.title}",
                        durationMinutes = length,
                        priority = goal.priority,
                        load = goal.cognitiveLoad,
                        category = Category.LEARNING,
                        type = BlockType.LEARNING,
                        earliestDay = seg.firstDay,
                        deadlineDay = seg.lastDay,
                        prereqKey = prevKey,
                        goalId = goal.id,
                        moduleId = module.id,
                        splittable = true,
                    )
                    prevKey = key
                    moduleRemaining[module.id] = (moduleLeft - length).coerceAtLeast(0)
                    target -= length
                }
            }
        }
        return out
    }

    data class Segment(val firstDay: Int, val lastDay: Int) {
        val length: Int get() = lastDay - firstDay + 1
    }

    fun weekSegments(today: LocalDate, weekStartDay: DayOfWeek): List<Segment> {
        val segments = mutableListOf<Segment>()
        var first = 0
        for (d in 1 until HORIZON_DAYS) {
            if (today.plusDays(d.toLong()).dayOfWeek == weekStartDay) {
                segments += Segment(first, d - 1)
                first = d
            }
        }
        segments += Segment(first, HORIZON_DAYS - 1)
        return segments
    }

    /** Order index first, then pull prerequisites ahead of their dependents. Modules whose prerequisite lives elsewhere and is unfinished are excluded. */
    fun orderedModules(modules: List<LearningModule>): List<LearningModule> {
        val byId = modules.associateBy { it.id }
        val result = mutableListOf<LearningModule>()
        val visiting = mutableSetOf<Long>()
        fun visit(m: LearningModule): Boolean {
            if (result.any { it.id == m.id }) return true
            if (!visiting.add(m.id)) return false // cycle
            val pre = m.prerequisiteModuleId
            if (pre != null) {
                val p = byId[pre] ?: return false
                if (!visit(p)) return false
            }
            result += m
            return true
        }
        modules.sortedBy { it.orderIndex }.forEach { visit(it) }
        return result
    }
}

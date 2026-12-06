package com.abdelrahmanashraf.horizonplan.domain.planning

import com.abdelrahmanashraf.horizonplan.domain.engine.MinuteRange
import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.DeferStatus
import com.abdelrahmanashraf.horizonplan.domain.model.DeferredItem
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock

/** Pure rules for the background check: what was missed, what now clashes, which risks are new. */
object PlanWatch {
    /** Work blocks whose time has fully passed today without being marked done. */
    fun missed(today: List<ScheduledBlock>, nowMinute: Int): List<ScheduledBlock> =
        today.filter { it.status == BlockStatus.PLANNED && it.type != BlockType.BREAK && it.endMinute <= nowMinute }

    /** A still-to-come work block overlaps something fixed (e.g. a meeting added in the calendar). */
    fun clashes(today: List<ScheduledBlock>, fixed: List<MinuteRange>, nowMinute: Int): Boolean =
        today.any { b ->
            b.status == BlockStatus.PLANNED && b.type != BlockType.BREAK && !b.isPinned && b.startMinute >= nowMinute &&
                fixed.any { r -> b.startMinute < r.end && r.start < b.endMinute }
        }

    /** Deadline conflicts not yet alerted today, by title. */
    fun newRisks(deferred: List<DeferredItem>, alreadyAlerted: Set<String>): List<DeferredItem> =
        deferred.filter { it.status == DeferStatus.DEADLINE_CONFLICT && it.title !in alreadyAlerted }.distinctBy { it.title }

    /** The next work block from now, for the "replanned" message. */
    fun next(today: List<ScheduledBlock>, nowMinute: Int): ScheduledBlock? =
        today.filter { it.status == BlockStatus.PLANNED && it.type != BlockType.BREAK && it.endMinute > nowMinute }
            .minByOrNull { it.startMinute }
}

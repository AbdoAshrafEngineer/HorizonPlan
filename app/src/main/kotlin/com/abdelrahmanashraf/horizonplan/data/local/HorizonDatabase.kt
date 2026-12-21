package com.abdelrahmanashraf.horizonplan.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        TaskEntity::class,
        AnchorEntity::class,
        LearningGoalEntity::class,
        LearningModuleEntity::class,
        ScheduledBlockEntity::class,
        PlanRunEntity::class,
        PhoneSessionEntity::class,
    ],
    version = 5,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class HorizonDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao
    abstract fun anchorDao(): AnchorDao
    abstract fun learningDao(): LearningDao
    abstract fun scheduleDao(): ScheduleDao
    abstract fun phoneUsageDao(): PhoneUsageDao

    /**
     * One lock for everything that reads the plan and writes it back. Planning takes up to a few seconds in
     * "Best plan" mode; without this, a delete or undo in that window would be overwritten by the older plan.
     */
    val planLock = kotlinx.coroutines.sync.Mutex()

    companion object {
        const val NAME = "horizonplan.db"
    }
}

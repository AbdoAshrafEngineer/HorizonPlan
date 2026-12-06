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
    version = 2,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class HorizonDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao
    abstract fun anchorDao(): AnchorDao
    abstract fun learningDao(): LearningDao
    abstract fun scheduleDao(): ScheduleDao
    abstract fun phoneUsageDao(): PhoneUsageDao

    companion object {
        const val NAME = "horizonplan.db"
    }
}

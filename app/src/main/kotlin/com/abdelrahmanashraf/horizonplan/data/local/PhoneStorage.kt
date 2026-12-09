package com.abdelrahmanashraf.horizonplan.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "phone_sessions", indices = [Index("epochDay")])
data class PhoneSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val epochDay: Long,
    val packageName: String,
    val startMinute: Int,
    val endMinute: Int,
)

@Dao
interface PhoneUsageDao {
    @Query("SELECT * FROM phone_sessions WHERE epochDay BETWEEN :from AND :to ORDER BY epochDay ASC, startMinute ASC")
    fun observeRange(from: Long, to: Long): Flow<List<PhoneSessionEntity>>

    @Query("SELECT * FROM phone_sessions WHERE epochDay BETWEEN :from AND :to")
    suspend fun getRange(from: Long, to: Long): List<PhoneSessionEntity>

    @Query("DELETE FROM phone_sessions WHERE epochDay = :epochDay")
    suspend fun deleteDay(epochDay: Long)

    @Query("DELETE FROM phone_sessions WHERE epochDay < :epochDay")
    suspend fun deleteBefore(epochDay: Long)

    @Insert
    suspend fun insertAll(sessions: List<PhoneSessionEntity>)

    /** Replaces one day atomically. */
    @Transaction
    suspend fun replaceDay(epochDay: Long, sessions: List<PhoneSessionEntity>) {
        deleteDay(epochDay)
        if (sessions.isNotEmpty()) insertAll(sessions)
    }
}

/** v4 -> v5: real time spent on done work, and what was planned for it. */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `scheduled_blocks` ADD COLUMN `actualMinutes` INTEGER")
        db.execSQL("ALTER TABLE `scheduled_blocks` ADD COLUMN `plannedMinutes` INTEGER")
    }
}

/** v3 -> v4: transcript of tasks added by voice. */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `tasks` ADD COLUMN `voiceNote` TEXT")
    }
}

/** v2 -> v3: per-task "can be split" flag (existing tasks may be split). */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `tasks` ADD COLUMN `allowSplit` INTEGER NOT NULL DEFAULT 1")
    }
}

/** v1 -> v2: adds phone-time tracking. Existing tasks, plans and history are kept. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `phone_sessions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`epochDay` INTEGER NOT NULL, `packageName` TEXT NOT NULL, `startMinute` INTEGER NOT NULL, `endMinute` INTEGER NOT NULL)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_phone_sessions_epochDay` ON `phone_sessions` (`epochDay`)")
    }
}

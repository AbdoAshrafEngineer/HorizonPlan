package com.abdelrahmanashraf.horizonplan.data.local

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Upgrading from v1 must keep user data and produce exactly the schema Room expects
 * (Room validates every table after migrating and throws on any mismatch).
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val name = "migration-test.db"

    @After fun cleanUp() {
        context.deleteDatabase(name)
    }

    @Test
    fun migrate1To5KeepsTasksAndAddsNewColumns() = runBlocking {
        // 1. Build a current database, then turn it back into a v1 file with one task in it.
        Room.databaseBuilder(context, HorizonDatabase::class.java, name).build().apply {
            taskDao().upsert(TaskEntity(title = "Keep me", durationMinutes = 60, remainingMinutes = 60, deadlineEpochDay = 20_000, priority = 3, cognitiveLoad = 2, category = com.abdelrahmanashraf.horizonplan.domain.model.Category.CODE, isCompleted = false, isPinned = false, pinnedStartMinute = null, pinnedEpochDay = null, createdAtMillis = 0))
            val db: SupportSQLiteDatabase = openHelper.writableDatabase
            db.execSQL("DROP TABLE phone_sessions")
            db.execSQL("ALTER TABLE tasks DROP COLUMN allowSplit")  // back to the v1 shape
            db.execSQL("ALTER TABLE tasks DROP COLUMN voiceNote")
            db.execSQL("ALTER TABLE scheduled_blocks DROP COLUMN actualMinutes")
            db.execSQL("ALTER TABLE scheduled_blocks DROP COLUMN plannedMinutes")
            db.version = 1
            close()
        }
        // 2. Open with the real migration: Room runs MIGRATION_1_2 and validates the schema.
        val migrated = Room.databaseBuilder(context, HorizonDatabase::class.java, name).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5).build()
        assertEquals(listOf("Keep me"), migrated.taskDao().getAll().map { it.title })
        assertEquals(listOf(true), migrated.taskDao().getAll().map { it.allowSplit })  // existing tasks may be split
        assertEquals(listOf<String?>(null), migrated.taskDao().getAll().map { it.voiceNote })
        migrated.phoneUsageDao().replaceDay(1, listOf(PhoneSessionEntity(epochDay = 1, packageName = "a", startMinute = 0, endMinute = 10)))
        assertEquals(1, migrated.phoneUsageDao().getRange(0, 2).size)
        migrated.close()
    }
}

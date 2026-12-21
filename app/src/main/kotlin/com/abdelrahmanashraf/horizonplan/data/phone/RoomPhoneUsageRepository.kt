package com.abdelrahmanashraf.horizonplan.data.phone

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.util.Log
import com.abdelrahmanashraf.horizonplan.data.local.PhoneSessionEntity
import com.abdelrahmanashraf.horizonplan.data.local.PhoneUsageDao
import com.abdelrahmanashraf.horizonplan.data.local.ScheduleDao
import com.abdelrahmanashraf.horizonplan.data.local.toDomain
import com.abdelrahmanashraf.horizonplan.di.IoDispatcher
import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.phone.PhoneSession
import com.abdelrahmanashraf.horizonplan.domain.phone.PhoneUsageCalculator
import com.abdelrahmanashraf.horizonplan.domain.phone.UsageEvent
import com.abdelrahmanashraf.horizonplan.domain.repository.PhoneUsageRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TimeProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Reads foreground-app events from [UsageStatsManager] (fully on-device; needs the user to grant
 * "usage access"), turns them into per-day sessions and keeps them in Room so history survives
 * the system's short event retention.
 */
@Singleton
class RoomPhoneUsageRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: PhoneUsageDao,
    private val scheduleDao: ScheduleDao,
    private val db: com.abdelrahmanashraf.horizonplan.data.local.HorizonDatabase,
    private val time: TimeProvider,
    @IoDispatcher private val io: CoroutineDispatcher,
) : PhoneUsageRepository {

    private val mutex = Mutex()
    private val labels = ConcurrentHashMap<String, String>()

    override fun hasAccess(): Boolean {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    override fun observeSessions(from: LocalDate, toInclusive: LocalDate): Flow<List<PhoneSession>> =
        dao.observeRange(from.toEpochDay(), toInclusive.toEpochDay()).map { list -> list.map { it.toSession() } }

    override suspend fun sync(checkPlan: Boolean) {
        if (!hasAccess()) return
        mutex.withLock {
            withContext(io) {
                val today = time.today()
                val zone = ZoneId.systemDefault()
                val from = today.minusDays(SYNC_DAYS - 1L)
                val now = time.millis()
                val events = readEvents(from.atStartOfDay(zone).toInstant().toEpochMilli(), now) ?: return@withContext
                val sessions = PhoneUsageCalculator.sessions(events, now, zone, ignoredPackages())
                val stored = dao.getRange(from.toEpochDay(), today.toEpochDay()).groupBy { it.epochDay }
                sessions.groupBy { it.epochDay }.forEach { (day, fresh) ->
                    // The system keeps only a few days of events: never replace a day with less data than we already have.
                    val old = stored[day].orEmpty().sumOf { it.endMinute - it.startMinute }
                    if (day >= from.toEpochDay() && fresh.sumOf { it.minutes } >= old) {
                        dao.replaceDay(day, fresh.map { PhoneSessionEntity(0, it.epochDay, it.packageName, it.startMinute, it.endMinute) })
                    }
                }
                dao.deleteBefore(today.minusDays(KEEP_DAYS.toLong()).toEpochDay())
                if (checkPlan) db.planLock.withLock { markBlocksLostToPhone(today) }
            }
        }
    }

    private suspend fun markBlocksLostToPhone(today: LocalDate) {
        val day = today.toEpochDay()
        val blocks = scheduleDao.getRange(day, day).map { it.toDomain() }
        val sessions = dao.getRange(day, day).map { it.toSession() }
        PhoneUsageCalculator.blocksLostToPhone(blocks, sessions, day, time.nowMinute()).forEach { block ->
            scheduleDao.getById(block.id)?.let { entity ->
                if (entity.status == BlockStatus.PLANNED) scheduleDao.update(entity.copy(status = BlockStatus.MISSED))
            }
        }
    }

    private fun readEvents(fromMillis: Long, toMillis: Long): List<UsageEvent>? {
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
        val result = mutableListOf<UsageEvent>()
        return try {
            val events = manager.queryEvents(fromMillis, toMillis) ?: return null
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                when (event.eventType) {
                    EVENT_RESUMED -> result += UsageEvent(event.timeStamp, event.packageName, foreground = true)
                    EVENT_PAUSED -> result += UsageEvent(event.timeStamp, event.packageName, foreground = false)
                    EVENT_SCREEN_OFF, EVENT_SHUTDOWN -> result += UsageEvent(event.timeStamp, null, foreground = false)
                }
            }
            result
        } catch (e: SecurityException) {
            Log.w(TAG, "Usage access was revoked", e)
            null
        }
    }

    /** This app and the home screen are not "phone time". */
    private fun ignoredPackages(): Set<String> {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val launcher = context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        return setOfNotNull(context.packageName, launcher, "com.android.systemui")
    }

    override fun appName(packageName: String): String = labels.getOrPut(packageName) {
        try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }

    private fun PhoneSessionEntity.toSession() = PhoneSession(epochDay, packageName, startMinute, endMinute)

    private companion object {
        const val TAG = "PhoneUsage"
        const val SYNC_DAYS = 7
        const val KEEP_DAYS = 180
        // UsageEvents.Event constants, as literals so they are valid back to API 26.
        const val EVENT_RESUMED = 1      // ACTIVITY_RESUMED / MOVE_TO_FOREGROUND
        const val EVENT_PAUSED = 2       // ACTIVITY_PAUSED / MOVE_TO_BACKGROUND
        const val EVENT_SCREEN_OFF = 16  // SCREEN_NON_INTERACTIVE (API 28+)
        const val EVENT_SHUTDOWN = 26    // DEVICE_SHUTDOWN (API 29+)
    }
}

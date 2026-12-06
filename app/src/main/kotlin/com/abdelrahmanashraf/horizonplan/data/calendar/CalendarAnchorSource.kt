package com.abdelrahmanashraf.horizonplan.data.calendar

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.abdelrahmanashraf.horizonplan.di.IoDispatcher
import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.planning.CalendarAnchors
import com.abdelrahmanashraf.horizonplan.domain.planning.CalendarInstance
import com.abdelrahmanashraf.horizonplan.domain.planning.HORIZON_DAYS
import com.abdelrahmanashraf.horizonplan.domain.repository.SettingsRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TimeProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** Read-only view of the phone calendar as fixed blocks. Nothing is ever written to the calendar. */
@Singleton
class CalendarAnchorSource @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val time: TimeProvider,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) {
    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** Live list; re-reads whenever any calendar changes. Empty when off or not allowed. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(): Flow<List<Anchor>> = settings.settings.map { it.useCalendar }.distinctUntilChanged().flatMapLatest { on ->
        if (!on || !hasPermission()) flowOf(emptyList()) else changes().map { read() }
    }

    /** One-shot read for the planner. */
    suspend fun current(): List<Anchor> = if (settings.current().useCalendar && hasPermission()) read() else emptyList()

    private fun changes(): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }
        }
        runCatching { context.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer) }
        trySend(Unit)
        awaitClose { context.contentResolver.unregisterContentObserver(observer) }
    }.conflate()

    private suspend fun read(): List<Anchor> = withContext(io) {
        val zone = ZoneId.systemDefault()
        val from = time.today().minusDays(1)
        val to = time.today().plusDays(HORIZON_DAYS.toLong())
        val begin = from.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = to.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, begin)
            ContentUris.appendId(it, end)
        }.build()
        val cols = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.AVAILABILITY,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
        )
        val list = mutableListOf<CalendarInstance>()
        runCatching {
            context.contentResolver.query(uri, cols, "${CalendarContract.Instances.VISIBLE} = 1", null, null)?.use { c ->
                while (c.moveToNext()) {
                    list += CalendarInstance(
                        eventId = c.getLong(0),
                        title = c.getString(1).orEmpty(),
                        beginMillis = c.getLong(2),
                        endMillis = c.getLong(3),
                        allDay = c.getInt(4) == 1,
                        busy = c.getInt(5) != CalendarContract.Events.AVAILABILITY_FREE,
                        declined = c.getInt(6) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED,
                    )
                }
            }
        }
        CalendarAnchors.toAnchors(list, zone, from, to)
    }
}

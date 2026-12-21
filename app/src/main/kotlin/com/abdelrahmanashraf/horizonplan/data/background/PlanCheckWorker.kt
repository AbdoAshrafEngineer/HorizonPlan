package com.abdelrahmanashraf.horizonplan.data.background

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.abdelrahmanashraf.horizonplan.MainActivity
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.data.calendar.CalendarAnchorSource
import com.abdelrahmanashraf.horizonplan.domain.model.AppLanguage
import com.abdelrahmanashraf.horizonplan.domain.planning.ActualTime
import com.abdelrahmanashraf.horizonplan.domain.planning.AnchorExpander
import com.abdelrahmanashraf.horizonplan.domain.planning.PlanWatch
import com.abdelrahmanashraf.horizonplan.domain.repository.ScheduleRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.SettingsRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TimeProvider
import com.abdelrahmanashraf.horizonplan.ui.common.formatClock
import com.abdelrahmanashraf.horizonplan.ui.widget.TodayWidget
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.first

@EntryPoint
@InstallIn(SingletonComponent::class)
interface BackgroundEntryPoint {
    fun schedule(): ScheduleRepository
    fun settings(): SettingsRepository
    fun calendar(): CalendarAnchorSource
    fun time(): TimeProvider
    fun tasks(): com.abdelrahmanashraf.horizonplan.domain.repository.TaskRepository
    fun learning(): com.abdelrahmanashraf.horizonplan.domain.repository.LearningRepository
    fun anchors(): com.abdelrahmanashraf.horizonplan.domain.repository.AnchorRepository
}

/**
 * Every ~30 min, fully offline: rolls the plan to today, replans today when work was missed or a
 * new calendar event clashes, alerts once per task per day when a deadline is at risk, and
 * refreshes the home-screen widget.
 */
class PlanCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val e = EntryPointAccessors.fromApplication(applicationContext, BackgroundEntryPoint::class.java)
        try {
            val settings = e.settings().current()
            if (!settings.isOnboarded) return Result.success()
            val schedule = e.schedule()
            schedule.rollOverIfNeeded()
            val today = e.time().today()
            val now = e.time().nowMinute()
            val blocks = schedule.observeDay(today).first()
            // Give the user the same few minutes to tap Done that the app gives before calling it missed.
            val missed = PlanWatch.missed(blocks, now - ActualTime.ASK_AFTER_MINUTES)
            val fixed = AnchorExpander.blockedRanges(e.calendar().current(), today)
            val ctx = localized(applicationContext, settings.language)
            val diagnostics = if (missed.isNotEmpty() || PlanWatch.clashes(blocks, fixed, now)) {
                val d = schedule.reoptimizeDay(today)
                val next = PlanWatch.next(schedule.observeDay(today).first(), e.time().nowMinute())
                notifyReplanned(ctx, missed.size, next?.let { it.title to it.startMinute })
                d
            } else {
                schedule.observeLastPlan().first()
            }
            diagnostics?.let { alertRisks(ctx, today.toEpochDay(), it.deferred) }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            // Never crash in the background; the next run tries again.
        }
        TodayWidget.refresh(applicationContext)
        return Result.success()
    }

    private fun alertRisks(ctx: Context, epochDay: Long, deferred: List<com.abdelrahmanashraf.horizonplan.domain.model.DeferredItem>) {
        val prefs = applicationContext.getSharedPreferences("alerts", Context.MODE_PRIVATE)
        val key = "risk_$epochDay"
        val done = prefs.getStringSet(key, emptySet()).orEmpty()
        val fresh = PlanWatch.newRisks(deferred, done)
        if (fresh.isEmpty()) return
        val titles = fresh.joinToString("، ".takeIf { isArabic(ctx) } ?: ", ") { it.title }
        notify(ctx, RISK_ID, ctx.getString(R.string.alert_risk_title), ctx.getString(R.string.alert_risk_body, titles))
        prefs.edit().clear().putStringSet(key, done + fresh.map { it.title }).apply()
    }

    private fun notifyReplanned(ctx: Context, missedCount: Int, next: Pair<String, Int>?) {
        val locale = ctx.resources.configuration.locales[0]
        val body = buildString {
            if (missedCount > 0) append(ctx.resources.getQuantityString(R.plurals.alert_missed_body, missedCount, missedCount))
            else append(ctx.getString(R.string.alert_clash_body))
            next?.let { (title, start) -> append("\n").append(ctx.getString(R.string.alert_next, com.abdelrahmanashraf.horizonplan.ui.common.bidi(title), formatClock(start, locale))) }
        }
        notify(ctx, REPLAN_ID, ctx.getString(R.string.alert_replanned_title), body)
    }

    // POST_NOTIFICATIONS is checked on the first lines below.
    @android.annotation.SuppressLint("MissingPermission")
    private fun notify(ctx: Context, id: Int, title: String, body: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        ensureChannel(ctx)
        val open = PendingIntent.getActivity(
            ctx, id, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(id, n) }
    }

    companion object {
        private const val CHANNEL = "plan_alerts"
        private const val REPLAN_ID = 101
        private const val RISK_ID = 102
        private const val WORK = "plan_check"

        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<PlanCheckWorker>(30, TimeUnit.MINUTES).build(),
            )
        }

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.alert_channel), NotificationManager.IMPORTANCE_DEFAULT),
            )
        }

        private fun isArabic(ctx: Context) = ctx.resources.configuration.locales[0].language == "ar"

        /** Background work has no activity, so apply the in-app language by hand. */
        fun localized(context: Context, language: AppLanguage): Context {
            val tag = language.tag.ifEmpty {
                androidx.appcompat.app.AppCompatDelegate.getApplicationLocales().toLanguageTags().substringBefore(',')
            }
            if (tag.isEmpty()) return context
            val config = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
            return context.createConfigurationContext(config)
        }
    }
}

package com.abdelrahmanashraf.horizonplan.ui.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.abdelrahmanashraf.horizonplan.MainActivity
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.data.background.BackgroundEntryPoint
import com.abdelrahmanashraf.horizonplan.data.background.PlanCheckWorker
import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.ui.common.formatClock
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** One row of the widget: what's left of today, in order. */
private data class WidgetRow(val time: String, val title: String, val accent: Color, val now: Boolean, val isBreak: Boolean)

/** Home-screen widget: today's timeline from now on. Read-only; tap opens the app. */
class TodayWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val e = EntryPointAccessors.fromApplication(context.applicationContext, BackgroundEntryPoint::class.java)
        val settings = runCatching { e.settings().current() }.getOrNull()
        val ctx = settings?.let { PlanCheckWorker.localized(context, it.language) } ?: context
        val locale = ctx.resources.configuration.locales[0]
        val now = e.time().nowMinute()
        val rows = runCatching {
            e.schedule().observeDay(e.time().today()).first()
                .filter { it.status == BlockStatus.PLANNED && it.endMinute > now }
                .sortedBy { it.startMinute }
                .map {
                    WidgetRow(
                        time = formatClock(it.startMinute, locale),
                        title = if (it.type == BlockType.BREAK) ctx.getString(R.string.block_break) else it.title,
                        accent = if (it.type == BlockType.BREAK) Amber else accentOf(it.category),
                        now = it.startMinute <= now,
                        isBreak = it.type == BlockType.BREAK,
                    )
                }
        }.getOrDefault(emptyList())
        val title = ctx.getString(R.string.widget_today)
        val empty = ctx.getString(R.string.widget_empty)
        val nowLabel = ctx.getString(R.string.widget_now)
        provideContent { GlanceTheme { Content(title, empty, nowLabel, rows) } }
    }

    @Composable
    private fun Content(title: String, empty: String, nowLabel: String, rows: List<WidgetRow>) {
        Column(
            GlanceModifier.fillMaxSize().background(GlanceTheme.colors.widgetBackground).cornerRadius(20.dp)
                .padding(12.dp).clickable(actionStartActivity<MainActivity>()),
        ) {
            Text(title, style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 16.sp, color = GlanceTheme.colors.onSurface))
            Spacer(GlanceModifier.height(8.dp))
            if (rows.isEmpty()) {
                Text(empty, style = TextStyle(fontSize = 13.sp, color = GlanceTheme.colors.onSurfaceVariant))
            } else {
                LazyColumn {
                    items(rows) { r ->
                        Row(
                            GlanceModifier.fillMaxWidth().padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(GlanceModifier.width(4.dp).height(28.dp).cornerRadius(2.dp).background(ColorProvider(r.accent))) {}
                            Spacer(GlanceModifier.width(8.dp))
                            Text(
                                if (r.now) nowLabel else r.time,
                                style = TextStyle(
                                    fontSize = 12.sp,
                                    fontWeight = if (r.now) FontWeight.Bold else FontWeight.Normal,
                                    color = if (r.now) ColorProvider(r.accent) else GlanceTheme.colors.onSurfaceVariant,
                                ),
                                modifier = GlanceModifier.width(64.dp),
                            )
                            Text(
                                r.title,
                                maxLines = 1,
                                style = TextStyle(
                                    fontSize = 14.sp,
                                    fontWeight = if (r.isBreak) FontWeight.Normal else FontWeight.Medium,
                                    color = GlanceTheme.colors.onSurface,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    companion object {
        private val Amber = Color(0xFFF5B400)
        private fun accentOf(c: Category): Color = when (c) {
            Category.CODE -> Color(0xFF4F5BD5)
            Category.STUDY -> Color(0xFF0FA3A3)
            Category.WRITING -> Color(0xFFF08A24)
            Category.ADMIN -> Color(0xFF64748B)
            Category.ERRAND -> Color(0xFF3BA55C)
            Category.LEARNING -> Color(0xFFB04ADB)
        }

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /** Redraw every placed widget; cheap no-op when none is placed. */
        suspend fun refresh(context: Context) {
            runCatching { TodayWidget().updateAll(context) }
        }

        fun refreshAsync(context: Context) {
            val app = context.applicationContext
            scope.launch { refresh(app) }
        }
    }
}

class TodayWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayWidget()
}

package com.abdelrahmanashraf.horizonplan.ui.common

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.LocalCafe
import androidx.compose.material.icons.outlined.Mosque
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.Work
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.DeferReason
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** Current UI locale (follows the per-app language). */
@Composable
@ReadOnlyComposable
fun currentLocale(): Locale = LocalConfiguration.current.locales[0] ?: Locale.ROOT

/** Localised short time, with native digits (e.g. Arabic-Indic for ar). */
fun formatClock(minuteOfDay: Int, locale: Locale): String {
    val m = minuteOfDay.coerceIn(0, 24 * 60 - 1)
    return LocalTime.of(m / 60, m % 60).format(
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).withDecimalStyle(DecimalStyle.of(locale)),
    )
}

/** User text inside a sentence of the other direction (an Arabic title in English, or the reverse) stays in one piece. */
fun bidi(text: String): String = android.text.BidiFormatter.getInstance().unicodeWrap(text)

/** "50%" in the reader's own digits. */
fun percentText(percent: Int, locale: Locale): String = java.text.NumberFormat.getPercentInstance(locale).format(percent / 100.0)

/** True when the locale shows times with AM/PM. */
fun uses12Hour(locale: Locale): Boolean =
    java.time.format.DateTimeFormatterBuilder.getLocalizedDateTimePattern(null, FormatStyle.SHORT, java.time.chrono.IsoChronology.INSTANCE, locale).contains('a')

/** Short hour label for the timeline gutter: "7 AM" or "07:00". */
fun formatHour(hour: Int, locale: Locale): String =
    LocalTime.of(hour.coerceIn(0, 23), 0).format(
        DateTimeFormatter.ofPattern(if (uses12Hour(locale)) "h a" else "HH:mm", locale).withDecimalStyle(DecimalStyle.of(locale)),
    )

/** Time without AM/PM, for tight spots like the "now" chip: "10:40". */
fun formatClockCompact(minuteOfDay: Int, locale: Locale): String {
    val m = minuteOfDay.coerceIn(0, 24 * 60 - 1)
    return LocalTime.of(m / 60, m % 60).format(
        DateTimeFormatter.ofPattern(if (uses12Hour(locale)) "h:mm" else "HH:mm", locale).withDecimalStyle(DecimalStyle.of(locale)),
    )
}

fun formatDate(date: LocalDate, locale: Locale, pattern: String = "EEE d MMM"): String =
    date.format(DateTimeFormatter.ofPattern(pattern, locale).withDecimalStyle(DecimalStyle.of(locale)))

fun dayShortName(day: DayOfWeek, locale: Locale): String = day.getDisplayName(TextStyle.SHORT, locale)

@Composable
fun clock(minuteOfDay: Int): String = formatClock(minuteOfDay, currentLocale())

@Composable
fun durationText(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h > 0 && m > 0 -> stringResource(R.string.duration_h_m, h, m)
        h > 0 -> stringResource(R.string.duration_h, h)
        else -> stringResource(R.string.duration_m, m)
    }
}

@Composable
fun categoryLabel(category: Category): String = stringResource(
    when (category) {
        Category.CODE -> R.string.category_code
        Category.STUDY -> R.string.category_study
        Category.WRITING -> R.string.category_writing
        Category.ADMIN -> R.string.category_admin
        Category.ERRAND -> R.string.category_errand
        Category.LEARNING -> R.string.category_learning
    },
)

fun categoryIcon(category: Category): ImageVector = when (category) {
    Category.CODE -> Icons.Outlined.Code
    Category.STUDY -> Icons.AutoMirrored.Outlined.MenuBook
    Category.WRITING -> Icons.Outlined.EditNote
    Category.ADMIN -> Icons.Outlined.Inbox
    Category.ERRAND -> Icons.Outlined.ShoppingCart
    Category.LEARNING -> Icons.Outlined.School
}

val breakIcon: ImageVector get() = Icons.Outlined.LocalCafe

@Composable
fun loadLabel(load: Int): String = stringResource(
    when (load) {
        1 -> R.string.load_low
        2 -> R.string.load_medium
        else -> R.string.load_high
    },
)

@Composable
fun anchorKindLabel(kind: AnchorKind): String = stringResource(
    when (kind) {
        AnchorKind.WORK -> R.string.anchor_work
        AnchorKind.SLEEP -> R.string.anchor_sleep
        AnchorKind.MEAL -> R.string.anchor_meal
        AnchorKind.MEETING -> R.string.anchor_meeting
        AnchorKind.COMMUTE -> R.string.anchor_commute
        AnchorKind.OTHER -> R.string.anchor_other
        AnchorKind.PRAYER -> R.string.anchor_prayer
    },
)

fun anchorIcon(kind: AnchorKind): ImageVector = when (kind) {
    AnchorKind.WORK -> Icons.Outlined.Work
    AnchorKind.SLEEP -> Icons.Outlined.Bedtime
    AnchorKind.MEAL -> Icons.Outlined.Restaurant
    AnchorKind.MEETING -> Icons.Outlined.Groups
    AnchorKind.COMMUTE -> Icons.Outlined.DirectionsCar
    AnchorKind.OTHER -> Icons.Outlined.Event
    AnchorKind.PRAYER -> Icons.Outlined.Mosque
}

@Composable
fun reasonLabel(reason: DeferReason): String = stringResource(
    when (reason) {
        DeferReason.OVER_CAPACITY -> R.string.reason_over_capacity
        DeferReason.HIGH_LOAD_CAP -> R.string.reason_high_load_cap
        DeferReason.PREREQ_UNMET -> R.string.reason_prereq
        DeferReason.WINDOW_EMPTY -> R.string.reason_window_empty
        DeferReason.TOO_LARGE -> R.string.reason_too_large
        DeferReason.NO_GAP -> R.string.reason_no_gap
        DeferReason.NONE -> R.string.reason_none
    },
)

@Composable
fun priorityName(priority: Int): String = stringResource(
    when (priority.coerceIn(1, 5)) {
        1 -> R.string.priority_1
        2 -> R.string.priority_2
        3 -> R.string.priority_3
        4 -> R.string.priority_4
        else -> R.string.priority_5
    },
)

/** Localised title for anchors; generated prayer anchors store a key like "prayer:FAJR". */
@Composable
fun anchorTitle(title: String): String {
    val block = com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerAnchors.blockOf(title) ?: return title
    return stringResource(prayerBlockLabel(block))
}

fun prayerBlockLabel(block: com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerBlock): Int = when (block) {
    com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerBlock.FAJR -> R.string.prayer_fajr
    com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerBlock.DHUHR -> R.string.prayer_dhuhr
    com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerBlock.ASR -> R.string.prayer_asr
    com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerBlock.MAGHRIB -> R.string.prayer_maghrib
    com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerBlock.ISHA -> R.string.prayer_isha
    com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerBlock.JUMUAH -> R.string.prayer_jumuah
    com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerBlock.SUHOOR -> R.string.prayer_suhoor
    com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerBlock.IFTAR -> R.string.prayer_iftar
    com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerBlock.TARAWEEH -> R.string.prayer_taraweeh
}

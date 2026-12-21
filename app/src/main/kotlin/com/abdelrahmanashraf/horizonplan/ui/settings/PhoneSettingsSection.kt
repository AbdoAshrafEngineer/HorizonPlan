package com.abdelrahmanashraf.horizonplan.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.domain.phone.PhoneSettings
import com.abdelrahmanashraf.horizonplan.ui.common.FitText
import com.abdelrahmanashraf.horizonplan.ui.common.Stepper
import com.abdelrahmanashraf.horizonplan.ui.common.durationText
import com.abdelrahmanashraf.horizonplan.ui.common.openUsageAccessSettings

/** Phone-time tracking: on/off, usage-access status, daily goal and what the planner does with it. */
@Composable
fun PhoneSettingsSection(settings: PhoneSettings, hasAccess: Boolean, onChange: (PhoneSettings) -> Unit) {
    val context = LocalContext.current
    // Google Play asks for a clear in-app explanation and a yes right before the system page.
    var explain by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    if (explain) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { explain = false },
            title = { Text(stringResource(R.string.phone_disclosure_title)) },
            text = { Text(stringResource(R.string.phone_disclosure_text)) },
            confirmButton = {
                TextButton(onClick = {
                    explain = false
                    onChange(settings.copy(enabled = true))
                    openUsageAccessSettings(context)
                }) { Text(stringResource(R.string.phone_disclosure_agree)) }
            },
            dismissButton = { TextButton(onClick = { explain = false }) { Text(stringResource(R.string.voice_online_deny)) } },
        )
    }
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Switchable(stringResource(R.string.phone_track), stringResource(R.string.phone_track_hint), settings.enabled) { on ->
                if (on && !hasAccess) explain = true else onChange(settings.copy(enabled = on))
            }
            if (!settings.enabled) return@Column
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (hasAccess) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = if (hasAccess) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
                )
                Text(
                    stringResource(if (hasAccess) R.string.phone_access_on else R.string.phone_access_off),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                )
                if (!hasAccess) TextButton(onClick = { explain = true }) { FitText(stringResource(R.string.phone_allow)) }
            }
            HorizontalDivider()
            Text(stringResource(R.string.phone_goal), style = MaterialTheme.typography.bodyLarge)
            Stepper(
                valueText = if (settings.dailyGoalMinutes == 0) stringResource(R.string.phone_goal_none) else durationText(settings.dailyGoalMinutes),
                onDecrease = { onChange(settings.copy(dailyGoalMinutes = (settings.dailyGoalMinutes - GOAL_STEP).coerceAtLeast(0))) },
                onIncrease = { onChange(settings.copy(dailyGoalMinutes = (settings.dailyGoalMinutes + GOAL_STEP).coerceAtMost(MAX_GOAL))) },
                canDecrease = settings.dailyGoalMinutes > 0,
                canIncrease = settings.dailyGoalMinutes < MAX_GOAL,
            )
            HorizontalDivider()
            Switchable(stringResource(R.string.phone_check_plan), stringResource(R.string.phone_check_plan_hint), settings.checkPlan) {
                onChange(settings.copy(checkPlan = it))
            }
            Switchable(stringResource(R.string.phone_reclaim_setting), stringResource(R.string.phone_reclaim_hint), settings.reclaim) {
                onChange(settings.copy(reclaim = it))
            }
            Text(stringResource(R.string.phone_privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Switchable(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

private const val GOAL_STEP = 15
private const val MAX_GOAL = 12 * 60

package com.abdelrahmanashraf.horizonplan.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.ui.common.FitText

/** Phone calendar as fixed blocks (read-only) + permission for "deadline at risk" / "replanned" alerts. */
@Composable
fun CalendarAlertsSection(useCalendar: Boolean, onUseCalendar: (Boolean) -> Unit) {
    val context = LocalContext.current
    fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    val calendarPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) onUseCalendar(true)
    }
    var alertsAllowed by remember {
        mutableStateOf(Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || granted(Manifest.permission.POST_NOTIFICATIONS))
    }
    val alertsPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { alertsAllowed = it }
    Column {
        ListItem(
            headlineContent = { Text(stringResource(R.string.calendar_use)) },
            supportingContent = { Text(stringResource(R.string.calendar_use_hint)) },
            trailingContent = {
                Switch(
                    checked = useCalendar && granted(Manifest.permission.READ_CALENDAR),
                    onCheckedChange = { on ->
                        when {
                            !on -> onUseCalendar(false)
                            granted(Manifest.permission.READ_CALENDAR) -> onUseCalendar(true)
                            else -> calendarPermission.launch(Manifest.permission.READ_CALENDAR)
                        }
                    },
                    modifier = Modifier.testTag("calendar_switch"),
                )
            },
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.alerts_title)) },
            supportingContent = { Text(stringResource(R.string.alerts_hint)) },
        )
        if (!alertsAllowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            OutlinedButton(
                onClick = { alertsPermission.launch(Manifest.permission.POST_NOTIFICATIONS) },
                modifier = Modifier.fillMaxWidth(),
            ) { FitText(stringResource(R.string.alerts_allow)) }
        }
    }
}

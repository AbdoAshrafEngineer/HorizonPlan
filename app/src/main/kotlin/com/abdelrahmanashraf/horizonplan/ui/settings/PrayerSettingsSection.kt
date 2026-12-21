@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.abdelrahmanashraf.horizonplan.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.LocationCity
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.data.location.DeviceLocation
import com.abdelrahmanashraf.horizonplan.domain.prayer.CalcMethod
import com.abdelrahmanashraf.horizonplan.domain.prayer.Cities
import com.abdelrahmanashraf.horizonplan.domain.prayer.City
import com.abdelrahmanashraf.horizonplan.domain.prayer.Prayer
import com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerAnchors
import com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerBlock
import com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerSettings
import com.abdelrahmanashraf.horizonplan.ui.common.FitText
import com.abdelrahmanashraf.horizonplan.ui.common.SegmentedChoice
import com.abdelrahmanashraf.horizonplan.ui.common.Stepper
import com.abdelrahmanashraf.horizonplan.ui.common.clock
import com.abdelrahmanashraf.horizonplan.ui.common.currentLocale
import com.abdelrahmanashraf.horizonplan.ui.common.durationText
import com.abdelrahmanashraf.horizonplan.ui.common.prayerBlockLabel
import java.time.LocalDate
import kotlinx.coroutines.launch

private fun methodLabel(method: CalcMethod): Int = when (method) {
    CalcMethod.AUTO -> R.string.method_auto
    CalcMethod.EGYPTIAN -> R.string.method_egyptian
    CalcMethod.UMM_AL_QURA -> R.string.method_umm_al_qura
    CalcMethod.MUSLIM_WORLD_LEAGUE -> R.string.method_mwl
    CalcMethod.DUBAI -> R.string.method_dubai
    CalcMethod.KUWAIT -> R.string.method_kuwait
    CalcMethod.QATAR -> R.string.method_qatar
    CalcMethod.KARACHI -> R.string.method_karachi
    CalcMethod.NORTH_AMERICA -> R.string.method_isna
}

private fun prayerLabel(prayer: Prayer): Int = prayerBlockLabel(PrayerBlock.valueOf(prayer.name))

@Composable
private fun cityName(city: City): String = if (currentLocale().language == "ar") city.nameAr else city.nameEn

/** "Prayer times" card on the Settings screen. Every change re-plans the week. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrayerSettingsSection(
    settings: PrayerSettings,
    onUpdate: ((PrayerSettings) -> PrayerSettings) -> Unit,
    onChooseCity: (City) -> Unit,
    onDeviceLocation: (Double, Double) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pickCity by rememberSaveable { mutableStateOf(false) }
    var locating by remember { mutableStateOf(false) }
    val failedText = stringResource(R.string.prayer_location_failed)

    fun locate() {
        locating = true
        scope.launch {
            val location = DeviceLocation.current(context)
            locating = false
            if (location != null) {
                onDeviceLocation(location.latitude, location.longitude)
            } else {
                Toast.makeText(context, failedText, Toast.LENGTH_LONG).show()
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) locate() else Toast.makeText(context, failedText, Toast.LENGTH_LONG).show()
    }

    Card(Modifier.fillMaxWidth(), colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.prayer_enable), style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(R.string.prayer_enable_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.enabled,
                    onCheckedChange = { on ->
                        if (on && settings.location == null) pickCity = true
                        onUpdate { it.copy(enabled = on) }
                    },
                    modifier = Modifier.testTag("prayer_switch"),
                )
            }
            if (!settings.enabled) return@Column

            // ---------------------------------------------------------- location
            val location = settings.location
            val place = when {
                location == null -> "—"
                location.name == Cities.MY_LOCATION_ID -> stringResource(R.string.prayer_my_location)
                else -> Cities.byId(location.name)?.let { cityName(it) } ?: location.name
            }
            Text(stringResource(R.string.prayer_city, place), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 12.dp))
            // Wraps to two lines on narrow phones instead of squeezing the second button.
            androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pickCity = true }) {
                    Icon(Icons.Outlined.LocationCity, contentDescription = null)
                    Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.prayer_choose_city))
                }
                FilledTonalButton(
                    onClick = {
                        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                        if (granted) locate() else permission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                    },
                    enabled = !locating,
                ) {
                    if (locating) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Outlined.MyLocation, contentDescription = null)
                    Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.prayer_use_location))
                }
            }

            // ---------------------------------------------------------- today's times with offsets
            val today = remember { LocalDate.now() }
            val times = remember(settings) { PrayerAnchors.times(today, settings) }
            if (times != null) {
                Text(stringResource(R.string.prayer_today), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp))
                Text(stringResource(R.string.prayer_adjust_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Prayer.entries.forEach { prayer ->
                    val offset = settings.offsets[prayer] ?: 0
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(prayerLabel(prayer)), modifier = Modifier.weight(1f))
                        Text(clock(times.of(prayer)), style = MaterialTheme.typography.titleMedium)
                        IconButton(onClick = { onUpdate { it.copy(offsets = it.offsets + (prayer to (offset - 1))) } }) {
                            Icon(Icons.Filled.Remove, contentDescription = stringResource(R.string.decrease_cd))
                        }
                        Text(if (offset == 0) "0" else stringResource(R.string.prayer_offset, offset), style = MaterialTheme.typography.labelSmall)
                        IconButton(onClick = { onUpdate { it.copy(offsets = it.offsets + (prayer to (offset + 1))) } }) {
                            Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.increase_cd))
                        }
                    }
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            // ---------------------------------------------------------- method & asr
            Text(stringResource(R.string.prayer_method), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CalcMethod.entries.forEach { method ->
                    FilterChip(
                        selected = settings.method == method,
                        onClick = { onUpdate { it.copy(method = method) } },
                        label = { Text(stringResource(methodLabel(method))) },
                    )
                }
            }
            Text(stringResource(R.string.prayer_asr_method), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
            SegmentedChoice(
                options = listOf(false, true),
                selected = settings.hanafiAsr,
                label = { stringResource(if (it) R.string.prayer_asr_hanafi else R.string.prayer_asr_standard) },
                onSelect = { h -> onUpdate { it.copy(hanafiAsr = h) } },
            )

            // ---------------------------------------------------------- which prayers & durations
            Text(stringResource(R.string.prayer_which), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Prayer.entries.forEach { prayer ->
                    FilterChip(
                        selected = prayer in settings.enabledPrayers,
                        onClick = {
                            onUpdate {
                                it.copy(enabledPrayers = if (prayer in it.enabledPrayers) it.enabledPrayers - prayer else it.enabledPrayers + prayer)
                            }
                        },
                        label = { Text(stringResource(prayerLabel(prayer))) },
                    )
                }
                FilterChip(
                    selected = settings.jumuahEnabled,
                    onClick = { onUpdate { it.copy(jumuahEnabled = !it.jumuahEnabled) } },
                    label = { Text(stringResource(R.string.prayer_jumuah)) },
                )
            }
            MinutesRow(stringResource(R.string.prayer_before, durationText(settings.beforeMinutes)), settings.beforeMinutes, 0, 30) { v -> onUpdate { it.copy(beforeMinutes = v) } }
            MinutesRow(stringResource(R.string.prayer_length, durationText(settings.prayerMinutes)), settings.prayerMinutes, 5, 40) { v -> onUpdate { it.copy(prayerMinutes = v) } }
            MinutesRow(stringResource(R.string.prayer_after, durationText(settings.afterMinutes)), settings.afterMinutes, 0, 30) { v -> onUpdate { it.copy(afterMinutes = v) } }
            if (settings.jumuahEnabled) {
                MinutesRow(stringResource(R.string.prayer_jumuah_length, durationText(settings.jumuahMinutes)), settings.jumuahMinutes, 20, 90) { v -> onUpdate { it.copy(jumuahMinutes = v) } }
            }

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            // ---------------------------------------------------------- ramadan
            ToggleRow(stringResource(R.string.prayer_ramadan), settings.ramadanEnabled) { on -> onUpdate { it.copy(ramadanEnabled = on) } }
            if (settings.ramadanEnabled) {
            ToggleRow(stringResource(R.string.prayer_suhoor_toggle, durationText(settings.suhoorMinutes)), settings.suhoorEnabled) { on -> onUpdate { it.copy(suhoorEnabled = on) } }
            ToggleRow(stringResource(R.string.prayer_iftar_toggle, durationText(settings.iftarMinutes)), settings.iftarEnabled) { on -> onUpdate { it.copy(iftarEnabled = on) } }
            ToggleRow(stringResource(R.string.prayer_taraweeh_toggle, durationText(settings.taraweehMinutes)), settings.taraweehEnabled) { on -> onUpdate { it.copy(taraweehEnabled = on) } }
            ToggleRow(stringResource(R.string.prayer_lower_cap), settings.ramadanLowerCap) { on -> onUpdate { it.copy(ramadanLowerCap = on) } }
            }
        }
    }

    if (pickCity) {
        CityPickerDialog(
            onDismiss = { pickCity = false },
            onPick = {
                pickCity = false
                onChooseCity(it)
            },
        )
    }
}

@Composable
private fun MinutesRow(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Stepper(
            valueText = durationText(value),
            onDecrease = { onChange((value - 5).coerceAtLeast(min)) },
            onIncrease = { onChange((value + 5).coerceAtMost(max)) },
            canDecrease = value > min,
            canIncrease = value < max,
        )
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun CityPickerDialog(onDismiss: () -> Unit, onPick: (City) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val results = remember(query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) Cities.all else Cities.all.filter { it.nameEn.lowercase().contains(q) || it.nameAr.contains(q) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.prayer_choose_city)) },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.prayer_search)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.heightIn(max = minOf(360, androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp / 2).dp)) {
                    items(results, key = { it.id }) { city ->
                        ListItem(
                            headlineContent = { Text(cityName(city)) },
                            supportingContent = { Text(city.countryCode) },
                            modifier = Modifier.clickable { onPick(city) },
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { FitText(stringResource(R.string.cancel)) } },
    )
}

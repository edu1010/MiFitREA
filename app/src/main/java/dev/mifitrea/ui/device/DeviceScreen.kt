package dev.mifitrea.ui.device

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mifitrea.R
import dev.mifitrea.ui.band.BandPanel

/**
 * Device tab: read-only link status, real shortcuts and local preferences.
 *
 * The preferences are stored on this phone only and are labelled as pending: nothing is sent to the band.
 * The tab host supplies the system bars and the bottom navigation, so this screen adds only its own title.
 * Back closes an open section before it reaches the host.
 */
@Composable
fun DeviceScreen(
    onWorkouts: () -> Unit,
    onSync: () -> Unit,
    onFaces: () -> Unit,
    modifier: Modifier = Modifier,
    prefs: DevicePreferences = rememberDevicePreferences(),
    band: @Composable () -> Unit = { BandPanel() },
) {
    val settings = remember(prefs) { DeviceSettingsState(prefs) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val open = DeviceSection.fromId(openId)

    BackHandler(enabled = open != null) { openId = null }

    Surface(modifier = modifier.fillMaxSize()) {
        key(open) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (open == null) {
                    Overview(onWorkouts, onSync, onFaces, band) { openId = it.id }
                } else {
                    SectionPage(open, settings) { openId = null }
                }
            }
        }
    }
}

@Composable
private fun rememberDevicePreferences(): DevicePreferences {
    val app = LocalContext.current.applicationContext
    return remember(app) { SharedDevicePreferences(app) }
}

@Composable
private fun Overview(
    onWorkouts: () -> Unit,
    onSync: () -> Unit,
    onFaces: () -> Unit,
    band: @Composable () -> Unit,
    onOpen: (DeviceSection) -> Unit,
) {
    Heading(R.string.device_title, MaterialTheme.typography.headlineMedium)
    band()
    Button(onSync, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("device_sync")) {
        Text(stringResource(R.string.device_sync))
    }
    FilledTonalButton(onFaces, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("device_faces")) {
        Text(stringResource(R.string.device_faces))
    }
    FilledTonalButton(onWorkouts, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("device_workouts")) {
        Text(stringResource(R.string.device_workouts))
    }
    Heading(R.string.device_preferences, MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.device_local_note), style = MaterialTheme.typography.bodyMedium)
    DeviceSection.entries.forEach { section ->
        Surface(
            onClick = { onOpen(section) },
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("device_section_${section.id}"),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(section.title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(section.summary), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun SectionPage(section: DeviceSection, settings: DeviceSettingsState, onBack: () -> Unit) {
    TextButton(onBack, Modifier.heightIn(min = 48.dp).testTag("device_back")) {
        Text(stringResource(R.string.device_back))
    }
    Heading(section.title, MaterialTheme.typography.headlineMedium)
    if (section == DeviceSection.ABOUT) {
        About()
        ParitySectionExtras(section.id)
        return
    }
    Text(stringResource(R.string.device_section_note), style = MaterialTheme.typography.bodyMedium)
    if (settings.saveFailed) {
        Text(
            stringResource(R.string.device_save_failed),
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    section.settings.forEach { setting ->
        when (setting) {
            is ToggleSetting -> ToggleRow(setting, settings)
            is TimeSetting -> TimeRow(setting, settings)
            is ChoiceSetting -> ChoiceRow(setting, settings)
        }
    }
    ParitySectionExtras(section.id)
}

@Composable
private fun ToggleRow(setting: ToggleSetting, settings: DeviceSettingsState) {
    val on = settings.toggle(setting)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag("device_setting_${setting.key}")
            .toggleable(value = on, role = Role.Switch) { settings.setToggle(setting, it) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(setting.title), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.width(12.dp))
        Switch(checked = on, onCheckedChange = null)
    }
}

@Composable
private fun TimeRow(setting: TimeSetting, settings: DeviceSettingsState) {
    val minutes = settings.time(setting)
    val name = stringResource(setting.title)
    val label = stringResource(R.string.device_time_label, name, formatMinutes(minutes))
    Column(Modifier.fillMaxWidth().testTag("device_setting_${setting.key}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TimeButton(R.string.device_hour_less_button, stringResource(R.string.device_hour_less, name), Modifier.weight(1f)) {
                settings.setTime(setting, stepHour(minutes, -1))
            }
            TimeButton(R.string.device_hour_more_button, stringResource(R.string.device_hour_more, name), Modifier.weight(1f)) {
                settings.setTime(setting, stepHour(minutes, 1))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TimeButton(R.string.device_minute_less_button, stringResource(R.string.device_minute_less, name), Modifier.weight(1f)) {
                settings.setTime(setting, stepMinute(minutes, -1))
            }
            TimeButton(R.string.device_minute_more_button, stringResource(R.string.device_minute_more, name), Modifier.weight(1f)) {
                settings.setTime(setting, stepMinute(minutes, 1))
            }
        }
    }
}

@Composable
private fun TimeButton(text: Int, description: String, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp).semantics { contentDescription = description },
    ) {
        Text(stringResource(text))
    }
}

@Composable
private fun ChoiceRow(setting: ChoiceSetting, settings: DeviceSettingsState) {
    val selected = settings.choice(setting)
    Column(Modifier.fillMaxWidth().testTag("device_setting_${setting.key}")) {
        Text(stringResource(setting.title), style = MaterialTheme.typography.bodyLarge)
        Column(Modifier.selectableGroup()) {
            setting.options.forEachIndexed { index, option ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .selectable(selected = index == selected, role = Role.RadioButton) {
                            settings.setChoice(setting, index)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = index == selected, onClick = null)
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(option))
                }
            }
        }
    }
}

/** Facts this app has not read from the band are shown as such, never as zero. */
@Composable
private fun About() {
    InfoRow(R.string.device_about_model, stringResource(R.string.band_device))
    InfoRow(R.string.device_about_firmware, stringResource(R.string.device_about_not_read))
    InfoRow(R.string.device_about_battery, stringResource(R.string.device_about_not_read))
    InfoRow(R.string.device_about_charge, stringResource(R.string.device_about_not_available))
    InfoRow(R.string.device_about_sync, stringResource(R.string.device_about_not_available))
    Text(stringResource(R.string.device_about_note), style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun InfoRow(label: Int, value: String) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Heading(text: Int, style: androidx.compose.ui.text.TextStyle) {
    Text(stringResource(text), style = style, modifier = Modifier.semantics { heading() })
}

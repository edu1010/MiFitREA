package dev.mifitrea.ui.device

import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mifitrea.R

/**
 * An action that depends on the band. It is never enabled: the button only names the action and the
 * line under it says why nothing happens. Nothing is sent and no success is ever shown.
 */
@Composable
internal fun ParityPendingAction(tag: String, title: Int, reason: Int) {
    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(title))
        }
        Text(stringResource(R.string.parity_pending_prefix, stringResource(reason)), style = MaterialTheme.typography.bodySmall)
    }
}

/** Extra content of a section page, by section id. Sections without extras draw nothing. */
@Composable
internal fun ParitySectionExtras(sectionId: String) {
    when (sectionId) {
        DeviceSection.NOTIFICATIONS.id -> {
            ParitySubheading(R.string.parity_notif_title)
            ParityPendingAction("parity_notif_apps", R.string.parity_notif_apps, R.string.parity_notif_apps_reason)
        }
        DeviceSection.APPS.id -> {
            ParitySubheading(R.string.parity_apps_title)
            ParityPendingAction("parity_apps_send_alarms", R.string.parity_apps_send_alarms, R.string.parity_apps_send_alarms_reason)
            ParityPendingAction("parity_apps_reorder", R.string.parity_apps_reorder, R.string.parity_apps_reorder_reason)
            ParityPendingAction("parity_apps_music", R.string.parity_apps_music, R.string.parity_apps_music_reason)
        }
        DeviceSection.SYSTEM.id -> {
            ParitySubheading(R.string.parity_system_title)
            ParityPendingAction("parity_system_find", R.string.parity_system_find, R.string.parity_system_find_reason)
        }
        DeviceSection.ABOUT.id -> ParityAboutMore()
    }
}

@Composable
private fun ParitySubheading(title: Int) {
    Text(stringResource(title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
}

/** F40 and F41: versions, help, security and unlinking. Unlinking is shown and not executable. */
@Composable
private fun ParityAboutMore() {
    val context = LocalContext.current
    val appVersion = remember(context) {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }
    ParitySubheading(R.string.parity_more_title)
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag("parity_more_app_version")) {
        Text(stringResource(R.string.parity_more_app_version), style = MaterialTheme.typography.labelLarge)
        Text(appVersion ?: stringResource(R.string.parity_more_unknown), style = MaterialTheme.typography.bodyLarge)
    }
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag("parity_more_band_version")) {
        Text(stringResource(R.string.parity_more_band_version), style = MaterialTheme.typography.labelLarge)
        Text(stringResource(R.string.parity_more_band_not_read), style = MaterialTheme.typography.bodyLarge)
    }
    Text(stringResource(R.string.parity_more_help), style = MaterialTheme.typography.bodyMedium)
    ParitySubheading(R.string.parity_security_title)
    ParityPendingAction("parity_security_lock", R.string.parity_security_lock, R.string.parity_security_lock_reason)
    ParitySubheading(R.string.parity_pairing_title)
    ParityPendingAction("parity_unlink", R.string.parity_unlink, R.string.parity_unlink_reason)
}

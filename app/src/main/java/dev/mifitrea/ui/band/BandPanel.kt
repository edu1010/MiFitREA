package dev.mifitrea.ui.band

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.mifitrea.R
import dev.mifitrea.data.band.BandLinkMonitor
import dev.mifitrea.data.band.BandLinkState
import dev.mifitrea.data.band.BandReadState
import dev.mifitrea.data.band.BandStandardReader
import dev.mifitrea.data.band.BandStandardResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

@Composable
internal fun BandPanel() {
    val app = LocalContext.current.applicationContext
    var generation by remember { mutableIntStateOf(0) }
    var denied by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        denied = !allowed
        generation++
    }
    key(generation) {
        val monitor = remember(app) { BandLinkMonitor(app).observe() }
        val state by monitor.collectAsStateWithLifecycle(
            initialValue = null, minActiveState = Lifecycle.State.RESUMED,
        )
        BandStatus(state, denied) {
            if (state == BandLinkState.PERMISSION_REQUIRED && Build.VERSION.SDK_INT >= 31) {
                permission.launch(Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                generation++
            }
        }
    }
}

@Composable
internal fun BandStatus(state: BandLinkState?, denied: Boolean, onAction: () -> Unit) {
    val message = when (state) {
        null -> R.string.band_checking
        BandLinkState.UNSUPPORTED -> R.string.band_unsupported
        BandLinkState.PERMISSION_REQUIRED -> if (denied) R.string.band_denied else R.string.band_permission
        BandLinkState.OFF -> R.string.band_off
        BandLinkState.NOT_FOUND -> R.string.band_missing
        BandLinkState.BONDED -> R.string.band_bonded
        BandLinkState.CONNECTED -> R.string.band_connected
        BandLinkState.DISCONNECTED -> R.string.band_disconnected
        BandLinkState.AMBIGUOUS -> R.string.band_ambiguous
        BandLinkState.UNAVAILABLE -> R.string.band_unavailable
    }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (state == BandLinkState.CONNECTED) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.band_device), style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                stringResource(message), style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Text(stringResource(R.string.band_scope), style = MaterialTheme.typography.bodyMedium)
            if (state == BandLinkState.CONNECTED) {
                val app = LocalContext.current.applicationContext
                val reader = remember(app) { BandStandardReader(app) }
                DirectRead { reader.read() }
            }
            if (state == BandLinkState.PERMISSION_REQUIRED) {
                Button(onAction, Modifier.fillMaxWidth()) { Text(stringResource(R.string.band_check)) }
            } else if (state != null && state != BandLinkState.UNSUPPORTED) {
                FilledTonalButton(onAction, Modifier.fillMaxWidth()) { Text(stringResource(R.string.band_refresh)) }
            }
        }
    }
}

@Composable
internal fun DirectRead(read: suspend () -> BandStandardResult) {
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<Job?>(null) }
    var result by remember { mutableStateOf<BandStandardResult?>(null) }
    LifecycleResumeEffect(Unit) {
        onPauseOrDispose {
            pending?.cancel()
            pending = null
            result = null
        }
    }
    val busy = pending?.isActive == true
    Button(
        onClick = {
            if (pending?.isActive != true) {
                result = null
                pending = scope.launch {
                    val value = read()
                    ensureActive()
                    result = value
                }
            }
        },
        enabled = !busy || result != null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(if (busy && result == null) R.string.band_reading else R.string.band_read))
    }
    result?.let { value ->
        val text = when (value.state) {
            BandReadState.NO_LE_LINK -> stringResource(R.string.band_no_le)
            BandReadState.PERMISSION_REQUIRED -> stringResource(R.string.band_denied)
            BandReadState.UNAVAILABLE -> stringResource(R.string.band_read_error)
            BandReadState.TIMEOUT -> stringResource(R.string.band_timeout)
            BandReadState.SUCCESS -> {
                val battery = value.batteryPercent?.let { stringResource(R.string.band_level, it) }
                    ?: stringResource(R.string.band_no_level)
                val yes = stringResource(R.string.band_present)
                val no = stringResource(R.string.band_not_present)
                stringResource(
                    R.string.band_result, battery,
                    if (value.hasHeartRateService) yes else no,
                    if (value.hasFitnessMachineService) yes else no,
                )
            }
        }
        Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

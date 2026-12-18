package dev.mifitrea.ui.home

import android.app.LocaleManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.LocaleList
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mifitrea.R
import dev.mifitrea.domain.WorkoutSession
import dev.mifitrea.domain.scale.ScaleReading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AppSettings(
    onSync: () -> Unit,
    sessions: List<WorkoutSession>,
    readings: List<ScaleReading>,
    available: Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableIntStateOf(0) }
    var pending by remember { mutableStateOf<Pair<List<WorkoutSession>, List<ScaleReading>>?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val snapshot = pending
        pending = null
        if (uri != null && snapshot != null) {
            status = R.string.home_exporting
            scope.launch {
                status = try {
                    withContext(Dispatchers.IO) {
                        val file = checkNotNull(context.contentResolver.openOutputStream(uri, "wt"))
                        file.bufferedWriter().use { writer ->
                            writer.write(localReport(snapshot.first, snapshot.second).toString(2))
                        }
                    }
                    R.string.home_saved
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    R.string.home_error
                }
            }
        } else if (uri != null) status = R.string.home_error
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(stringResource(R.string.nav_settings), style = MaterialTheme.typography.headlineMedium)
        SettingsSection(R.string.home_connections) {
            Text(stringResource(R.string.home_connections_body))
            Button(onClick = onSync) { Text(stringResource(R.string.sync_start)) }
            OutlinedButton(onClick = {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                if (runCatching { context.startActivity(intent) }.isFailure) status = R.string.home_error
            }) { Text(stringResource(R.string.home_permissions)) }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            SettingsSection(R.string.home_language) {
                val manager = context.getSystemService(LocaleManager::class.java)
                val current = manager?.applicationLocales?.get(0)?.language
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("" to R.string.home_auto, "es" to R.string.home_es, "en" to R.string.home_en).forEach { (tag, id) ->
                        FilterChip(
                            selected = tag == current.orEmpty(),
                            onClick = { manager?.applicationLocales = LocaleList.forLanguageTags(tag) },
                            label = { Text(stringResource(id)) },
                        )
                    }
                }
            }
        }
        SettingsSection(R.string.home_export) {
            Text(stringResource(R.string.home_preview, sessions.size, readings.size))
            Text(stringResource(R.string.home_export_body))
            OutlinedButton(
                enabled = available && pending == null && status != R.string.home_exporting &&
                    (sessions.isNotEmpty() || readings.isNotEmpty()),
                onClick = {
                    pending = sessions to readings
                    status = 0
                    try {
                        save.launch("MiFitREA.json")
                    } catch (_: android.content.ActivityNotFoundException) {
                        pending = null
                        status = R.string.home_error
                    }
                },
            ) { Text(stringResource(R.string.home_save)) }
            if (status != 0) Text(stringResource(status))
        }
        Text(stringResource(R.string.sync_policy_body), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SettingsSection(title: Int, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleLarge)
            content()
        }
    }
}

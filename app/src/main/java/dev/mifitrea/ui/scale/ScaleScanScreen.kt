package dev.mifitrea.ui.scale

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.mifitrea.R
import dev.mifitrea.data.scale.*
import dev.mifitrea.data.scaleprotocol.BiologicalSex
import dev.mifitrea.data.scaleprotocol.BindKey
import dev.mifitrea.data.scaleprotocol.BodyProfile
import dev.mifitrea.data.scaleprotocol.strict.S400WeighingStatus
import dev.mifitrea.domain.scale.ScaleReading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun ScaleScanScreen(
    onExit: () -> Unit,
    save: suspend (ScaleReading) -> SaveReading,
    scanner: ScaleScan? = null,
) {
    val context = LocalContext.current.applicationContext
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val alreadySecure = (window?.attributes?.flags ?: 0) and flag != 0
        window?.addFlags(flag)
        onDispose { if (!alreadySecure) window?.clearFlags(flag) }
    }
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var outcome by remember { mutableStateOf<ScanOutcome?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableIntStateOf(0) }
    var granted by remember { mutableStateOf(false) }
    val permissions = remember {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    }
    fun hasPermissions() = permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = hasPermissions()
        if (!granted) message = R.string.scan_permission
    }
    LifecycleResumeEffect(Unit) {
        granted = hasPermissions()
        onPauseOrDispose {
            job?.cancel()
            job = null
            secret = ""
            address = ""
            outcome = null
        }
    }

    BackHandler { if (!saving) onExit() }
    val result = outcome
    val scroll = rememberScrollState()
    LaunchedEffect(result, message, job) { scroll.scrollTo(0) }
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().imePadding().verticalScroll(scroll).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.scan_title), style = MaterialTheme.typography.headlineSmall)
            if (message != 0) Text(stringResource(message))
            when {
                saving -> LinearProgressIndicator(Modifier.fillMaxWidth())
                message == R.string.scan_saved || message == R.string.scan_same -> Unit
                job != null -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(R.string.scan_listening))
                }
                result is ScanOutcome.Preview -> ReviewWeighing(result) { reading ->
                    if (!saving) {
                        saving = true
                        scope.launch {
                            try {
                                message = when (save(reading)) {
                                    SaveReading.UNCHANGED -> R.string.scan_same
                                    SaveReading.CONFLICT -> R.string.scan_conflict
                                    else -> R.string.scan_saved
                                }
                                outcome = null
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                message = R.string.home_scale_save_error
                            } finally {
                                saving = false
                            }
                        }
                    }
                }
                result is ScanOutcome.Signal -> Text(stringResource(
                    R.string.scan_signal, result.version, "0x%04X".format(result.productId), result.bytes,
                    stringResource(if (result.encrypted) R.string.scan_encrypted else R.string.scan_plain),
                ))
                result is ScanOutcome.Issue -> {
                    Text(stringResource(result.text()))
                    TextButton(onClick = { outcome = null; granted = hasPermissions() }) {
                        Text(stringResource(R.string.scan_retry))
                    }
                }
                Build.VERSION.SDK_INT < 31 -> Text(stringResource(R.string.scan_old))
                else -> {
                    Text(stringResource(R.string.scan_privacy))
                    if (!granted) {
                        Button(onClick = { message = 0; request.launch(permissions) }) {
                            Text(stringResource(R.string.scan_grant))
                        }
                    } else {
                        OutlinedTextField(address, { address = it.take(20) }, singleLine = true,
                            label = { Text(stringResource(R.string.scan_mac)) }, modifier = Modifier.testTag("scale_address"))
                        OutlinedTextField(secret, { secret = it.filterNot(Char::isWhitespace) }, modifier = Modifier.testTag("scale_key"),
                            label = { Text(stringResource(R.string.scan_key)) }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                            visualTransformation = PasswordVisualTransformation())
                        Button(
                            modifier = Modifier.testTag("scale_listen"),
                            enabled = scaleAddress(address) != null &&
                                (secret.isEmpty() || secret.matches(Regex("[A-Fa-f0-9]{32}"))),
                            onClick = {
                                if (job != null) return@Button
                                val key = if (secret.isEmpty()) null else BindKey.fromHex(secret) ?: return@Button
                                secret = ""
                                val target = address
                                address = ""
                                message = 0
                                val read = scope.launch(start = CoroutineStart.LAZY) {
                                    try {
                                        outcome = (scanner ?: ScaleScan(AndroidScaleRadio(context))).receive(target, key)
                                    } finally {
                                        job = null
                                    }
                                }
                                read.invokeOnCompletion { key?.wipe() }
                                job = read
                                read.start()
                            },
                        ) { Text(stringResource(R.string.scan_start)) }
                    }
                }
            }
            OutlinedButton(onClick = onExit, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (message != 0 || result is ScanOutcome.Signal) R.string.scan_done else R.string.scan_cancel))
            }
        }
    }
}

@Composable
private fun ReviewWeighing(preview: ScanOutcome.Preview, onSave: (ScaleReading) -> Unit) {
    var estimate by remember { mutableStateOf(false) }
    var sex by remember { mutableStateOf<BiologicalSex?>(null) }
    var age by remember { mutableStateOf("") }
    var height by remember { mutableStateOf("") }
    val m = preview.measurement
    Text(stringResource(R.string.scan_review, m.profile), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.scan_note))
    if (m.status == S400WeighingStatus.COMPLETE) {
        Row {
            Text(stringResource(R.string.scan_estimate), Modifier.weight(1f))
            Switch(checked = estimate, onCheckedChange = { estimate = it })
        }
    }
    if (estimate) {
        OutlinedTextField(height, { height = it.take(6) }, label = { Text(stringResource(R.string.scan_height)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
        OutlinedTextField(age, { age = it.take(3) }, label = { Text(stringResource(R.string.scan_age)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BiologicalSex.entries.forEach { option ->
                FilterChip(sex == option, { sex = option }, label = {
                    Text(stringResource(if (option == BiologicalSex.FEMALE) R.string.scan_female else R.string.scan_male))
                })
            }
        }
    }
    val reading = remember(estimate, sex, height, age, preview) {
        try {
            preview.reading(if (!estimate) null else BodyProfile(
                height.replace(',', '.').toDouble(), age.toInt(), requireNotNull(sex),
            ))
        } catch (_: IllegalArgumentException) { null }
    }
    if (reading == null) Text(stringResource(R.string.scan_invalid))
    val shown = reading ?: preview.reading(null)
    Text(formatDateTime(shown.at, shown.zone, scaleLocale()))
    shown.values.forEach { (metric, value) ->
        LabelValue(metricName(metric), valueTextOf(metric, value, WeightUnit.KG),
            note = if (metric in shown.calculated) stringResource(R.string.scale_calculated) else null)
    }
    Button(onClick = { reading?.let(onSave) }, enabled = reading != null, modifier = Modifier.testTag("scale_confirm")) {
        Text(stringResource(R.string.scan_save))
    }
}

private fun ScanOutcome.Issue.text() = when (this) {
    ScanOutcome.Issue.PERMISSION -> R.string.scan_permission
    ScanOutcome.Issue.UNAVAILABLE -> R.string.scan_unavailable
    ScanOutcome.Issue.TIMEOUT -> R.string.scan_timeout
    ScanOutcome.Issue.AUTH -> R.string.scan_auth
    ScanOutcome.Issue.FORMAT -> R.string.scan_format
    ScanOutcome.Issue.CONFLICT -> R.string.scan_conflict
    ScanOutcome.Issue.CLOCK -> R.string.scan_clock
    ScanOutcome.Issue.PARTIAL -> R.string.scan_partial
}

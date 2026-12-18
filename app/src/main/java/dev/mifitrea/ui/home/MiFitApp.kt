package dev.mifitrea.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.compose.ui.platform.LocalContext
import dev.mifitrea.R
import dev.mifitrea.data.health.HealthRepository
import dev.mifitrea.data.health.UnavailableBandHealthSource
import dev.mifitrea.data.local.RoomWorkoutStore
import dev.mifitrea.data.scale.ScaleStore
import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.scale.ScaleDemo
import dev.mifitrea.ui.device.DeviceScreen
import dev.mifitrea.ui.faces.FacesScreen
import dev.mifitrea.ui.flow.WorkoutsRoute
import dev.mifitrea.ui.flow.WorkoutsViewModel
import dev.mifitrea.ui.health.HealthScreen
import dev.mifitrea.ui.importflow.ImportRoute
import dev.mifitrea.ui.scale.ScaleScreen
import dev.mifitrea.ui.scale.ScaleScanScreen
import java.time.LocalDate
import java.time.ZoneId

internal enum class Tab(val title: Int) {
    HEALTH(R.string.nav_health), TRAINING(R.string.nav_training), BAND(R.string.nav_band),
    SCALE(R.string.nav_scale), SETTINGS(R.string.nav_settings),
}

@Composable
internal fun MiFitApp(store: RoomWorkoutStore) {
    val context = LocalContext.current.applicationContext
    val workouts = viewModel<WorkoutsViewModel>(
        factory = viewModelFactory { initializer { WorkoutsViewModel(store) } },
    )
    val scale = viewModel<ScaleViewModel>(
        factory = viewModelFactory { initializer { ScaleViewModel(ScaleStore.open(context)) } },
    )
    val health = viewModel<HealthViewModel>(
        factory = viewModelFactory { initializer { HealthViewModel(HealthRepository.open(context), UnavailableBandHealthSource()) } },
    )
    val data by scale.state.collectAsStateWithLifecycle()
    val series by health.state.collectAsStateWithLifecycle()
    val activity by workouts.state.collectAsStateWithLifecycle()
    val holder = rememberSaveableStateHolder()
    var tab by rememberSaveable { mutableStateOf(Tab.TRAINING) }
    var sync by rememberSaveable { mutableStateOf(false) }
    var faces by rememberSaveable { mutableStateOf(false) }
    var scan by remember { mutableStateOf(false) }
    val openSync = { sync = true }
    val training = { tab = Tab.TRAINING }
    val openScale = { tab = Tab.SCALE }
    BackHandler(enabled = tab != Tab.TRAINING && !sync && !faces && !scan, onBack = training)
    if (scan) {
        ScaleScanScreen(onExit = { scan = false }, save = { ScaleStore.open(context).save(it) })
        return
    }
    if (sync) {
        ImportRoute(store) {
            sync = false
            workouts.retryRead()
        }
        return
    }
    if (faces) {
        val close = { faces = false }
        BackHandler(onBack = close)
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.safeDrawingPadding()) { FacesScreen(onBack = close) }
        }
        return
    }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                holder.SaveableStateProvider(tab.name) {
                    when (tab) {
                        Tab.TRAINING -> WorkoutsRoute(store, onSync = openSync)
                        Tab.HEALTH -> {
                            val actual = remember(activity.sessions) {
                                activity.sessions.filter { it.source.provenance != Provenance.DEMO && it.duplicateOf == null }
                            }
                            Column {
                                if (data.failed || activity.historyUnavailable || series.failed) {
                                    ReadError { scale.reload(); workouts.retryRead(); health.reload() }
                                }
                                HealthScreen(actual, data.history, openScale, training, Modifier.weight(1f), data = series.data)
                            }
                        }
                        Tab.BAND -> DeviceScreen(training, openSync, { faces = true })
                        Tab.SCALE -> Column {
                            if (data.failed) ReadError(scale::reload)
                            if (data.writeFailed) Text(
                                stringResource(R.string.home_scale_save_error), Modifier.padding(12.dp),
                                color = MaterialTheme.colorScheme.error,
                            )
                            if (data.saving || data.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                            val rows = if (data.demo) remember {
                                ScaleDemo.readings(LocalDate.now(), ZoneId.systemDefault())
                            } else data.history
                            ScaleScreen(rows, data.demo, scale::demo, scale::add, Modifier.weight(1f),
                                onScan = { scan = true }, manualSaveFailed = data.writeFailed)
                        }
                        Tab.SETTINGS -> AppSettings(
                            openSync, activity.sessions.filter { it.source.provenance != Provenance.DEMO && it.isCanonical },
                            data.history, !activity.historyUnavailable && !data.failed && !data.loading && !activity.loading,
                        )
                    }
                }
            }
            MainNavigation(tab) { tab = it }
        }
    }
}

@Composable
private fun ReadError(retry: () -> Unit) {
    TextButton(onClick = retry) { Text(stringResource(R.string.home_retry)) }
}

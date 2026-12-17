package dev.mifitrea.ui.flow

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.mifitrea.domain.WorkoutStore
import dev.mifitrea.domain.Provenance
import dev.mifitrea.data.local.RoomWorkoutStore
import dev.mifitrea.ui.importflow.ImportRoute
import dev.mifitrea.ui.workouts.WorkoutsScreen

/**
 * Workouts screen connected to [store]. Call it inside the app theme.
 *
 * The ViewModel outlives configuration changes and keeps the first [store] it received, so pass an
 * application-wide instance.
 */
@Composable
fun WorkoutsRoute(store: WorkoutStore, enableImport: Boolean = false, onSync: (() -> Unit)? = null) {
    val model = viewModel<WorkoutsViewModel>(
        factory = viewModelFactory { initializer { WorkoutsViewModel(store) } },
    )
    val state by model.state.collectAsStateWithLifecycle()
    var reviewing by rememberSaveable { mutableStateOf(false) }
    val importAction: (() -> Unit)? = if (enableImport && store is RoomWorkoutStore) {
        if (reviewing) {
            ImportRoute(store) {
                reviewing = false
                model.retryRead()
            }
            return
        }
        { reviewing = true }
    } else null

    if (state.loading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }
    val real = state.sessions.filter { it.source.provenance != Provenance.DEMO }
    WorkoutsScreen(
        sessions = real.ifEmpty { state.sessions },
        lastCompletedAt = state.lastCompletedAt,
        syncing = state.syncing,
        report = state.report,
        onSyncDemo = model::syncDemo,
        historyUnavailable = state.historyUnavailable,
        readingHistory = state.readingHistory,
        onRetryRead = model::retryRead,
        onSync = onSync ?: importAction,
    )
}

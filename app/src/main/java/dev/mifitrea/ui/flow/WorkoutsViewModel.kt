package dev.mifitrea.ui.flow

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.mifitrea.domain.DemoWorkoutSource
import dev.mifitrea.domain.SyncEngine
import dev.mifitrea.domain.SyncError
import dev.mifitrea.domain.SyncReport
import dev.mifitrea.domain.SyncStatus
import dev.mifitrea.domain.WorkoutSession
import dev.mifitrea.domain.WorkoutSource
import dev.mifitrea.domain.WorkoutStore
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class WorkoutsUiState(
    /** True until the saved history has been read once, so an empty history is not shown too early. */
    val loading: Boolean = true,
    /** Every stored session, duplicates included. A failed read keeps the previous list. */
    val sessions: List<WorkoutSession> = emptyList(),
    val lastCompletedAt: Instant? = null,
    val syncing: Boolean = false,
    /** Outcome of the latest load in this process. Carries codes and counts, never exception text. */
    val report: SyncReport? = null,
    /** The latest read of the store failed; [sessions] and [lastCompletedAt] may be out of date. */
    val historyUnavailable: Boolean = false,
    /** A retry of the read is running. */
    val readingHistory: Boolean = false,
)

/**
 * Holds the saved workouts and runs the demo load on request. Opening it only reads the store:
 * [source] is used exclusively from [syncDemo].
 */
internal class WorkoutsViewModel(
    private val store: WorkoutStore,
    private val source: WorkoutSource = DemoWorkoutSource(),
    private val engine: SyncEngine = SyncEngine(store),
) : ViewModel() {
    private val mutableState = MutableStateFlow(WorkoutsUiState())
    val state: StateFlow<WorkoutsUiState> = mutableState.asStateFlow()

    /** Keeps the initial read and a load from overlapping, so older data never replaces newer. */
    private val storeAccess = Mutex()

    init {
        viewModelScope.launch {
            storeAccess.withLock {
                refresh()
                mutableState.update { it.copy(loading = false) }
            }
        }
    }

    /** Ignored while a load is already running. */
    fun syncDemo() {
        if (mutableState.getAndUpdate { it.copy(syncing = true, report = null) }.syncing) return
        viewModelScope.launch {
            try {
                storeAccess.withLock {
                    val report = try {
                        engine.sync(source)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        storeFailure()
                    }
                    // A failed load may still have saved part of the data.
                    refresh()
                    mutableState.update { it.copy(report = report) }
                }
            } finally {
                mutableState.update { it.copy(syncing = false) }
            }
        }
    }

    /** Reads the store again. Never touches [source] and never writes. */
    fun retryRead() {
        if (mutableState.getAndUpdate { it.copy(readingHistory = true) }.readingHistory) return
        viewModelScope.launch {
            try {
                storeAccess.withLock { refresh() }
            } finally {
                mutableState.update { it.copy(readingHistory = false) }
            }
        }
    }

    /** Reads what is saved. Each part that fails keeps its previous value. */
    private suspend fun refresh() {
        val sessions = readOrNull { store.all() }
        val saved = readOrNull { Result.success(store.syncState(source.source.id)?.lastCompletedAt) }
        mutableState.update {
            it.copy(
                sessions = sessions ?: it.sessions,
                lastCompletedAt = if (saved != null) saved.getOrNull() else it.lastCompletedAt,
                historyUnavailable = sessions == null || saved == null,
            )
        }
    }

    private suspend fun <T : Any> readOrNull(read: suspend () -> T): T? =
        try {
            read()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    private fun storeFailure() = SyncReport(SyncStatus.FAILED, error = SyncError.STORE_FAILED)
}

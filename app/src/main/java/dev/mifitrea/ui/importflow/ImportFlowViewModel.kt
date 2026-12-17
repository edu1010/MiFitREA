package dev.mifitrea.ui.importflow

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.mifitrea.data.healthconnect.HcPermission
import dev.mifitrea.data.healthconnect.HcPermissionRevokedException
import dev.mifitrea.data.healthconnect.HealthConnectImporter
import dev.mifitrea.data.healthconnect.HealthRecordsGateway
import dev.mifitrea.data.healthconnect.ImportOptions
import dev.mifitrea.data.healthconnect.ImportResult
import dev.mifitrea.data.healthconnect.MI_FITNESS_PACKAGE
import dev.mifitrea.data.local.ImportCommitResult
import dev.mifitrea.data.local.ImportCommitStatus
import dev.mifitrea.data.local.RoomWorkoutStore
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.TimeInterval
import dev.mifitrea.ui.imports.previewOf
import java.time.Clock
import java.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ImportFlowState {
    data object Idle : ImportFlowState
    data object Unavailable : ImportFlowState
    data object Reading : ImportFlowState
    data object MissingPermission : ImportFlowState
    data object Revoked : ImportFlowState
    data object ReadFailed : ImportFlowState
    data object SaveFailed : ImportFlowState
    data class Preview(val batch: ImportResult.Completed, val saving: Boolean = false) : ImportFlowState
    data class Result(val result: ImportCommitResult) : ImportFlowState
}

/** UI commands run on the main thread. The preview and selection never enter saved instance state. */
class ImportFlowViewModel(
    private val gateway: HealthRecordsGateway?,
    private val store: RoomWorkoutStore,
    private val clock: Clock = Clock.systemDefaultZone(),
) : ViewModel() {
    private val initial = if (gateway == null) ImportFlowState.Unavailable else ImportFlowState.Idle
    private val current = MutableStateFlow<ImportFlowState>(initial)
    val state: StateFlow<ImportFlowState> = current.asStateFlow()
    private var reading: Job? = null
    private var reviewedPermissions = emptySet<HcPermission>()

    fun read() {
        val source = gateway ?: return
        if (!current.compareAndSet(ImportFlowState.Idle, ImportFlowState.Reading)) return
        reading = viewModelScope.launch {
            current.value = try {
                val (permissions, result) = withContext(Dispatchers.IO) {
                    val granted = source.grantedPermissions().toSet() - HcPermission.READ_EXERCISE_ROUTES
                    // Use the same grants for normalization and for the check before saving.
                    val snapshot = object : HealthRecordsGateway by source {
                        override suspend fun grantedPermissions() = granted
                    }
                    val end = clock.instant()
                    granted to HealthConnectImporter(snapshot).import(
                        TimeInterval(end.minus(Duration.ofDays(7)), end),
                        ImportOptions(setOf(MI_FITNESS_PACKAGE), includeRoutes = false, defaultZone = clock.zone),
                    )
                }
                when (result) {
                    is ImportResult.Completed -> {
                        reviewedPermissions = permissions
                        ImportFlowState.Preview(result)
                    }
                    is ImportResult.PermissionMissing -> ImportFlowState.MissingPermission
                    is ImportResult.Revoked -> ImportFlowState.Revoked
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e.isRevocation()) ImportFlowState.Revoked else ImportFlowState.ReadFailed
            }
        }
    }

    fun confirm(batch: ImportResult.Completed, selected: Set<SessionKey>) {
        val source = gateway ?: return
        val preview = current.value as? ImportFlowState.Preview ?: return
        if (preview.saving || preview.batch !== batch || selected.isEmpty()) return
        val keys = selected.toSet()
        val needed = reviewedPermissions
        current.value = preview.copy(saving = true)
        viewModelScope.launch {
            current.value = try {
                withContext(Dispatchers.IO) {
                    when {
                        !previewOf(batch).eligible.containsAll(keys) -> ImportFlowState.SaveFailed
                        HcPermission.READ_EXERCISE !in needed ||
                            !source.grantedPermissions().containsAll(needed) -> ImportFlowState.Revoked
                        else -> {
                            val outcome = store.confirmImport(batch, keys)
                            if (outcome.status == ImportCommitStatus.FAILED) ImportFlowState.SaveFailed
                            else ImportFlowState.Result(outcome)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e.isRevocation()) ImportFlowState.Revoked else ImportFlowState.SaveFailed
            }
            reviewedPermissions = emptySet()
        }
    }

    fun cancel() = reset()

    fun reset() {
        if ((current.value as? ImportFlowState.Preview)?.saving == true) return
        reading?.cancel()
        reading = null
        reviewedPermissions = emptySet()
        current.value = initial
    }

    private fun Exception.isRevocation() = this is SecurityException || this is HcPermissionRevokedException
}

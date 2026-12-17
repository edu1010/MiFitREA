package dev.mifitrea.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.mifitrea.data.health.BandHealthPending
import dev.mifitrea.data.health.BandHealthSource
import dev.mifitrea.data.health.HealthImportCounts
import dev.mifitrea.data.health.HealthRepository
import dev.mifitrea.data.health.HealthSyncResult
import dev.mifitrea.ui.health.HealthData
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * [data] contiene solo series reales (DEVICE/IMPORTED); la demo de Salud la gestiona la propia pantalla.
 * [pending] explica por qué la fuente de la pulsera no ha entregado datos; no equivale a éxito.
 */
internal data class HealthState(
    val data: HealthData? = null,
    val loading: Boolean = true,
    val failed: Boolean = false,
    val syncing: Boolean = false,
    val syncFailed: Boolean = false,
    val pending: BandHealthPending? = null,
    val lastImport: HealthImportCounts? = null,
)

internal class HealthViewModel(
    private val repository: HealthRepository,
    private val source: BandHealthSource,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : ViewModel() {
    private val current = MutableStateFlow(HealthState())
    val state = current.asStateFlow()
    private var watch: Job? = null

    init {
        reload()
        sync()
    }

    fun reload() {
        watch?.cancel()
        watch = viewModelScope.launch {
            try {
                repository.observeReal(zone).collect { data ->
                    current.update { it.copy(data = data, loading = false, failed = false) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                current.update { it.copy(loading = false, failed = true) }
            }
        }
    }

    fun sync() {
        if (current.value.syncing) return
        current.update { it.copy(syncing = true, syncFailed = false) }
        viewModelScope.launch {
            try {
                when (val result = repository.sync(source)) {
                    is HealthSyncResult.Pending -> current.update { it.copy(pending = result.reason) }
                    is HealthSyncResult.Imported -> current.update { it.copy(pending = null, lastImport = result.counts) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                current.update { it.copy(syncFailed = true) }
            } finally {
                current.update { it.copy(syncing = false) }
            }
        }
    }
}

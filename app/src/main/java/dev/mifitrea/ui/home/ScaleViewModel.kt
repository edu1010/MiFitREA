package dev.mifitrea.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.mifitrea.data.scale.SaveReading
import dev.mifitrea.data.scale.ScaleStore
import dev.mifitrea.domain.scale.ScaleReading
import java.time.Clock
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class ScaleState(
    val history: List<ScaleReading> = emptyList(),
    val loading: Boolean = true,
    val failed: Boolean = false,
    val saving: Boolean = false,
    val writeFailed: Boolean = false,
    val demo: Boolean = false,
)

internal class ScaleViewModel(private val store: ScaleStore) : ViewModel() {
    private val current = MutableStateFlow(ScaleState())
    val state = current.asStateFlow()
    private var watch: Job? = null

    init { reload() }

    fun reload() {
        watch?.cancel()
        watch = viewModelScope.launch {
            try {
                store.readings.collect { rows ->
                    current.update { it.copy(history = rows, loading = false, failed = false) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                current.update { it.copy(loading = false, failed = true) }
            }
        }
    }

    fun demo(show: Boolean) = current.update { it.copy(demo = show) }

    fun add(kg: Double, heightCm: Double?) {
        if (current.value.saving) return
        current.update { it.copy(saving = true, writeFailed = false) }
        viewModelScope.launch {
            try {
                val clock = Clock.systemDefaultZone()
                val reading = ScaleReading.manual(UUID.randomUUID().toString(), clock.instant(), clock.zone, kg, heightCm)
                check(store.save(reading) == SaveReading.NEW)
                current.update { it.copy(demo = false) }
                if (current.value.failed) reload()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                current.update { it.copy(writeFailed = true) }
            } finally {
                current.update { it.copy(saving = false) }
            }
        }
    }
}

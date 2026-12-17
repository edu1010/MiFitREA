package dev.mifitrea.ui.flow

import androidx.lifecycle.ViewModelStore
import dev.mifitrea.domain.DemoSessions
import dev.mifitrea.domain.DemoWorkoutSource
import dev.mifitrea.domain.FetchResult
import dev.mifitrea.domain.InMemoryWorkoutStore
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.StoreTransaction
import dev.mifitrea.domain.SyncEngine
import dev.mifitrea.domain.SyncError
import dev.mifitrea.domain.SyncStatus
import dev.mifitrea.domain.WorkoutSource
import dev.mifitrea.domain.WorkoutStore
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private val NOW: Instant = Instant.parse("2026-12-01T09:00:00Z")

/** In-memory store with simulated read failures and a gate to hold reads back. */
private class FlakyStore(val memory: InMemoryWorkoutStore = InMemoryWorkoutStore()) : WorkoutStore by memory {
    var failReads = false
    var readGate: CompletableDeferred<Unit>? = null

    override suspend fun all() = run {
        // Snapshot first: a delayed read returns what was saved when it started.
        val snapshot = memory.all()
        readGate?.await()
        check(!failReads) { "simulated read failure at /private/path" }
        snapshot
    }
}

/** Demo source that counts reads and can be held, broken or cut off. */
private class FakeSource(private val demo: WorkoutSource = DemoWorkoutSource()) : WorkoutSource by demo {
    var fetches = 0
    var gate: CompletableDeferred<Unit>? = null
    var failure: Exception? = null
    var interrupted = false
    var sawCancellation = false

    override suspend fun fetch(after: String?): FetchResult {
        fetches++
        try {
            gate?.await()
        } catch (e: CancellationException) {
            sawCancellation = true
            throw e
        }
        failure?.let { throw it }
        val page = demo.fetch(after) as FetchResult.Page
        // Cut after the first fragment: the summary of the first session only.
        return if (interrupted) FetchResult.Interrupted(page.fragments.take(1)) else page
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = FlakyStore()
    private val source = FakeSource()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun test(block: suspend TestScope.() -> Unit) = runTest(dispatcher) { block() }

    private fun model() = WorkoutsViewModel(
        store,
        source,
        SyncEngine(store, clock = Clock.fixed(NOW, ZoneOffset.UTC)),
    )

    private val demoKeys = DemoSessions.all.map { it.key }.toSet()

    private fun WorkoutsViewModel.keys(): List<SessionKey> = state.value.sessions.map { it.key }

    @Test
    fun openingOnlyReadsTheStore() = test {
        val model = model()
        assertTrue(model.state.value.loading)
        advanceUntilIdle()

        assertEquals(WorkoutsUiState(loading = false), model.state.value)
        assertEquals(0, source.fetches)
        assertEquals(0, store.memory.commits)
    }

    @Test
    fun syncShowsAndPersistsTheDemoSessions() = test {
        val model = model()
        advanceUntilIdle()
        model.syncDemo()
        assertTrue(model.state.value.syncing)
        advanceUntilIdle()

        val state = model.state.value
        assertFalse(state.syncing)
        assertEquals(SyncStatus.COMPLETED, state.report?.status)
        assertEquals(2, state.report?.created)
        assertEquals(NOW, state.lastCompletedAt)
        assertEquals(DemoSessions.all.toSet(), state.sessions.toSet())
    }

    @Test
    fun restartRecoversHistoryAndDetailWithoutAcquiring() = test {
        model().syncDemo()
        advanceUntilIdle()
        val commits = store.memory.commits
        source.fetches = 0

        val restarted = model()
        advanceUntilIdle()

        assertEquals(DemoSessions.all.toSet(), restarted.state.value.sessions.toSet())
        assertEquals(NOW, restarted.state.value.lastCompletedAt)
        assertNull(restarted.state.value.report)
        assertEquals(0, source.fetches)
        assertEquals(commits, store.memory.commits)
    }

    @Test
    fun repeatingTheSyncDoesNotDuplicate() = test {
        val model = model()
        model.syncDemo()
        advanceUntilIdle()
        model.syncDemo()
        advanceUntilIdle()

        assertEquals(2, model.keys().size)
        assertEquals(demoKeys, model.keys().toSet())
        assertEquals(0, model.state.value.report?.created)
        assertEquals(2, model.state.value.report?.unchanged)
    }

    @Test
    fun repeatedPressesRunASingleLoad() = test {
        val model = model()
        advanceUntilIdle()
        source.gate = CompletableDeferred()
        model.syncDemo()
        model.syncDemo()
        advanceUntilIdle()
        model.syncDemo()
        advanceUntilIdle()

        assertEquals(1, source.fetches)
        assertTrue(model.state.value.syncing)

        source.gate?.complete(Unit)
        advanceUntilIdle()
        assertFalse(model.state.value.syncing)
        assertEquals(1, source.fetches)

        model.syncDemo()
        advanceUntilIdle()
        assertEquals(2, source.fetches)
    }

    @Test
    fun aSlowInitialReadCannotOverwriteALaterLoad() = test {
        store.readGate = CompletableDeferred()
        val model = model()
        advanceUntilIdle()
        model.syncDemo()
        advanceUntilIdle()

        assertEquals(0, source.fetches)
        assertTrue(model.state.value.loading)

        store.readGate?.complete(Unit)
        advanceUntilIdle()

        assertFalse(model.state.value.loading)
        assertFalse(model.state.value.syncing)
        assertEquals(demoKeys, model.keys().toSet())
        assertEquals(SyncStatus.COMPLETED, model.state.value.report?.status)
    }

    @Test
    fun aSourceFailureKeepsTheHistory() = test {
        val model = model()
        model.syncDemo()
        advanceUntilIdle()
        source.failure = IllegalStateException("socket 0x1f closed")
        model.syncDemo()
        advanceUntilIdle()

        val state = model.state.value
        assertEquals(SyncStatus.FAILED, state.report?.status)
        assertEquals(SyncError.FETCH_FAILED, state.report?.error)
        assertFalse(state.report.toString().contains("socket"))
        assertFalse(state.syncing)
        assertEquals(demoKeys, model.keys().toSet())
        assertEquals(NOW, state.lastCompletedAt)
    }

    @Test
    fun aWriteFailureIsReportedAndCanBeRetried() = test {
        val model = model()
        advanceUntilIdle()
        store.memory.failNextCommit = true
        model.syncDemo()
        advanceUntilIdle()

        assertEquals(SyncError.STORE_FAILED, model.state.value.report?.error)
        assertTrue(model.state.value.sessions.isEmpty())
        assertNull(model.state.value.lastCompletedAt)

        model.syncDemo()
        advanceUntilIdle()
        assertEquals(SyncStatus.COMPLETED, model.state.value.report?.status)
        assertEquals(demoKeys, model.keys().toSet())
    }

    @Test
    fun aReadFailureDuringSyncKeepsTheHistory() = test {
        val model = model()
        model.syncDemo()
        advanceUntilIdle()
        store.failReads = true
        model.syncDemo()
        advanceUntilIdle()

        val state = model.state.value
        assertEquals(SyncStatus.FAILED, state.report?.status)
        assertFalse(state.report.toString().contains("private"))
        assertFalse(state.syncing)
        assertEquals(demoKeys, model.keys().toSet())
        assertEquals(NOW, state.lastCompletedAt)
    }

    @Test
    fun aFailedInitialReadRecoversOnRetry() = test {
        store.failReads = true
        val model = model()
        advanceUntilIdle()

        assertFalse(model.state.value.loading)
        assertTrue(model.state.value.historyUnavailable)
        assertNull(model.state.value.report)
        assertEquals(0, source.fetches)

        store.failReads = false
        model.syncDemo()
        advanceUntilIdle()
        assertEquals(SyncStatus.COMPLETED, model.state.value.report?.status)
        assertEquals(demoKeys, model.keys().toSet())
    }

    @Test
    fun retryingTheReadNeitherFetchesNorWrites() = test {
        model().syncDemo()
        advanceUntilIdle()
        val commits = store.memory.commits
        source.fetches = 0
        store.failReads = true
        val model = model()
        advanceUntilIdle()
        assertTrue(model.state.value.historyUnavailable)

        model.retryRead()
        advanceUntilIdle()
        assertTrue(model.state.value.historyUnavailable)
        assertFalse(model.state.value.readingHistory)

        store.failReads = false
        model.retryRead()
        advanceUntilIdle()

        assertFalse(model.state.value.historyUnavailable)
        assertEquals(demoKeys, model.keys().toSet())
        assertEquals(NOW, model.state.value.lastCompletedAt)
        assertNull(model.state.value.report)
        assertEquals(0, source.fetches)
        assertEquals(commits, store.memory.commits)
    }

    @Test
    fun aFailedRetryKeepsTheDataOnScreen() = test {
        val model = model()
        model.syncDemo()
        advanceUntilIdle()
        store.failReads = true
        model.retryRead()
        advanceUntilIdle()

        assertTrue(model.state.value.historyUnavailable)
        assertEquals(demoKeys, model.keys().toSet())
        assertEquals(NOW, model.state.value.lastCompletedAt)
    }

    @Test
    fun aCancelledReadIsNotReportedAsAFailure() = test {
        val owner = ViewModelStore()
        val model = model()
        owner.put("workouts", model)
        advanceUntilIdle()
        store.readGate = CompletableDeferred()
        model.retryRead()
        model.retryRead()
        advanceUntilIdle()
        assertTrue(model.state.value.readingHistory)

        owner.clear()
        advanceUntilIdle()

        assertFalse(model.state.value.readingHistory)
        assertFalse(model.state.value.historyUnavailable)
    }

    @Test
    fun anInterruptedLoadShowsWhatWasSaved() = test {
        source.interrupted = true
        val model = model()
        model.syncDemo()
        advanceUntilIdle()

        assertEquals(SyncStatus.PARTIAL, model.state.value.report?.status)
        assertEquals(listOf(DemoSessions.t01.key), model.keys())
        assertNull(model.state.value.lastCompletedAt)
    }

    @Test
    fun clearingTheViewModelCancelsTheLoad() = test {
        val owner = ViewModelStore()
        val model = model()
        owner.put("workouts", model)
        advanceUntilIdle()
        source.gate = CompletableDeferred()
        model.syncDemo()
        advanceUntilIdle()

        owner.clear()
        advanceUntilIdle()

        assertTrue(source.sawCancellation)
        assertFalse(model.state.value.syncing)
        assertNull(model.state.value.report)
        assertEquals(0, store.memory.commits)
    }

    @Test
    fun cancellationIsNotReportedAsAFailure() = test {
        source.failure = CancellationException("cancelled")
        val model = model()
        model.syncDemo()
        advanceUntilIdle()

        assertNull(model.state.value.report)
        assertFalse(model.state.value.syncing)
        assertEquals(0, store.memory.commits)
    }
}

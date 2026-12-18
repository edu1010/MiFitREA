package dev.mifitrea.data.bandprotocol.sync

import dev.mifitrea.data.bandprotocol.fitness.FitnessFileId
import dev.mifitrea.data.bandprotocol.fitness.SyntheticFitness
import dev.mifitrea.data.bandprotocol.proto.FitnessCommand
import dev.mifitrea.data.bandprotocol.proto.FitnessConfirmPolicy
import dev.mifitrea.data.bandprotocol.proto.FitnessResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Secuencias de eventos sintéticas. Ninguna acción sale del proceso de pruebas. */
class FitnessSyncPlannerTest {
    private val a = FitnessFileId.of(1000, 0, 2, sport = false, dataType = 0, fileType = 0)
    private val b = FitnessFileId.of(2000, 0, 2, sport = false, dataType = 3, fileType = 0)
    private val c = FitnessFileId.of(3000, 0, 1, sport = false, dataType = 6, fileType = 0)

    private fun sent(actions: List<FitnessSyncAction>) = actions.filterIsInstance<FitnessSyncAction.Send>().map { it.command }

    /** Recorre una sincronización completa y devuelve todas las acciones. */
    private fun runFull(planner: FitnessSyncPlanner, known: Set<String> = emptySet()): List<FitnessSyncAction> {
        val all = ArrayList<FitnessSyncAction>()
        all += planner.start(known)
        all += planner.onResponse(FitnessResponse.Ids(1, listOf(a, b)))
        all += planner.onResponse(FitnessResponse.Ids(2, listOf(b, c)))
        while (planner.phase == FitnessSyncPhase.AWAITING_FILE) {
            val request = all.filterIsInstance<FitnessSyncAction.Send>().last().command as FitnessCommand.RequestFile
            all += planner.onFile(SyntheticFitness.file(request.id))
            val store = all.last() as FitnessSyncAction.Store
            all += planner.onStored(store.file.id)
        }
        return all
    }

    @Test
    fun fullSyncRequestsEachNewFileOnceAndNeverConfirmsByDefault() {
        val planner = FitnessSyncPlanner()
        val actions = runFull(planner, known = setOf(c.key))
        assertEquals(
            listOf(FitnessCommand.TodayIds(), FitnessCommand.HistoryIds, FitnessCommand.RequestFile(a), FitnessCommand.RequestFile(b)),
            sent(actions),
        )
        assertTrue(sent(actions).none { it is FitnessCommand.Confirm })
        val finished = actions.last() as FitnessSyncAction.Finished
        assertEquals(FitnessSyncReport(stored = listOf(a, b), alreadyKnown = listOf(c), failed = emptyList(), confirmed = emptyList()), finished.report)
        assertEquals(FitnessSyncPhase.DONE, planner.phase)
    }

    @Test
    fun confirmOnlyAfterStoreWhenExplicitlyAllowed() {
        val planner = FitnessSyncPlanner(FitnessSyncOptions(confirmPolicy = FitnessConfirmPolicy.AFTER_LOCAL_STORE))
        val commands = sent(runFull(planner))
        assertEquals(
            listOf(
                FitnessCommand.TodayIds(), FitnessCommand.HistoryIds,
                FitnessCommand.RequestFile(a), FitnessCommand.Confirm(a),
                FitnessCommand.RequestFile(b), FitnessCommand.Confirm(b),
                FitnessCommand.RequestFile(c), FitnessCommand.Confirm(c),
            ),
            commands,
        )
    }

    @Test
    fun todayOnlyWithBackgroundFlag() {
        val planner = FitnessSyncPlanner(FitnessSyncOptions(includeHistory = false, background = true))
        assertEquals(listOf(FitnessSyncAction.Send(FitnessCommand.TodayIds(background = true))), planner.start())
        val next = planner.onResponse(FitnessResponse.Ids(1, emptyList()))
        assertEquals(FitnessSyncReport(emptyList(), emptyList(), emptyList(), emptyList()), (next.single() as FitnessSyncAction.Finished).report)
    }

    @Test
    fun retriesThenSkipsFailedFile() {
        val planner = FitnessSyncPlanner(FitnessSyncOptions(includeHistory = false, maxAttemptsPerFile = 2))
        planner.start()
        assertEquals(listOf(FitnessCommand.RequestFile(a)), sent(planner.onResponse(FitnessResponse.Ids(1, listOf(a, b)))))
        assertEquals(listOf(FitnessCommand.RequestFile(a)), sent(planner.onFileFailed()))
        assertEquals(listOf(FitnessCommand.RequestFile(b)), sent(planner.onTimeout()))
        planner.onFile(SyntheticFitness.file(b))
        val end = planner.onStored(b).last() as FitnessSyncAction.Finished
        assertEquals(listOf(a), end.report.failed)
        assertEquals(listOf(b), end.report.stored)
    }

    @Test
    fun ignoresUnrequestedFilesAndOutOfPhaseEvents() {
        val planner = FitnessSyncPlanner(FitnessSyncOptions(includeHistory = false))
        assertTrue(planner.onFile(SyntheticFitness.file(a)).isEmpty())
        planner.start()
        assertTrue(planner.start().isEmpty())
        assertTrue(planner.onResponse(FitnessResponse.Ids(2, listOf(a))).isEmpty())
        planner.onResponse(FitnessResponse.Ids(1, listOf(a)))
        assertTrue(planner.onFile(SyntheticFitness.file(b)).isEmpty())
        assertTrue(planner.onStored(a).isEmpty())
        assertEquals(FitnessSyncPhase.AWAITING_FILE, planner.phase)
        assertEquals(5, planner.ignoredEvents)
    }

    @Test
    fun abortsOnIdErrorOrTimeout() {
        val p1 = FitnessSyncPlanner()
        p1.start()
        assertEquals(FitnessSyncAbort.ID_REQUEST_FAILED, (p1.onResponse(FitnessResponse.Error(1, 4)).single() as FitnessSyncAction.Aborted).reason)
        assertEquals(FitnessSyncPhase.ABORTED, p1.phase)
        val p2 = FitnessSyncPlanner()
        p2.start()
        p2.onResponse(FitnessResponse.Ids(1, listOf(a)))
        assertEquals(FitnessSyncAbort.ID_REQUEST_TIMEOUT, (p2.onTimeout().single() as FitnessSyncAction.Aborted).reason)
    }
}

package dev.mifitrea.ui.workouts

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mifitrea.R
import dev.mifitrea.domain.Completeness
import dev.mifitrea.domain.SessionKey
import dev.mifitrea.domain.Sport
import dev.mifitrea.domain.SyncReport
import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.SyncStatus
import dev.mifitrea.domain.WorkoutSession
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/**
 * Band workouts: history and session detail. Stateless about data; it only remembers the open
 * session, the sport filter and the period. [report] error texts are never shown.
 *
 * [historyUnavailable] means the saved history could not be read: [sessions] then holds whatever
 * was loaded before, and [onRetryRead] must only read again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkoutsScreen(
    sessions: List<WorkoutSession>,
    lastCompletedAt: Instant?,
    syncing: Boolean,
    report: SyncReport?,
    onSyncDemo: () -> Unit,
    modifier: Modifier = Modifier,
    historyUnavailable: Boolean = false,
    readingHistory: Boolean = false,
    onRetryRead: (() -> Unit)? = null,
    onSync: (() -> Unit)? = null,
) {
    var openSource by rememberSaveable { mutableStateOf<String?>(null) }
    var demoId by rememberSaveable { mutableStateOf<String?>(null) }
    var realId by remember { mutableStateOf<String?>(null) }
    val openId = realId ?: demoId
    var filterName by rememberSaveable { mutableStateOf<String?>(null) }
    // "2026-11", or null for all months.
    var monthText by rememberSaveable { mutableStateOf<String?>(null) }
    // Kept here so that the history keeps its position after visiting a session.
    val listState = rememberLazyListState()

    val openKey = openSource?.let { source -> openId?.let { SessionKey(source, it) } }
    val open = sessions.firstOrNull { it.key == openKey }
    val close = {
        openSource = null
        realId = null
        demoId = null
    }
    BackHandler(enabled = open != null, onBack = close)

    Scaffold(
        modifier = modifier,
        topBar = {
            val mark = demoMark(open?.let(::listOf) ?: canonicalHistory(sessions))
            Column {
                TopAppBar(
                    title = {
                        // Short titles: the sport name heads the detail, where it can wrap.
                        Text(
                            text = stringResource(
                                if (open == null) {
                                    R.string.workout_band_title
                                } else {
                                    R.string.workout_detail_title
                                },
                            ),
                            modifier = Modifier.semantics { heading() },
                        )
                    },
                    navigationIcon = {
                        if (open != null) {
                            TextButton(onClick = close) {
                                Text(stringResource(R.string.workout_back))
                            }
                        }
                    },
                    actions = {
                        if (open == null && onSync != null) {
                            Button(
                                onClick = onSync,
                                enabled = !syncing && !readingHistory,
                                modifier = Modifier.padding(end = 12.dp),
                            ) { Text(stringResource(R.string.sync_start)) }
                        }
                    },
                )
                // Part of the top bar, so that it stays in sight while the content scrolls.
                if (mark != null) DemoStrip(mark)
            }
        },
    ) { innerPadding ->
        val content = Modifier
            .fillMaxSize()
            .padding(innerPadding)
        if (open != null) {
            WorkoutDetail(
                session = open,
                duplicates = duplicatesOf(sessions, open.key),
                modifier = content,
            )
            return@Scaffold
        }

        val history = remember(sessions) { canonicalHistory(sessions) }
        val sports = remember(history) { sportsPresent(history) }
        val filter = sports.firstOrNull { it.name == filterName }
        val month = monthText?.let(YearMonth::parse)
        val selected = remember(sessions, filter, month) { sessionsIn(sessions, filter, month) }
        val days = remember(selected) { historyByDay(selected, null) }
        val showMonth: (YearMonth?) -> Unit = { monthText = it?.toString() }
        val periodSelector: @Composable () -> Unit = {
            PeriodSelector(
                month = month,
                onAllMonths = { showMonth(null) },
                onOneMonth = {
                    showMonth(
                        latestMonth(history, filter) ?: latestMonth(history, null)
                            ?: YearMonth.now(),
                    )
                },
                onMonth = showMonth,
            )
        }
        val openSession: (WorkoutSession) -> Unit = {
            openSource = it.key.sourceId
            if (it.source.provenance == Provenance.DEMO) demoId = it.key.externalId
            else realId = it.key.externalId
        }

        // A first load puts the latest workout on top, wherever the list was.
        var wasEmpty by rememberSaveable { mutableStateOf(history.isEmpty()) }
        LaunchedEffect(history.isEmpty()) {
            if (wasEmpty && history.isNotEmpty()) listState.scrollToItem(0)
            wasEmpty = history.isEmpty()
        }
        val statusCard: @Composable () -> Unit = {
            // An unread history cannot tell whether a load was ever completed.
            DemoSyncCard(
                compact = history.isNotEmpty(),
                lastCompletedAt = lastCompletedAt,
                showNeverLoaded = !historyUnavailable,
                syncing = syncing,
                report = report,
                onSyncDemo = onSyncDemo,
            )
        }
        val title: @Composable () -> Unit = {
            Text(
                text = stringResource(R.string.workout_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
        }

        LazyColumn(
            modifier = content,
            state = listState,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (historyUnavailable) {
                item(key = "read-error") {
                    HistoryError(history.isNotEmpty(), readingHistory, onRetryRead)
                }
            }
            if (history.isEmpty()) {
                item(key = "status") { statusCard() }
                item(key = "title") { title() }
                // An unread history cannot tell that a period has no activity.
                if (!historyUnavailable) {
                    item(key = "period") { periodSelector() }
                    item(key = "empty") {
                        if (month == null) {
                            EmptyHistory()
                        } else {
                            EmptyPeriod(null, showMonth) { showMonth(null) }
                        }
                    }
                }
            } else {
                item(key = "title") { title() }
                item(key = "latest") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionTitle(stringResource(R.string.workout_latest))
                        SessionCard(history.first(), featured = true, showDate = true, openSession)
                    }
                }
                if (demoMark(history) != null) item(key = "status") { statusCard() }
                item(key = "history") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SectionTitle(stringResource(R.string.workout_history))
                        SportFilter(sports, filter) { filterName = it?.name }
                        periodSelector()
                    }
                }
                if (selected.isEmpty()) {
                    item(key = "period-empty") {
                        EmptyPeriod(latestMonth(history, filter), showMonth) { showMonth(null) }
                    }
                } else {
                    item(key = "summary") {
                        SummaryCard(remember(selected) { summarize(selected) })
                    }
                    if (month != null) {
                        item(key = "activity") {
                            ActivityCard(
                                month,
                                remember(selected, month) { dailyActivity(selected, month) },
                            )
                        }
                    }
                }
                days.forEach { (day, daySessions) ->
                    item(key = "day-$day") {
                        Text(
                            text = formatDate(day, currentLocale()),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                    items(
                        items = daySessions,
                        key = { "session-${it.key.sourceId}/${it.key.externalId}" },
                    ) { session ->
                        SessionCard(session, featured = false, showDate = false, openSession)
                    }
                }
            }
        }
    }
}

@Composable
private fun DemoSyncCard(
    compact: Boolean,
    lastCompletedAt: Instant?,
    showNeverLoaded: Boolean,
    syncing: Boolean,
    report: SyncReport?,
    onSyncDemo: () -> Unit,
) {
    val locale = currentLocale()
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (compact) {
                // The demo strip already says the data is invented.
                Text(
                    text = stringResource(R.string.workout_demo_bluetooth_pending),
                    style = MaterialTheme.typography.titleSmall,
                )
            } else {
                SectionTitle(stringResource(R.string.workout_demo_title))
                Text(
                    text = stringResource(R.string.workout_demo_body),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            val lastLoad = when {
                lastCompletedAt != null -> stringResource(
                    R.string.workout_last_load,
                    formatDateTime(lastCompletedAt, ZoneId.systemDefault(), locale),
                )
                showNeverLoaded -> stringResource(R.string.workout_last_load_never)
                else -> null
            }
            if (lastLoad != null) {
                Text(text = lastLoad, style = MaterialTheme.typography.bodySmall)
            }
            if (syncing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            val notice = if (syncing) {
                stringResource(R.string.workout_sync_running)
            } else {
                report?.let { reportNotice(it) }
            }
            if (notice != null) {
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (!syncing && report?.status == SyncStatus.FAILED) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            val retry = report != null && report.status != SyncStatus.COMPLETED
            Button(onClick = onSyncDemo, enabled = !syncing) {
                Text(
                    stringResource(
                        if (retry) R.string.workout_sync_retry else R.string.workout_sync_demo,
                    ),
                )
            }
        }
    }
}

@Composable
private fun DemoStrip(mark: DemoMark) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = stringResource(
                when (mark) {
                    DemoMark.ALL -> R.string.workout_demo_mark_all
                    DemoMark.SOME -> R.string.workout_demo_mark_some
                },
            ),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun HistoryError(hasData: Boolean, reading: Boolean, onRetryRead: (() -> Unit)?) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.workout_history_error),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (hasData) {
                Text(
                    text = stringResource(R.string.workout_history_error_kept),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (reading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            if (onRetryRead != null) {
                Button(onClick = onRetryRead, enabled = !reading) {
                    Text(stringResource(R.string.workout_history_retry))
                }
            }
        }
    }
}

/** Plain summary of a finished load, built only from counts and flags. */
@Composable
private fun reportNotice(report: SyncReport): String {
    val lines = mutableListOf(
        when (report.status) {
            SyncStatus.COMPLETED -> stringResource(
                R.string.workout_sync_completed,
                report.created,
                report.updated,
                report.unchanged,
            )
            SyncStatus.PARTIAL -> stringResource(R.string.workout_sync_partial)
            SyncStatus.FAILED -> stringResource(R.string.workout_sync_failed)
        },
    )
    if (report.partial.isNotEmpty()) {
        val count = report.partial.size
        lines += pluralStringResource(R.plurals.workout_sync_missing_data, count, count)
    }
    if (report.rejected.isNotEmpty()) lines += stringResource(R.string.workout_sync_rejected)
    if (report.sampleConflicts.isNotEmpty() || report.crossSourceConflicts.isNotEmpty()) {
        lines += stringResource(R.string.workout_sync_conflicts)
    }
    return lines.joinToString("\n")
}

@Composable
private fun EmptyHistory() {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .semantics(mergeDescendants = true) {}
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.workout_empty_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(R.string.workout_empty_body),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SportFilter(sports: List<Sport>, selected: Sport?, onSelect: (Sport?) -> Unit) {
    // With a single sport there is nothing to choose between.
    if (sports.size < 2) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            modifier = Modifier.semantics { role = Role.RadioButton },
            selected = selected == null,
            onClick = { onSelect(null) },
            label = { Text(stringResource(R.string.workout_filter_all)) },
        )
        sports.forEach { sport ->
            FilterChip(
                modifier = Modifier.semantics { role = Role.RadioButton },
                selected = selected == sport,
                onClick = { onSelect(sport) },
                label = { Text(sportName(sport)) },
            )
        }
    }
}

@Composable
private fun SessionCard(
    session: WorkoutSession,
    featured: Boolean,
    showDate: Boolean,
    onOpen: (WorkoutSession) -> Unit,
) {
    val locale = currentLocale()
    val colors = if (featured) {
        CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    } else {
        CardDefaults.cardColors()
    }
    Card(onClick = { onOpen(session) }, colors = colors, modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = sportName(session.sport),
                style = if (featured) {
                    MaterialTheme.typography.headlineSmall
                } else {
                    MaterialTheme.typography.titleMedium
                },
            )
            val time = formatTime(session.interval.start, session.zone, locale)
            Text(
                text = if (showDate) "${formatDate(session.localDay(), locale)}, $time" else time,
                style = MaterialTheme.typography.bodyMedium,
            )
            val duration = session.activeDuration
                ?.let { stringResource(R.string.workout_card_active, formatDuration(it)) }
                ?: stringResource(R.string.workout_card_elapsed, formatDuration(session.elapsed))
            val distance = session.totals.distanceM?.let { formatDistance(it, locale) }
            Text(
                text = listOfNotNull(duration, distance).joinToString(" · "),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(text = sourceName(session.source), style = MaterialTheme.typography.labelMedium)
            if (session.completeness == Completeness.PARTIAL) {
                Text(
                    text = stringResource(R.string.workout_partial_badge),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

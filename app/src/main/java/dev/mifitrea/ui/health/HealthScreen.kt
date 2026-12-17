package dev.mifitrea.ui.health

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mifitrea.R
import dev.mifitrea.domain.DemoSessions
import dev.mifitrea.domain.WorkoutSession
import dev.mifitrea.domain.scale.ScaleDemo
import dev.mifitrea.domain.scale.ScaleReading
import dev.mifitrea.ui.charts.chartLocale
import java.time.LocalDate
import java.time.ZoneId

/**
 * Health tab. Real mode shows only what [sessions], [readings] and [data] hold; whatever is missing
 * says so. Demo mode is a local switch that replaces everything with invented series, so demo and
 * real values never share a list. The tab container supplies the system bars; this screen adds its
 * own title.
 *
 * @param data series read from the band. Null until that reading exists.
 * @param goals forces the daily goals. Leave it null to use the stored ones; edits are always stored in
 *   [prefs] (private SharedPreferences by default) and reported to [onGoalsChange].
 * @param prefs where goals and card layout are kept. Never data or demo mode.
 */
@Composable
fun HealthScreen(
    sessions: List<WorkoutSession>,
    readings: List<ScaleReading>,
    onScale: () -> Unit,
    onWorkouts: () -> Unit,
    modifier: Modifier = Modifier,
    data: HealthData? = null,
    goals: HealthGoals? = null,
    onGoalsChange: ((HealthGoals) -> Unit)? = null,
    today: LocalDate = LocalDate.now(),
    prefs: HealthPreferences? = null,
    extras: ParityHealthExtras = ParityHealthExtras(),
    onAddWeight: () -> Unit = onScale,
) {
    var demo by rememberSaveable { mutableStateOf(false) }
    var openCard by rememberSaveable { mutableStateOf<String?>(null) }
    val store = prefs ?: rememberHealthPreferences()
    var layoutText by remember(store) { mutableStateOf(HealthLayout.decode(store.cardLayout).encode()) }
    var stored by remember(store) { mutableStateOf(store.goals) }
    var editingGoals by rememberSaveable { mutableStateOf(false) }
    val locale = chartLocale()
    val zone = remember { ZoneId.systemDefault() }

    val layout = HealthLayout.decode(layoutText)
    val currentGoals = goals ?: stored
    val shownData = if (demo) remember(today, zone) { HealthDemo.data(today, zone) } else data
    val shownSessions = remember(sessions, demo) {
        sessionsFor(sessions, demo).ifEmpty { if (demo) DemoSessions.all else emptyList() }
    }
    val shownReadings = remember(readings, demo, today, zone) {
        readingsFor(readings, demo).ifEmpty { if (demo) ScaleDemo.readings(today, zone) else emptyList() }
    }
    val shownExtras = if (demo) remember(today) { ParityDemo.extras(today) } else extras
    val weight = remember(shownReadings) { weightSummary(shownReadings) }

    val detail = openCard
    BackHandler(enabled = detail != null) { openCard = null }

    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when {
            detail == ORGANIZE -> OrganizePage(
                layout,
                { layoutText = it.encode(); store.cardLayout = layoutText },
                { openCard = null },
            )
            ParityPage.isParity(detail) -> ParityHealthPage(
                detail!!, shownData, shownReadings, shownExtras, currentGoals, today, locale,
                onBack = { openCard = null }, onAddWeight = onAddWeight,
            )
            detail != null && shownData != null && HealthCard.entries.any { it.name == detail } -> {
                val card = HealthCard.valueOf(detail)
                HealthDetailFrame(card, onBack = { openCard = null }) {
                    when (card) {
                        HealthCard.ACTIVITY -> ActivityDetail(shownData, currentGoals, today, locale)
                        HealthCard.SLEEP -> { SleepDetail(shownData, locale); ParitySleepEfficiency(shownData, locale) }
                        HealthCard.HEART_RATE -> { HeartDetail(shownData, locale); ParityHeartZones(shownData, shownExtras.maxHeartRate, locale) }
                        HealthCard.SPO2 -> Spo2Detail(shownData, locale)
                        HealthCard.STRESS -> StressDetail(shownData, locale)
                        HealthCard.VITALITY -> VitalityDetail(shownData, today, locale)
                        else -> Unit
                    }
                }
            }
            else -> {
                val visible = layout.visible
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "title") {
                        Text(stringResource(R.string.health_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                    }
                    item(key = "mode") { ModeCard(demo) { demo = it; openCard = null } }
                    if (visible.isEmpty()) {
                        item(key = "hidden") { Text(stringResource(R.string.health_organize_all_hidden), style = MaterialTheme.typography.bodyMedium) }
                    }
                    items(visible, key = { it.name }) { card ->
                        when (card) {
                            HealthCard.ACTIVITY -> ActivityCard(shownData, currentGoals, locale) { openCard = card.name }
                            HealthCard.WEIGHT -> WeightCard(weight, locale, onScale)
                            HealthCard.WORKOUTS -> WorkoutsCard(shownSessions, today, locale, onWorkouts)
                            HealthCard.SLEEP -> SleepCard(shownData, locale) { openCard = card.name }
                            HealthCard.HEART_RATE -> HeartCard(shownData, locale) { openCard = card.name }
                            HealthCard.SPO2 -> Spo2Card(shownData, locale) { openCard = card.name }
                            HealthCard.STRESS -> StressCard(shownData, locale) { openCard = card.name }
                            HealthCard.VITALITY -> VitalityCard(shownData, today) { openCard = card.name }
                            HealthCard.GOALS -> GoalsCard(
                                shownData, currentGoals,
                                { g ->
                                    stored = g
                                    store.goals = g
                                    onGoalsChange?.invoke(g)
                                },
                                locale, editingGoals, { editingGoals = it },
                            )
                        }
                    }
                    item(key = "parity-hub") { ParityHealthHub { openCard = it } }
                    item(key = "organize") { OrganizeButton { openCard = ORGANIZE } }
                }
            }
        }
    }
}

@Composable
private fun rememberHealthPreferences(): HealthPreferences {
    val app = LocalContext.current.applicationContext
    return remember(app) { SharedHealthPreferences(app) }
}

private const val ORGANIZE = "ORGANIZE"

@Composable
private fun ModeCard(demo: Boolean, onChange: (Boolean) -> Unit) {
    HealthCardFrame(stringResource(if (demo) R.string.health_demo_title else R.string.health_demo_switch)) {
        Text(
            stringResource(if (demo) R.string.health_demo_body else R.string.health_real_note),
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.health_demo_switch), modifier = Modifier.weight(1f))
            Switch(checked = demo, onCheckedChange = onChange, modifier = Modifier.testTag("health_demo_switch"))
        }
    }
}

/** F04: show/hide and reorder with buttons, so it works with TalkBack and without dragging. */
@Composable
private fun OrganizePage(layout: HealthLayout, onChange: (HealthLayout) -> Unit, onBack: () -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { TextButton(onClick = onBack) { Text(stringResource(R.string.health_back)) } }
        item {
            Text(stringResource(R.string.health_organize_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        }
        item { Text(stringResource(R.string.health_organize_body), style = MaterialTheme.typography.bodyMedium) }
        items(layout.order, key = { it.name }) { card ->
            val title = cardTitle(card)
            val hidden = card in layout.hidden
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    if (hidden) Text(stringResource(R.string.health_organize_hidden), style = MaterialTheme.typography.labelMedium)
                }
                Switch(
                    checked = !hidden,
                    onCheckedChange = { onChange(layout.toggle(card)) },
                    modifier = Modifier.testTag("health_show_${card.name}").semanticsLabel(stringResource(R.string.health_organize_show, title)),
                )
                OutlinedButton(onClick = { onChange(layout.move(card, -1)) }, enabled = layout.order.first() != card, modifier = Modifier.testTag("health_up_${card.name}")) {
                    Text("↑", modifier = Modifier.semanticsLabel(stringResource(R.string.health_organize_up, title)))
                }
                OutlinedButton(onClick = { onChange(layout.move(card, 1)) }, enabled = layout.order.last() != card, modifier = Modifier.testTag("health_down_${card.name}")) {
                    Text("↓", modifier = Modifier.semanticsLabel(stringResource(R.string.health_organize_down, title)))
                }
            }
        }
    }
}

package dev.mifitrea.ui.workouts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mifitrea.R
import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.Source
import dev.mifitrea.domain.Sport
import java.util.Locale

@Composable
internal fun currentLocale(): Locale = LocalConfiguration.current.locales[0]

@Composable
internal fun sportName(sport: Sport): String = stringResource(
    when (sport) {
        Sport.INDOOR_WALK -> R.string.workout_sport_indoor_walk
        Sport.INDOOR_RUN -> R.string.workout_sport_indoor_run
        Sport.INDOOR_CYCLING -> R.string.workout_sport_indoor_cycling
        Sport.OUTDOOR_WALK -> R.string.workout_sport_outdoor_walk
        Sport.OUTDOOR_RUN -> R.string.workout_sport_outdoor_run
        Sport.OUTDOOR_CYCLING -> R.string.workout_sport_outdoor_cycling
        Sport.FREE_TRAINING -> R.string.workout_sport_free
        Sport.OTHER -> R.string.workout_sport_other
    },
)

@Composable
internal fun sourceName(source: Source): String = when (source.provenance) {
    Provenance.DEMO -> stringResource(R.string.workout_source_demo)
    Provenance.DIRECT -> stringResource(R.string.workout_source_direct)
    Provenance.IMPORTED -> source.intermediary
        ?.let { stringResource(R.string.workout_source_imported_via, it) }
        ?: stringResource(R.string.workout_source_imported)
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        modifier = modifier.semantics { heading() },
    )
}

/** A titled card; each child stacks vertically so that large text can grow. */
@Composable
internal fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SectionTitle(title)
            content()
        }
    }
}

/** Label over value, read as a single item. A null value is shown as not available. */
@Composable
internal fun Metric(label: String, value: String?, modifier: Modifier = Modifier) {
    Column(modifier = modifier.semantics(mergeDescendants = true) {}) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value ?: stringResource(R.string.workout_not_available),
            style = if (value == null) {
                MaterialTheme.typography.bodyMedium
            } else {
                MaterialTheme.typography.titleMedium
            },
        )
    }
}

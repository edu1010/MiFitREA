package dev.mifitrea.ui.health

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mifitrea.R
import java.time.Instant
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** Frame shared by the cards. Clickable only when [onClick] is given. */
@Composable
internal fun HealthCardFrame(
    title: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val body: @Composable () -> Unit = {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            content()
        }
    }
    if (onClick != null) {
        Card(onClick = onClick, modifier = modifier.fillMaxWidth()) { body() }
    } else {
        Card(modifier = modifier.fillMaxWidth()) { body() }
    }
}

@Composable
internal fun PendingText(modifier: Modifier = Modifier) {
    Text(stringResource(R.string.health_pending), style = MaterialTheme.typography.bodyMedium, modifier = modifier)
}

@Composable
internal fun cardTitle(card: HealthCard): String = stringResource(
    when (card) {
        HealthCard.ACTIVITY -> R.string.health_card_activity
        HealthCard.WEIGHT -> R.string.health_card_weight
        HealthCard.WORKOUTS -> R.string.health_card_workouts
        HealthCard.SLEEP -> R.string.health_card_sleep
        HealthCard.HEART_RATE -> R.string.health_card_heart
        HealthCard.SPO2 -> R.string.health_card_spo2
        HealthCard.STRESS -> R.string.health_card_stress
        HealthCard.VITALITY -> R.string.health_card_vitality
        HealthCard.GOALS -> R.string.health_card_goals
    },
)

@Composable
internal fun stageName(stage: SleepStage): String = stringResource(
    when (stage) {
        SleepStage.AWAKE -> R.string.health_stage_awake
        SleepStage.LIGHT -> R.string.health_stage_light
        SleepStage.DEEP -> R.string.health_stage_deep
        SleepStage.REM -> R.string.health_stage_rem
    },
)

@Composable
internal fun stressName(band: StressBand): String = stringResource(
    when (band) {
        StressBand.RELAXED -> R.string.health_stress_relaxed
        StressBand.NORMAL -> R.string.health_stress_normal
        StressBand.MEDIUM -> R.string.health_stress_medium
        StressBand.HIGH -> R.string.health_stress_high
    },
)

@Composable
internal fun levelName(level: EffortLevel): String = stringResource(
    when (level) {
        EffortLevel.LOW -> R.string.health_level_low
        EffortLevel.MEDIUM -> R.string.health_level_medium
        EffortLevel.HIGH -> R.string.health_level_high
    },
)

/** Concentric rings. A null progress draws only its track. [description] replaces the visual for screen readers. */
@Composable
internal fun ActivityRings(progress: List<Float?>, description: String, modifier: Modifier = Modifier, size: Dp = 120.dp) {
    val colors = listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.secondary)
    val track = MaterialTheme.colorScheme.surfaceVariant
    Canvas(modifier.size(size).clearAndSetSemantics { contentDescription = description }) {
        val stroke = this.size.minDimension / 14f
        progress.forEachIndexed { i, p ->
            val inset = stroke / 2 + i * (stroke * 1.5f)
            val arcSize = Size(this.size.width - 2 * inset, this.size.height - 2 * inset)
            val topLeft = Offset(inset, inset)
            drawArc(track, 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
            if (p != null && p > 0f) {
                drawArc(colors[i % colors.size], -90f, 360f * p, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            }
        }
    }
}

/** One bar per day; a null value leaves its slot blank (missing, not zero). */
@Composable
internal fun DayBars(
    days: List<LocalDate>,
    values: List<Double?>,
    description: String,
    locale: Locale,
    modifier: Modifier = Modifier,
    barHeight: Dp = 96.dp,
) {
    val color = MaterialTheme.colorScheme.primary
    val max = values.filterNotNull().maxOrNull()?.takeIf { it > 0 } ?: 1.0
    Column(modifier.clearAndSetSemantics { contentDescription = description }) {
        Canvas(Modifier.fillMaxWidth().height(barHeight)) {
            val slot = size.width / values.size.coerceAtLeast(1)
            values.forEachIndexed { i, v ->
                if (v != null) {
                    val h = (v / max).toFloat() * size.height
                    drawRect(color, Offset(i * slot + slot * 0.2f, size.height - h), Size(slot * 0.6f, h))
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            days.forEach {
                Text(
                    it.dayOfWeek.getDisplayName(TextStyle.NARROW, locale),
                    style = MaterialTheme.typography.labelSmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** Line over time. The line breaks where two points are more than [maxGapSeconds] apart. */
@Composable
internal fun TimeLine(
    points: List<TimedValue>,
    yMin: Double,
    yMax: Double,
    description: String,
    modifier: Modifier = Modifier,
    maxGapSeconds: Long = 3 * 3600,
    height: Dp = 96.dp,
) {
    val color = MaterialTheme.colorScheme.primary
    val sorted = points.sortedBy { it.time }
    Canvas(modifier.fillMaxWidth().height(height).clearAndSetSemantics { contentDescription = description }) {
        if (sorted.size < 2) return@Canvas
        val t0 = sorted.first().time.toEpochMilli().toDouble()
        val span = (sorted.last().time.toEpochMilli() - sorted.first().time.toEpochMilli()).coerceAtLeast(1).toDouble()
        fun x(t: Instant) = (((t.toEpochMilli() - t0) / span) * size.width).toFloat()
        fun y(v: Double) = (size.height - ((v.coerceIn(yMin, yMax) - yMin) / (yMax - yMin)) * size.height).toFloat()
        val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        var path = Path()
        var open = false
        sorted.forEachIndexed { i, p ->
            val gap = i > 0 && p.time.epochSecond - sorted[i - 1].time.epochSecond > maxGapSeconds
            if (gap || !open) {
                if (open) drawPath(path, color, style = stroke)
                path = Path().also { it.moveTo(x(p.time), y(p.value)) }
                open = true
            } else {
                path.lineTo(x(p.time), y(p.value))
            }
        }
        if (open) drawPath(path, color, style = stroke)
    }
}

/** Horizontal band of sleep stages: awake on top, deep at the bottom. Time without a span stays blank. */
@Composable
internal fun SleepTimeline(night: SleepNight, description: String, modifier: Modifier = Modifier, height: Dp = 96.dp) {
    val colors = mapOf(
        SleepStage.AWAKE to MaterialTheme.colorScheme.error,
        SleepStage.REM to MaterialTheme.colorScheme.tertiary,
        SleepStage.LIGHT to MaterialTheme.colorScheme.secondary,
        SleepStage.DEEP to MaterialTheme.colorScheme.primary,
    )
    val rows = listOf(SleepStage.AWAKE, SleepStage.REM, SleepStage.LIGHT, SleepStage.DEEP)
    Canvas(modifier.fillMaxWidth().height(height).clearAndSetSemantics { contentDescription = description }) {
        val start = night.inBedStart.toEpochMilli()
        val total = (night.inBedEnd.toEpochMilli() - start).coerceAtLeast(1).toDouble()
        val rowH = size.height / rows.size
        night.spans.forEach { s ->
            val x0 = (((s.start.toEpochMilli() - start) / total) * size.width).toFloat()
            val x1 = (((s.end.toEpochMilli() - start) / total) * size.width).toFloat()
            drawRect(colors.getValue(s.stage), Offset(x0, rows.indexOf(s.stage) * rowH + 2f), Size((x1 - x0).coerceAtLeast(1f), rowH - 4f))
        }
    }
}

/** Share of each stage in one bar, with a colour key as text underneath. */
@Composable
internal fun StageBar(summary: SleepSummary, description: String, modifier: Modifier = Modifier) {
    val colors = mapOf(
        SleepStage.AWAKE to MaterialTheme.colorScheme.error,
        SleepStage.LIGHT to MaterialTheme.colorScheme.secondary,
        SleepStage.DEEP to MaterialTheme.colorScheme.primary,
        SleepStage.REM to MaterialTheme.colorScheme.tertiary,
    )
    val total = summary.perStage.values.sumOf { it.seconds }.coerceAtLeast(1)
    Canvas(modifier.fillMaxWidth().height(20.dp).clearAndSetSemantics { contentDescription = description }) {
        var x = 0f
        SleepStage.entries.forEach { st ->
            val w = (summary.perStage.getValue(st).seconds.toFloat() / total) * size.width
            drawRect(colors.getValue(st), Offset(x, 0f), Size(w, size.height))
            x += w
        }
    }
}

internal fun Modifier.semanticsLabel(label: String): Modifier = semantics { contentDescription = label }

package dev.mifitrea.ui.faces

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import java.time.LocalDateTime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Proportion of the Smart Band 10 screen: tall and narrow. Only an approximation, not its pixel size. */
const val BAND_ASPECT = 0.42f

/** Text drawn on a face. Complication values other than the date are examples, never read from the band. */
class FaceTexts(private val labels: Map<Complication, String>, private val values: Map<Complication, String>) {
    fun label(c: Complication): String = labels[c].orEmpty()
    fun value(c: Complication): String = values[c].orEmpty()
}

/**
 * Draws one design with the user's colors at the given time. The canvas is a decorative picture: the caller adds
 * the description for accessibility with [description].
 */
@Composable
fun FacePreview(
    design: FaceDesign,
    custom: FaceCustomization,
    now: LocalDateTime,
    texts: FaceTexts,
    description: String,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val fitted = remember(design, custom) { custom.fitted(design) }
    Canvas(
        modifier = modifier
            .aspectRatio(BAND_ASPECT)
            .semantics { contentDescription = description },
    ) {
        drawFace(measurer, design, fitted, now, texts)
    }
}

private fun DrawScope.drawFace(
    measurer: TextMeasurer,
    design: FaceDesign,
    custom: FaceCustomization,
    now: LocalDateTime,
    texts: FaceTexts,
) {
    val w = size.width
    val h = size.height
    val corner = w * 0.26f
    val screen = Path().apply { addRoundRect(RoundRect(0f, 0f, w, h, CornerRadius(corner))) }
    val accent = Color(custom.accent.argb)
    val back = Color(custom.backdrop.argb)

    clipPath(screen) {
        drawRect(back)
        val time = now.toLocalTime()
        when (design.style) {
            FaceStyle.AURORA -> aurora(measurer, accent, time, custom, texts)
            FaceStyle.PULSE -> pulse(measurer, accent, time, custom, texts)
            FaceStyle.MONO -> mono(measurer, accent, time, custom, texts)
            FaceStyle.ORBIT -> orbit(measurer, accent, time, custom, texts)
            FaceStyle.GRID -> grid(measurer, accent, time, custom, texts)
            FaceStyle.TIDE -> tide(measurer, accent, time, custom, texts)
        }
    }
    // Bezel on top, so that every design reads as the band screen on any list background.
    drawRoundRect(
        color = Color(0xFF59616B),
        cornerRadius = CornerRadius(corner),
        style = Stroke(width = w * 0.025f),
    )
}

// ---------- designs ----------

private fun DrawScope.aurora(
    m: TextMeasurer, accent: Color, time: java.time.LocalTime, custom: FaceCustomization, texts: FaceTexts,
) {
    val w = size.width
    val h = size.height
    drawRect(
        brush = Brush.radialGradient(
            listOf(accent.copy(alpha = 0.45f), Color.Transparent),
            center = Offset(w * 0.5f, h * 0.02f),
            radius = w * 1.1f,
        ),
    )
    // Three soft ribbons across the lower half.
    for (i in 0 until 3) {
        val y = h * (0.56f + i * 0.045f)
        val ribbon = Path().apply {
            moveTo(0f, y)
            cubicTo(w * 0.3f, y - h * 0.07f, w * 0.65f, y + h * 0.07f, w, y - h * 0.02f)
        }
        drawPath(ribbon, accent.copy(alpha = 0.55f - i * 0.15f), style = Stroke(width = w * 0.035f, cap = StrokeCap.Round))
    }
    val size1 = w * 0.6f
    val top = h * 0.05f
    val a = centered(m, digitalHours(time), w * 0.5f, top, size1, accent, FontWeight.Bold)
    centered(m, digitalMinutes(time), w * 0.5f, top + a * 0.88f, size1, Color.White, FontWeight.Bold)
    slots(m, accent, custom, texts, h * 0.74f, h * 0.95f)
}

private fun DrawScope.pulse(
    m: TextMeasurer, accent: Color, time: java.time.LocalTime, custom: FaceCustomization, texts: FaceTexts,
) {
    val w = size.width
    val h = size.height
    val size1 = w * 0.5f
    val top = h * 0.04f
    val a = centered(m, digitalHours(time), w * 0.5f, top, size1, Color.White, FontWeight.ExtraBold)
    val b = centered(m, digitalMinutes(time), w * 0.5f, top + a * 0.85f, size1, accent, FontWeight.ExtraBold)
    // A heartbeat line, drawn from a fixed shape.
    val baseline = top + a * 0.85f + b + h * 0.03f
    val beat = Path().apply {
        moveTo(w * 0.08f, baseline)
        lineTo(w * 0.34f, baseline)
        lineTo(w * 0.42f, baseline - h * 0.045f)
        lineTo(w * 0.5f, baseline + h * 0.05f)
        lineTo(w * 0.58f, baseline - h * 0.085f)
        lineTo(w * 0.66f, baseline)
        lineTo(w * 0.92f, baseline)
    }
    drawPath(beat, accent, style = Stroke(width = w * 0.03f, cap = StrokeCap.Round))
    slots(m, accent, custom, texts, baseline + h * 0.04f, h * 0.96f)
}

private fun DrawScope.mono(
    m: TextMeasurer, accent: Color, time: java.time.LocalTime, custom: FaceCustomization, texts: FaceTexts,
) {
    val w = size.width
    val h = size.height
    val size1 = w * 0.52f
    val a = centered(m, digitalHours(time), w * 0.5f, h * 0.3f, size1, Color.White, FontWeight.Light)
    drawLine(accent, Offset(w * 0.3f, h * 0.3f + a * 0.92f), Offset(w * 0.7f, h * 0.3f + a * 0.92f), w * 0.02f, StrokeCap.Round)
    centered(m, digitalMinutes(time), w * 0.5f, h * 0.3f + a * 0.88f, size1, Color.White, FontWeight.Light)
    slots(m, accent, custom, texts, h * 0.82f, h * 0.95f)
}

private fun DrawScope.orbit(
    m: TextMeasurer, accent: Color, time: java.time.LocalTime, custom: FaceCustomization, texts: FaceTexts,
) {
    val w = size.width
    val h = size.height
    val c = Offset(w * 0.5f, h * 0.36f)
    val outer = w * 0.42f
    val angles = handAngles(time)
    for (i in 1..3) {
        drawCircle(accent.copy(alpha = 0.18f + i * 0.08f), outer * i / 3f, c, style = Stroke(w * 0.012f))
    }
    // Hour and minute ride on their rings as dots; the second is a small satellite on the outer ring.
    drawLine(Color.White, c, polar(c, outer * 0.5f, angles.hour), w * 0.035f, StrokeCap.Round)
    drawLine(Color.White, c, polar(c, outer * 0.8f, angles.minute), w * 0.022f, StrokeCap.Round)
    drawCircle(accent, w * 0.03f, polar(c, outer * 0.66f, angles.hour))
    drawCircle(accent, w * 0.03f, polar(c, outer, angles.second))
    drawCircle(accent, w * 0.025f, c)
    slots(m, accent, custom, texts, h * 0.72f, h * 0.95f)
}

private fun DrawScope.grid(
    m: TextMeasurer, accent: Color, time: java.time.LocalTime, custom: FaceCustomization, texts: FaceTexts,
) {
    val w = size.width
    val h = size.height
    val c = Offset(w * 0.5f, h * 0.38f)
    val r = w * 0.44f
    val angles = handAngles(time)
    for (i in 0 until 60) {
        val major = i % 5 == 0
        val deg = i * 6f
        val from = polar(c, if (major) r * 0.82f else r * 0.91f, deg)
        val to = polar(c, r, deg)
        drawLine(if (major) accent else Color(0xFF8A929C), from, to, if (major) w * 0.022f else w * 0.01f, StrokeCap.Butt)
    }
    drawLine(Color.White, c, polar(c, r * 0.5f, angles.hour), w * 0.05f, StrokeCap.Square)
    drawLine(Color.White, c, polar(c, r * 0.76f, angles.minute), w * 0.034f, StrokeCap.Square)
    drawLine(accent, polar(c, -r * 0.14f, angles.second), polar(c, r * 0.8f, angles.second), w * 0.014f, StrokeCap.Round)
    drawCircle(accent, w * 0.035f, c)
    slots(m, accent, custom, texts, h * 0.76f, h * 0.95f)
}

private fun DrawScope.tide(
    m: TextMeasurer, accent: Color, time: java.time.LocalTime, custom: FaceCustomization, texts: FaceTexts,
) {
    val w = size.width
    val h = size.height
    // The water rises with the share of the day that has passed. It is a clock effect, not a measurement.
    val day = (time.hour * 60 + time.minute) / 1440f
    val level = h * (0.9f - 0.45f * day)
    for (layer in 0 until 2) {
        val phase = layer * 1.7f
        val wave = Path().apply {
            moveTo(0f, h)
            lineTo(0f, level)
            val steps = 24
            for (s in 0..steps) {
                val x = w * s / steps
                val y = level + sin(s / steps.toFloat() * 2f * PI.toFloat() * 1.5f + phase) * h * 0.018f + layer * h * 0.025f
                lineTo(x, y)
            }
            lineTo(w, h)
            close()
        }
        drawPath(wave, accent.copy(alpha = 0.32f + layer * 0.25f))
    }
    val size1 = w * 0.56f
    val a = centered(m, digitalHours(time), w * 0.5f, h * 0.05f, size1, Color.White, FontWeight.SemiBold)
    centered(m, digitalMinutes(time), w * 0.5f, h * 0.05f + a * 0.88f, size1, accent, FontWeight.SemiBold)
    slots(m, Color.White, custom, texts, h * 0.74f, h * 0.96f)
}

// ---------- helpers ----------

private fun polar(center: Offset, radius: Float, degrees: Float): Offset {
    val rad = degrees * PI.toFloat() / 180f
    return Offset(center.x + radius * sin(rad), center.y - radius * cos(rad))
}

/** Draws [text] horizontally centered on [cx]. Returns the height used. */
private fun DrawScope.centered(
    m: TextMeasurer,
    text: String,
    cx: Float,
    top: Float,
    sizePx: Float,
    color: Color,
    weight: FontWeight = FontWeight.Normal,
): Float {
    val layout = m.measure(
        text = text,
        style = TextStyle(color = color, fontSize = sizePx.toSp(), fontWeight = weight),
        overflow = TextOverflow.Ellipsis,
        softWrap = false,
        maxLines = 1,
        constraints = Constraints(maxWidth = (size.width * 0.92f).toInt().coerceAtLeast(1)),
    )
    drawText(layout, topLeft = Offset(cx - layout.size.width / 2f, top))
    return layout.size.height.toFloat()
}

/** The complications, one under another between [top] and [bottom]. Empty slots leave their space blank. */
private fun DrawScope.slots(
    m: TextMeasurer,
    accent: Color,
    custom: FaceCustomization,
    texts: FaceTexts,
    top: Float,
    bottom: Float,
) {
    val count = custom.complications.size
    if (count == 0) return
    val rowHeight = (bottom - top) / count
    custom.complications.forEachIndexed { index, c ->
        if (c == Complication.NONE) return@forEachIndexed
        val y = top + rowHeight * index
        val labelSize = rowHeight * 0.26f
        val used = centered(m, texts.label(c), size.width * 0.5f, y, labelSize, Color(0xFFB3BAC2))
        centered(m, texts.value(c), size.width * 0.5f, y + used * 0.95f, rowHeight * 0.42f, accent, FontWeight.Bold)
    }
}

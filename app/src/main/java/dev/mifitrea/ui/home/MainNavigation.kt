package dev.mifitrea.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun MainNavigation(tab: Tab, select: (Tab) -> Unit) {
    val config = LocalConfiguration.current
    val compact = config.screenWidthDp / config.fontScale < 300f
    NavigationBar(windowInsets = WindowInsets(0, 0, 0, 0)) {
        Tab.entries.forEach { item ->
            val name = stringResource(item.title)
            NavigationBarItem(
                modifier = Modifier.testTag("tab_${item.name}").semantics {
                    if (compact) contentDescription = name
                },
                selected = item == tab, onClick = { select(item) },
                label = if (compact) null else ({ Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) }),
                icon = { TabIcon(item) },
                colors = NavigationBarItemDefaults.colors(
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                ),
            )
        }
    }
}

@Composable
private fun TabIcon(item: Tab) {
    val ink = LocalContentColor.current
    Canvas(Modifier.size(25.dp)) {
        val u = size.width / 24
        val line = Stroke(1.9f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun point(x: Int, y: Int) = Offset(u * x, u * y)
        fun stroke(vararg xy: Int) {
            val path = Path().apply {
                moveTo(xy[0] * u, xy[1] * u)
                for (i in 2 until xy.size step 2) lineTo(xy[i] * u, xy[i + 1] * u)
            }
            drawPath(path, ink, style = line)
        }
        when (item) {
            Tab.HEALTH -> {
                drawArc(ink, 15f, 294f, false, point(2, 2), Size(20*u, 20*u), style = line)
                drawArc(ink, 65f, 280f, false, point(6, 6), Size(12*u, 12*u), style = line)
                drawCircle(ink, 2*u)
            }
            Tab.TRAINING -> {
                drawCircle(ink, 2.2f*u, point(16, 4))
                stroke(3, 10, 8, 6, 14, 8, 17, 12, 21, 12)
                stroke(13, 8, 9, 14, 15, 16, 16, 22)
                stroke(9, 14, 6, 19, 2, 19)
            }
            Tab.BAND -> {
                drawRoundRect(ink, point(6, 4), Size(12*u, 16*u), CornerRadius(5*u), style = line)
                stroke(10, 2, 14, 2)
                stroke(10, 22, 14, 22)
                stroke(12, 8, 12, 12, 15, 13)
            }
            Tab.SCALE -> {
                drawRoundRect(ink, point(2, 2), Size(20*u, 20*u), CornerRadius(5*u), style = line)
                drawArc(ink, 215f, 110f, false, point(6, 6), Size(12*u, 12*u), style = line)
                stroke(12, 12, 14, 9)
                drawCircle(ink, 1.6f*u, point(12, 17))
            }
            Tab.SETTINGS -> for (i in 0..2) {
                val x = listOf(8, 16, 10)[i]
                val y = 5 + i * 7
                stroke(3, y, x-3, y)
                stroke(x+3, y, 21, y)
                drawCircle(ink, 2.5f*u, point(x, y), style = line)
            }
        }
    }
}

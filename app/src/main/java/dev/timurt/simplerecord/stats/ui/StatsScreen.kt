package dev.timurt.simplerecord.stats.ui

import androidx.compose.foundation.lazy.LazyColumn
import android.text.format.Formatter
import dev.timurt.simplerecord.core.text.displayName
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.ui.SEP
import dev.timurt.simplerecord.library.ui.LibraryViewModel
import dev.timurt.simplerecord.stats.Bucket
import dev.timurt.simplerecord.stats.Stats
import dev.timurt.simplerecord.stats.StatsPeriod
import dev.timurt.simplerecord.ui.theme.LocalChartColors
import dev.timurt.simplerecord.ui.theme.LocalOsColors
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

@Composable
fun StatsScreen(vm: LibraryViewModel, title: @Composable () -> Unit, contentPadding: PaddingValues) {
    val stats by vm.stats.collectAsStateWithLifecycle()
    val period by vm.period.collectAsStateWithLifecycle()
    val names by vm.names.collectAsStateWithLifecycle()
    // As on the recordings tab: the title scrolls away, the period stays at the top.
    LazyColumn(
        Modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding()),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = contentPadding.calculateBottomPadding() + 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { title() }
        stickyHeader {
            Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(vertical = 8.dp)) {
                PeriodSelector(period, vm::setPeriod)
            }
        }
        val s = stats ?: return@LazyColumn
        item { KpiGrid(s) }
        if (s.calls == 0) {
            item {
                Text(
                    stringResource(R.string.stats_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@LazyColumn
        }
        item {
            ChartCard(stringResource(if (s.bucketDays == 1) R.string.stats_calls_per_day else R.string.stats_calls_per_week)) {
                CallsChart(s)
            }
        }
        item { ChartCard(stringResource(R.string.stats_direction_title)) { DirectionSplit(s) } }
        if (s.top.isNotEmpty()) item { ChartCard(stringResource(R.string.stats_top_title)) { TopNumbers(s, names) } }
    }
}

/** Pill segmented control as in OxygenOS: grey track, the selected segment is a raised pill. */
@Composable
private fun PeriodSelector(period: StatsPeriod, onSelect: (StatsPeriod) -> Unit) {
    val options = listOf(StatsPeriod.Week to R.string.period_week, StatsPeriod.Month to R.string.period_month, StatsPeriod.All to R.string.period_all)
    val track = LocalOsColors.current.segmentTrack
    val pill = LocalOsColors.current.segmentPill
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(track)
            .padding(3.dp),
    ) {
        options.forEach { (value, label) ->
            val selected = period == value
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) pill else Color.Transparent)
                    .clickable { onSelect(value) }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(label),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun KpiGrid(stats: Stats) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatTile(stringResource(R.string.stats_calls), stats.calls.toString(), Modifier.weight(1f))
            StatTile(stringResource(R.string.stats_talk_time), talkTime(stats.talkMs), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatTile(stringResource(R.string.stats_average), talkTime(stats.averageMs), Modifier.weight(1f))
            StatTile(stringResource(R.string.stats_storage), Formatter.formatShortFileSize(context, stats.bytes), Modifier.weight(1f))
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier) {
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun ChartCard(title: String, content: @Composable () -> Unit) {
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun Legend(selectedText: String?) {
    val colors = LocalChartColors.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        LegendKey(colors.incoming, stringResource(R.string.legend_incoming))
        LegendKey(colors.outgoing, stringResource(R.string.legend_outgoing))
        Spacer(Modifier.weight(1f))
        if (selectedText != null) {
            Text(selectedText, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun LegendKey(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CallsChart(stats: Stats) {
    val colors = LocalChartColors.current
    val locale = LocalConfiguration.current.locales[0]
    val measurer = rememberTextMeasurer()
    val axisStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    val highlight = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    var selected by remember(stats) { mutableStateOf<Int?>(null) }

    val buckets = stats.buckets
    val maxTotal = buckets.maxOf { it.total }
    val (axisMax, step) = niceAxis(maxTotal)
    val dayFormat = remember(locale) { SimpleDateFormat("d MMM", locale) }
    val weekdayFormat = remember(locale) { SimpleDateFormat("EEEEE", locale) }

    val selectedText = selected?.let { i ->
        val b = buckets[i]
        stringResource(R.string.stats_bucket_summary, dayFormat.format(Date(b.startMs)), b.incoming, b.outgoing)
    }
    Legend(selectedText)

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(200.dp)
            .pointerInput(buckets) {
                detectTapGestures { pos ->
                    val left = AXIS_WIDTH.toPx()
                    if (pos.x < left) return@detectTapGestures
                    val slot = (size.width - left) / buckets.size
                    val index = ((pos.x - left) / slot).toInt().coerceIn(0, buckets.lastIndex)
                    selected = if (selected == index) null else index
                }
            },
    ) {
        val left = AXIS_WIDTH.toPx()
        val bottomLabels = 18.dp.toPx()
        val chartBottom = size.height - bottomLabels
        val chartHeight = chartBottom - 6.dp.toPx()
        val slot = (size.width - left) / buckets.size
        val barWidth = minOf(24.dp.toPx(), slot * 0.62f)
        val gap = 2.dp.toPx()
        val radius = 4.dp.toPx()
        fun y(value: Int) = chartBottom - chartHeight * value / axisMax

        var tick = 0
        while (tick <= axisMax) {
            val ty = y(tick)
            drawLine(gridColor, Offset(left, ty), Offset(size.width, ty), strokeWidth = 1f)
            val label = measurer.measure(tick.toString(), axisStyle)
            drawText(label, topLeft = Offset(left - label.size.width - 6.dp.toPx(), ty - label.size.height / 2))
            tick += step
        }

        buckets.forEachIndexed { i, b ->
            val cx = left + slot * i + slot / 2
            if (selected == i) drawRect(highlight, topLeft = Offset(left + slot * i, 0f), size = Size(slot, chartBottom))
            val x = cx - barWidth / 2
            val inTop = y(b.incoming)
            val outTop = y(b.incoming + b.outgoing)
            val hasOut = b.outgoing > 0
            if (b.incoming > 0) bar(x, inTop, barWidth, chartBottom, colors.incoming, if (hasOut) 0f else radius)
            if (hasOut) {
                val segBottom = if (b.incoming > 0) inTop - gap else chartBottom
                bar(x, outTop, barWidth, segBottom, colors.outgoing, radius)
            }
            val label = xLabel(b, i, buckets.size, stats.bucketDays, dayFormat, weekdayFormat)
            if (label != null) {
                val m = measurer.measure(label, axisStyle)
                val lx = (cx - m.size.width / 2).coerceIn(left, size.width - m.size.width)
                drawText(m, topLeft = Offset(lx, chartBottom + 4.dp.toPx()))
            }
        }
    }
}

/** A bar segment: square at the bottom, rounded top only when it is the top of the stack. */
private fun DrawScope.bar(x: Float, top: Float, width: Float, bottom: Float, color: Color, radius: Float) {
    if (bottom - top < 1f) return
    val r = CornerRadius(minOf(radius, (bottom - top) / 2))
    val path = Path().apply {
        addRoundRect(RoundRect(x, top, x + width, bottom, topLeftCornerRadius = r, topRightCornerRadius = r))
    }
    drawPath(path, color)
}

private fun xLabel(b: Bucket, i: Int, count: Int, bucketDays: Int, day: SimpleDateFormat, weekday: SimpleDateFormat): String? {
    val date = Date(b.startMs)
    return when {
        bucketDays == 1 && count <= 7 -> weekday.format(date)
        bucketDays == 1 -> if ((count - 1 - i) % 7 == 0) day.format(date) else null
        else -> if ((count - 1 - i) % 3 == 0) day.format(date) else null
    }
}

/** Rounded axis maximum and step (1, 2 or 5 times a power of ten) giving about four gridlines. */
private fun niceAxis(max: Int): Pair<Int, Int> {
    if (max <= 4) return 4 to 1
    val raw = max / 4.0
    val magnitude = 10.0.pow(kotlin.math.floor(log10(raw)))
    val step = listOf(1, 2, 5, 10).map { (it * magnitude).toInt().coerceAtLeast(1) }.first { it >= raw }
    return (ceil(max.toDouble() / step) * step).toInt() to step
}

@Composable
private fun DirectionSplit(stats: Stats) {
    val colors = LocalChartColors.current
    val total = (stats.incoming + stats.outgoing).coerceAtLeast(1)
    val inShare = stats.incoming.toFloat() / total
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp))) {
            if (stats.incoming > 0) Box(Modifier.weight(inShare.coerceAtLeast(0.001f)).fillMaxSize().background(colors.incoming))
            if (stats.incoming > 0 && stats.outgoing > 0) Spacer(Modifier.width(2.dp))
            if (stats.outgoing > 0) Box(Modifier.weight((1 - inShare).coerceAtLeast(0.001f)).fillMaxSize().background(colors.outgoing))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            // Rounded once, the other part is the remainder, so the two always add up to 100.
            val inPercent = (inShare * 100).roundToInt()
            ShareLabel(colors.incoming, stringResource(R.string.legend_incoming), stats.incoming, inPercent)
            ShareLabel(colors.outgoing, stringResource(R.string.legend_outgoing), stats.outgoing, 100 - inPercent)
        }
    }
}

@Composable
private fun ShareLabel(color: Color, label: String, count: Int, percent: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Column {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("$count$SEP$percent%", style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun TopNumbers(stats: Stats, names: Map<String, String>) {
    val locale = LocalConfiguration.current.locales[0]
    val maxTalk = stats.top.maxOf { it.talkMs }.coerceAtLeast(1)
    val bar = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        stats.top.forEach { n ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        displayName(n.number, names, stringResource(R.string.unknown_number)),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        pluralStringResource(R.plurals.stats_calls_count, n.calls, n.calls) + SEP + talkTime(n.talkMs),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(track)) {
                    Box(Modifier.fillMaxWidth(n.talkMs.toFloat() / maxTalk).fillMaxSize().clip(RoundedCornerShape(3.dp)).background(bar))
                }
            }
        }
    }
}

@Composable
fun talkTime(ms: Long): String {
    val totalMin = ms / 60_000
    val h = totalMin / 60
    val m = totalMin % 60
    return when {
        h > 0 -> stringResource(R.string.talk_hours_minutes, h, m)
        totalMin > 0 -> stringResource(R.string.talk_minutes, totalMin)
        else -> stringResource(R.string.talk_seconds, ms / 1000)
    }
}

private val AXIS_WIDTH = 28.dp

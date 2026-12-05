package com.welland.a1

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.welland.a1.data.FamilyProfile
import com.welland.a1.data.Measurement
import com.welland.a1.data.Metric
import com.welland.a1.data.TrendPoint
import com.welland.a1.data.dailyTrend
import java.time.LocalDate

@Composable
internal fun HistoryScreen(
    profile: FamilyProfile,
    records: List<Measurement>,
    exportEnabled: Boolean,
    export: () -> Unit,
    showDetails: (Measurement) -> Unit,
) {
    var metric by rememberSaveable(profile.id) { mutableStateOf(Metric.WEIGHT) }
    val trend = remember(records, metric) { dailyTrend(records, metric) }
    val byDay = remember(records) { records.groupBy { it.capturedAt.localDate } }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = ScreenPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("每日记录", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                OutlinedButton(onClick = export, enabled = exportEnabled && records.isNotEmpty()) { Text("导出 CSV") }
            }
        }
        if (records.isEmpty()) {
            item {
                Panel {
                    Text("${profile.name} 暂无测量记录", style = MaterialTheme.typography.titleMedium)
                    Text("完成称量后，可以在这里查看每日记录和趋势。", color = MutedInk)
                }
            }
        } else {
            item {
                Panel {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Metric.entries.forEach { option ->
                            FilterChip(
                                selected = metric == option,
                                onClick = { metric = option },
                                label = { Text(metricLabel(option)) },
                            )
                        }
                    }
                    if (trend.isEmpty()) {
                        Text("暂无有效体脂记录。", style = MaterialTheme.typography.bodyMedium, color = MutedInk)
                    } else {
                        TrendChart(trend, metric)
                    }
                }
            }
            byDay.forEach { (date, entries) ->
                item(key = "date-$date") {
                    Text(
                        date,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 8.dp, start = 2.dp),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                items(entries, key = { it.id }) { measurement ->
                    Panel {
                        HistoryRow(measurement)
                        TextButton(onClick = { showDetails(measurement) }) { Text("身体成分详情") }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(measurement: Measurement) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(measurementTime(measurement), style = MaterialTheme.typography.labelLarge, color = MutedInk)
            Text("${number(measurement.weightKg, 2)} kg", style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(measurement.bodyFatPercent?.let { "体脂 ${number(it)}%（估算）" } ?: "体脂暂无",
                style = MaterialTheme.typography.bodyMedium)
            measurement.bmi?.let { Text("BMI ${number(it)}", color = MutedInk, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

internal fun metricLabel(metric: Metric): String = if (metric == Metric.WEIGHT) "体重" else "体脂率（估算）"

@Composable
private fun TrendChart(points: List<TrendPoint>, metric: Metric) {
    val unit = if (metric == Metric.WEIGHT) " kg" else "%"
    val latest = points.last()
    val lastValue = number(latest.value, if (metric == Metric.WEIGHT) 2 else 1) + unit
    val min = points.minOf { it.value }
    val max = points.maxOf { it.value }
    val margin = maxOf((max - min) * 0.15, 0.3)
    val startDay = LocalDate.parse(points.first().localDate).toEpochDay()
    val endDay = LocalDate.parse(latest.localDate).toEpochDay()
    val shade = Green.copy(alpha = 0.17f)
    val days = remember(points) { points.map { LocalDate.parse(it.localDate).toEpochDay() } }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
        Text(lastValue, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text("最近有效值", color = MutedInk, style = MaterialTheme.typography.labelMedium)
    }
    Canvas(
        Modifier.fillMaxWidth().height(132.dp).semantics {
            contentDescription = "${metricLabel(metric)}趋势，${points.size} 个记录日，最近 $lastValue"
        },
    ) {
        val padding = 7.dp.toPx()
        val width = size.width - 2 * padding
        val height = size.height - 2 * padding
        repeat(3) { index ->
            val y = padding + height * index / 2f
            drawLine(Hairline, Offset(padding, y), Offset(size.width - padding, y), 1.dp.toPx())
        }
        val xy = points.mapIndexed { index, point ->
            val horizontal = if (startDay == endDay) 0.5f else (days[index] - startDay).toFloat() / (endDay - startDay)
            val vertical = ((max + margin - point.value) / (max - min + 2 * margin)).toFloat()
            Offset(padding + width * horizontal, padding + height * vertical)
        }
        if (xy.size > 1) {
            val line = Path().apply {
                moveTo(xy.first().x, xy.first().y)
                xy.drop(1).forEach { lineTo(it.x, it.y) }
            }
            val fill = Path().apply {
                addPath(line)
                lineTo(xy.last().x, size.height - padding)
                lineTo(xy.first().x, size.height - padding)
                close()
            }
            drawPath(fill, Brush.verticalGradient(listOf(shade, Green.copy(alpha = 0.01f))))
            drawPath(line, Green, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        val marked = if (xy.size <= 30) xy else listOf(xy.last())
        marked.forEach { drawCircle(Green, radius = 3.5.dp.toPx(), center = it) }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(points.first().localDate, color = MutedInk, style = MaterialTheme.typography.labelMedium)
        if (points.size > 1) Text(latest.localDate, color = MutedInk, style = MaterialTheme.typography.labelMedium)
    }
    HorizontalDivider(color = Hairline)
    Text("每天显示最后一个有效值。", color = MutedInk, style = MaterialTheme.typography.bodySmall)
}

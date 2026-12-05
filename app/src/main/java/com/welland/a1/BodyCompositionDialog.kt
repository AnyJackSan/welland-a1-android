package com.welland.a1

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.welland.a1.data.Measurement
import com.welland.a1.scale.estimateBodyComposition

@Composable
internal fun BodyCompositionDialog(measurement: Measurement, dismiss: () -> Unit) {
    val estimate = estimateBodyComposition(measurement.weightKg, measurement.bodyFatPercent)
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("身体成分详情") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(measurementTime(measurement, includeDate = true), color = MutedInk,
                    style = MaterialTheme.typography.labelMedium)
                MetricLine("实测体重", "${number(measurement.weightKg, 2)} kg")
                measurement.bmi?.let { MetricLine("BMI", number(it)) }
                measurement.impedanceOhm?.let { MetricLine("换算阻抗", "${number(it)} Ω") }
                HorizontalDivider(color = Hairline)
                if (estimate == null) {
                    Text("这次记录缺少有效的体脂估算，无法推算更多指标。", color = MutedInk)
                } else {
                    Text("身体成分估算", color = Green, fontWeight = FontWeight.SemiBold)
                    MetricLine("体脂率", "${number(checkNotNull(measurement.bodyFatPercent))}%")
                    MetricLine("体水分率", "${number(estimate.bodyWaterPercent)}%")
                    MetricLine("身体水分量", "${number(estimate.bodyWaterKg)} kg")
                    MetricLine("脂肪量", "${number(estimate.fatMassKg)} kg")
                    MetricLine("去脂体重", "${number(estimate.fatFreeMassKg)} kg")
                    MetricLine("基础代谢", "${number(estimate.basalMetabolismKcalPerDay, 0)} 千卡/天")
                    Text("身体水分按去脂体重的 73% 推算。基础代谢采用 Cunningham 公式。",
                        color = MutedInk, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text("完成") } },
    )
}

@Composable
private fun MetricLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), color = MutedInk)
        Text(value, fontWeight = FontWeight.Medium, color = Ink)
    }
}

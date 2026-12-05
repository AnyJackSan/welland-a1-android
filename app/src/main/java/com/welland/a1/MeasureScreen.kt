package com.welland.a1

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.welland.a1.data.FamilyProfile
import com.welland.a1.data.Measurement
import com.welland.a1.scale.ScaleProgress
import com.welland.a1.scale.ScaleStage
import com.welland.a1.scale.estimateBodyComposition
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun MeasureScreen(
    profile: FamilyProfile,
    records: List<Measurement>,
    progress: ScaleProgress?,
    saving: Boolean,
    error: String?,
    enabled: Boolean,
    start: () -> Unit,
    cancel: () -> Unit,
    openPermissions: () -> Unit,
    showDetails: (Measurement) -> Unit,
) {
    val latest = records.maxWithOrNull(compareBy({ it.capturedAt.epochMillis }, { it.id }))
    val waterPercent = latest?.let { estimateBodyComposition(it.weightKg, it.bodyFatPercent)?.bodyWaterPercent }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(ScreenPadding),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Surface(shape = CardShape, color = Color(0xFF164C3D)) {
            Column(
                Modifier.fillMaxWidth().background(
                    Brush.linearGradient(listOf(Color(0xFF143F33), Color(0xFF1D7055))),
                ).padding(24.dp),
            ) {
                Text(
                    "${profile.name} · 最近一次测量",
                    color = Color(0xFFE3F1E8),
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(Modifier.height(20.dp))
                Text("体重", color = Color(0xFFD5E9DB), style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        latest?.weightKg?.let { number(it, 2) } ?: "—",
                        color = Color.White,
                        style = MaterialTheme.typography.displayMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text("kg", color = Color(0xFFD5E9DB), modifier = Modifier.padding(bottom = 6.dp))
                }
                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("体脂率估算", color = Color(0xFFD5E9DB), style = MaterialTheme.typography.labelMedium)
                        Text(latest?.bodyFatPercent?.let { "${number(it, 1)}%" } ?: "—", color = Color.White,
                            style = MaterialTheme.typography.titleLarge)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("体水分率估算", color = Color(0xFFD5E9DB), style = MaterialTheme.typography.labelMedium)
                        Text(waterPercent?.let { "${number(it)}%" } ?: "—", color = Color.White,
                            style = MaterialTheme.typography.titleLarge)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("BMI", color = Color(0xFFD5E9DB), style = MaterialTheme.typography.labelMedium)
                        Text(latest?.bmi?.let { number(it, 1) } ?: "—", color = Color.White,
                            style = MaterialTheme.typography.titleLarge)
                    }
                }
                latest?.let {
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(measurementTime(it, includeDate = true), modifier = Modifier.weight(1f),
                            color = Color(0xFFE3F1E8), style = MaterialTheme.typography.labelMedium)
                        TextButton(
                            onClick = { showDetails(it) },
                            colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFFEDF9EE)),
                            enabled = enabled,
                        ) { Text("身体成分详情") }
                    }
                }
            }
        }

        Panel {
            if (progress == null) {
                Text("蓝牙称量", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("唤醒体脂秤后开始测量。测体脂时请赤脚接触电极并站稳。", color = MutedInk)
                Button(onClick = start, enabled = enabled, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Text("开始测量")
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(23.dp), strokeWidth = 2.dp)
                    Text(
                        if (saving) "正在保存" else when (progress.stage) {
                            ScaleStage.SCANNING -> "正在查找沃莱 A1"
                            ScaleStage.CONNECTING -> "正在连接体脂秤"
                            ScaleStage.WAITING_FOR_WEIGHT -> "正在等待体重稳定"
                            ScaleStage.WAITING_FOR_IMPEDANCE -> "体重已稳定，正在读取阻抗"
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                if (!saving) {
                    progress.weightKg?.let { Text("当前体重 ${number(it, 2)} kg", color = MutedInk) }
                }
                if (!saving) {
                    Text("请保持 App 在前台。", color = MutedInk, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = cancel) { Text("取消测量") }
                }
            }
            if (error != null) {
                Text(error, color = MaterialTheme.colorScheme.error)
            }
        }

        if (progress == null) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Info, contentDescription = null, tint = MutedInk, modifier = Modifier.size(18.dp))
                Column(Modifier.weight(1f)) {
                    Text("附近设备和精确位置权限用于发现这款秤。体脂估算适用于 17–62 岁。",
                        color = MutedInk, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = openPermissions, enabled = enabled) { Text("应用权限设置") }
                }
            }
        }
    }
}

private val FullTime = DateTimeFormatter.ofPattern("MM月dd日 HH:mm", Locale.SIMPLIFIED_CHINESE)
private val ClockTime = DateTimeFormatter.ofPattern("HH:mm", Locale.SIMPLIFIED_CHINESE)

internal fun measurementTime(measurement: Measurement, includeDate: Boolean = false): String {
    val capturedAt = measurement.capturedAt
    val time = Instant.ofEpochMilli(capturedAt.epochMillis).atOffset(ZoneOffset.ofTotalSeconds(capturedAt.zoneOffsetSeconds))
    return time.format(if (includeDate) FullTime else ClockTime)
}

internal fun number(value: Double, digits: Int = 1): String = String.format(Locale.ROOT, "%.${digits}f", value)

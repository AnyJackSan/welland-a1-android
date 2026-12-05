package com.welland.a1

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.welland.a1.data.AppMode
import com.welland.a1.data.FamilyProfile
import com.welland.a1.data.Metric
import com.welland.a1.data.ProfileSex
import com.welland.a1.health.HealthAvailability
import com.welland.a1.health.HealthSyncState

@Composable
internal fun ProfilesScreen(
    data: AppData,
    health: HealthSyncState,
    enabled: Boolean,
    addProfile: () -> Unit,
    editProfile: (FamilyProfile) -> Unit,
    changeMode: (AppMode) -> Unit,
    authorize: () -> Unit,
    openProvider: () -> Unit,
    openHealthSettings: () -> Unit,
    retrySync: () -> Unit,
    enableSync: () -> Unit,
    pauseSync: () -> Unit,
) {
    val family = data.settings.mode == AppMode.FAMILY
    val visibleMembers = if (family) data.profiles else listOfNotNull(data.profile)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(ScreenPadding),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(if (family) "家庭档案" else "个人档案", style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold)
        Panel {
            visibleMembers.forEachIndexed { index, profile ->
                if (index > 0) HorizontalDivider(color = Hairline)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val selected = family && profile.id == data.profile?.id
                        Text(
                            if (selected) "${profile.name} · 当前成员" else profile.name,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        val sex = if (profile.sex == ProfileSex.MALE) "男" else "女"
                        Text("${profile.age} 岁 · ${profile.heightCm} cm · $sex", color = MutedInk,
                            style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { editProfile(profile) }, enabled = enabled) { Text("编辑") }
                }
            }
            if (family) {
                OutlinedButton(onClick = addProfile, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                    Text("添加成员")
                }
            }
        }
        Panel {
            Text("使用模式", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                if (family) "家庭共用 · 各成员的健康记录保存在这部手机。"
                else "个人手机 · 当前使用 ${data.profile?.name.orEmpty()} 的档案。",
                color = MutedInk,
            )
            OutlinedButton(
                onClick = { changeMode(if (family) AppMode.INDIVIDUAL else AppMode.FAMILY) },
                enabled = enabled && !health.isSyncing,
            ) { Text(if (family) "切换为个人手机" else "切换为家庭共用") }
        }
        if (!family) {
            SyncPanel(
                data, health, enabled, authorize, openProvider, openHealthSettings, retrySync,
                enableSync, pauseSync,
            )
        }
    }
}

@Composable
private fun SyncPanel(
    data: AppData,
    health: HealthSyncState,
    enabled: Boolean,
    authorize: () -> Unit,
    openProvider: () -> Unit,
    openHealthSettings: () -> Unit,
    retrySync: () -> Unit,
    enableSync: () -> Unit,
    pauseSync: () -> Unit,
) {
    val syncOn = data.settings.healthConnectEnabled
    val ownerId = data.settings.healthConnectOwnerId
    val otherOwner = ownerId != null && ownerId != data.profile?.id
    val available = health.availability == HealthAvailability.AVAILABLE
    val hasPermission = health.metrics.values.any { it.permissionGranted }
    val hasPending = health.metrics.values.any { it.permissionGranted && it.pendingCount > 0 }
    Panel {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Health Connect", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (health.isSyncing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        }
        Text("授权后同步本人的新测量。体脂率以估算值同步。", color = MutedInk)
        when {
            otherOwner -> {
                val owner = data.profiles.firstOrNull { it.id == ownerId }?.name
                Text("这部手机的同步已绑定到 ${owner ?: "另一位成员"} 的档案。", color = MutedInk)
            }
            health.availability == HealthAvailability.PROVIDER_UPDATE_REQUIRED -> {
                Text("请安装或更新 Health Connect 后再授权。", color = MutedInk)
                OutlinedButton(onClick = openProvider, enabled = enabled) { Text("查看 Health Connect") }
            }
            !available -> Text("这部手机暂时无法使用 Health Connect。", color = MutedInk)
            !syncOn -> Button(
                onClick = if (hasPermission) enableSync else authorize,
                enabled = enabled && !health.isSyncing,
            ) { Text("启用健康同步") }
            else -> {
                Metric.entries.forEach { metric ->
                    val status = health.metrics[metric]
                    val sent = if (metric == Metric.WEIGHT) data.syncSummary.weightSent else data.syncSummary.bodyFatSent
                    val pending = if (metric == Metric.WEIGHT) data.syncSummary.weightPending else data.syncSummary.bodyFatPending
                    val permission = if (status?.permissionGranted == true) "已授权" else "待授权"
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(metricLabel(metric), style = MaterialTheme.typography.labelLarge)
                        Text("$permission · 待同步 $pending · 已同步 $sent", color = MutedInk,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (health.permissionCheckFailed || health.metrics.values.any { (it.lastAttempt?.failed ?: 0) > 0 }) {
                    Text("部分项目尚未同步，可以在权限可用时重试。", color = MutedInk,
                        style = MaterialTheme.typography.bodySmall)
                }
                if (hasPending) {
                    Button(onClick = retrySync, enabled = enabled && !health.isSyncing) { Text("重试同步") }
                }
                OutlinedButton(onClick = openHealthSettings, enabled = enabled) { Text("管理系统授权") }
            }
        }
        if (syncOn && !otherOwner) {
            TextButton(onClick = pauseSync, enabled = enabled) { Text("暂停同步") }
        }
    }
}

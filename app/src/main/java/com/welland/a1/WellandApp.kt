package com.welland.a1

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.welland.a1.data.AppMode
import com.welland.a1.data.FamilyProfile
import com.welland.a1.data.ProfileSex

private enum class Page(val label: String, val icon: ImageVector) {
    MEASURE("测量", Icons.Default.Home),
    HISTORY("记录", Icons.Default.DateRange),
    PROFILES("档案", Icons.Default.Person),
}

internal val Ink = Color(0xFF132C24)
internal val Green = Color(0xFF14674F)
internal val MutedInk = Color(0xFF52665C)
internal val Paper = Color(0xFFF6F7F2)
internal val Hairline = Color(0xFFDFE6DD)
internal val CardShape = RoundedCornerShape(24.dp)
internal val ScreenPadding = PaddingValues(start = 20.dp, top = 8.dp, end = 20.dp, bottom = 24.dp)

private val Palette = lightColorScheme(
    primary = Green,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCEF0DF),
    onPrimaryContainer = Color(0xFF0C422F),
    secondary = Color(0xFF6E5425),
    secondaryContainer = Color(0xFFFFEDCB),
    onSecondaryContainer = Color(0xFF3B2D12),
    background = Paper,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = Color(0xFFEAF0E8),
    onSurfaceVariant = MutedInk,
    outline = Color(0xFF78887E),
    outlineVariant = Hairline,
)

@Composable
internal fun WellandApp(
    model: AppViewModel,
    startMeasurement: (String) -> Unit,
    openBluetoothPermissions: () -> Unit,
    exportCsv: () -> Unit,
    authorizeHealth: () -> Unit,
    openHealthProvider: () -> Unit,
    openHealthSettings: () -> Unit,
) {
    MaterialTheme(colorScheme = Palette) {
        val snackbar = remember { SnackbarHostState() }
        val health by model.health.state.collectAsStateWithLifecycle()
        var page by rememberSaveable { mutableStateOf(Page.MEASURE) }
        var confirmingMeasurement by rememberSaveable { mutableStateOf(false) }
        var profileEditorId by rememberSaveable { mutableStateOf<String?>(null) }
        var confirmingMode by rememberSaveable { mutableStateOf<AppMode?>(null) }
        var detailId by rememberSaveable { mutableStateOf<String?>(null) }
        val data = model.data
        val profile = data?.profile
        val unlocked = !model.changing && model.progress == null

        LaunchedEffect(model) {
            model.notifications.collect { snackbar.showSnackbar(it) }
        }

        Scaffold(
            containerColor = Paper,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (profile != null) {
                    NavigationBar(containerColor = Color.White) {
                        Page.entries.forEach { item ->
                            NavigationBarItem(
                                selected = item == page,
                                onClick = { page = item },
                                enabled = model.progress == null,
                                label = { Text(item.label) },
                                icon = { Icon(item.icon, contentDescription = null) },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
                when {
                    data == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (model.loadFailed) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("暂时无法读取记录")
                                TextButton(onClick = { model.reload() }, enabled = !model.changing) { Text("重试") }
                            }
                        } else {
                            CircularProgressIndicator()
                        }
                    }
                    profile == null -> Onboarding(model.changing, model::saveProfile)
                    else -> Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
                        AppHeader(data, unlocked, model::selectProfile)
                        when (page) {
                            Page.MEASURE -> MeasureScreen(
                                profile = profile,
                                records = data.measurements,
                                progress = model.progress,
                                saving = model.savingMeasurement,
                                error = model.measurementError,
                                enabled = unlocked,
                                start = {
                                    if (data.settings.mode == AppMode.FAMILY) confirmingMeasurement = true
                                    else startMeasurement(profile.id)
                                },
                                cancel = { model.cancelMeasurement(showNotice = true) },
                                openPermissions = openBluetoothPermissions,
                                showDetails = { detailId = it.id },
                            )
                            Page.HISTORY -> HistoryScreen(
                                profile = profile,
                                records = data.measurements,
                                exportEnabled = unlocked,
                                export = exportCsv,
                                showDetails = { detailId = it.id },
                            )
                            Page.PROFILES -> ProfilesScreen(
                                data = data,
                                health = health,
                                enabled = unlocked,
                                addProfile = { profileEditorId = NEW_PROFILE },
                                editProfile = { profileEditorId = it.id },
                                changeMode = { confirmingMode = it },
                                authorize = authorizeHealth,
                                openProvider = openHealthProvider,
                                openHealthSettings = openHealthSettings,
                                retrySync = model::refreshHealth,
                                enableSync = { model.setSyncEnabled(true) },
                                pauseSync = { model.setSyncEnabled(false) },
                            )
                        }
                    }
                }
            }
        }

        data?.measurements?.firstOrNull { it.id == detailId }?.let { measurement ->
            BodyCompositionDialog(measurement) { detailId = null }
        }
        if (confirmingMeasurement && profile != null) {
            AlertDialog(
                onDismissRequest = { confirmingMeasurement = false },
                title = { Text("为 ${profile.name} 测量") },
                text = { Text("本次结果将保存到该成员的档案。请站上秤唤醒设备。") },
                confirmButton = {
                    Button(
                        enabled = unlocked,
                        onClick = {
                            confirmingMeasurement = false
                            startMeasurement(profile.id)
                        },
                    ) { Text("确认并测量") }
                },
                dismissButton = { TextButton(onClick = { confirmingMeasurement = false }) { Text("取消") } },
            )
        }
        if (model.deviceChoices.isNotEmpty()) {
            AlertDialog(
                onDismissRequest = { model.cancelMeasurement(showNotice = true) },
                title = { Text("选择体脂秤") },
                text = {
                    Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                        model.deviceChoices.forEach { device ->
                            TextButton(onClick = { model.chooseDevice(device) }) {
                                Text("${device.name} · ${device.address.takeLast(5)}")
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { model.cancelMeasurement(showNotice = true) }) { Text("取消测量") }
                },
            )
        }
        val requestedEditor = profileEditorId
        if (requestedEditor != null && data != null) {
            val existing = data.profiles.firstOrNull { it.id == requestedEditor }
            if (requestedEditor == NEW_PROFILE || existing != null) {
                AlertDialog(
                    onDismissRequest = { profileEditorId = null },
                    title = { Text(if (existing == null) "添加成员" else "编辑档案") },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            ProfileFields(existing, model.changing, if (existing == null) "添加" else "保存") { edited ->
                                model.saveProfile(edited, null)
                                profileEditorId = null
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { profileEditorId = null }) { Text("取消") } },
                )
            }
        }
        val nextMode = confirmingMode
        if (nextMode != null && profile != null) {
            AlertDialog(
                onDismissRequest = { confirmingMode = null },
                title = { Text(if (nextMode == AppMode.FAMILY) "改为家庭共用" else "改为个人手机") },
                text = {
                    Text(if (nextMode == AppMode.FAMILY) {
                        "可以为不同成员记录测量。Health Connect 同步会暂停。"
                    } else {
                        "将在这部手机上使用 ${profile.name} 的档案。家庭成员的历史可以在家庭模式下继续查看。"
                    })
                },
                confirmButton = {
                    Button(
                        enabled = unlocked,
                        onClick = {
                            confirmingMode = null
                            model.changeMode(nextMode, profile.id.takeIf { nextMode == AppMode.INDIVIDUAL })
                        },
                    ) { Text("确认切换") }
                },
                dismissButton = { TextButton(onClick = { confirmingMode = null }) { Text("取消") } },
            )
        }
    }
}

private const val NEW_PROFILE = "new_profile"

@Composable
private fun AppHeader(data: AppData, enabled: Boolean, selectProfile: (String) -> Unit) {
    var showMembers by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("体脂记录", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("沃莱 A1", style = MaterialTheme.typography.labelMedium, color = MutedInk)
        }
        if (data.settings.mode == AppMode.FAMILY) {
            Box {
                TextButton(onClick = { showMembers = true }, enabled = enabled) {
                    Text(data.profile?.name.orEmpty(), maxLines = 1, modifier = Modifier.widthIn(max = 112.dp))
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "切换成员")
                }
                DropdownMenu(expanded = showMembers, onDismissRequest = { showMembers = false }) {
                    data.profiles.forEach { member ->
                        DropdownMenuItem(
                            text = { Text(member.name) },
                            onClick = {
                                showMembers = false
                                selectProfile(member.id)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Onboarding(saving: Boolean, onSave: (FamilyProfile, AppMode) -> Unit) {
    var mode by rememberSaveable { mutableStateOf(AppMode.FAMILY) }
    Column(
        Modifier.widthIn(max = 520.dp).fillMaxWidth().imePadding()
            .verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Spacer(Modifier.height(20.dp))
        Text("体脂记录", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
        Text("为使用沃莱 A1 的人建立档案。", color = MutedInk)
        Panel {
            Text("谁使用这部手机", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(mode == AppMode.FAMILY, { mode = AppMode.FAMILY }, { Text("家庭共用") }, enabled = !saving)
                FilterChip(mode == AppMode.INDIVIDUAL, { mode = AppMode.INDIVIDUAL }, { Text("个人手机") }, enabled = !saving)
            }
            Text(
                if (mode == AppMode.FAMILY) "每位成员都有独立的本机记录。"
                else "本人的测量可以同步到 Health Connect。",
                color = MutedInk,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Panel {
            Text("首个档案", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            ProfileFields(null, saving, "保存并开始") { onSave(it, mode) }
        }
    }
}

@Composable
private fun ProfileFields(profile: FamilyProfile?, saving: Boolean, actionLabel: String, onSave: (FamilyProfile) -> Unit) {
    var name by rememberSaveable(profile?.id) { mutableStateOf(profile?.name.orEmpty()) }
    var age by rememberSaveable(profile?.id) { mutableStateOf(profile?.age?.toString().orEmpty()) }
    var height by rememberSaveable(profile?.id) { mutableStateOf(profile?.heightCm?.toString().orEmpty()) }
    var sex by rememberSaveable(profile?.id) { mutableStateOf(profile?.sex) }
    val validAge = age.toIntOrNull()?.takeIf { it in 1..120 }
    val validHeight = height.toIntOrNull()?.takeIf { it in 30..250 }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(24) },
            label = { Text("称呼") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            enabled = !saving,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = age,
                onValueChange = { age = it.filter(Char::isDigit).take(3) },
                label = { Text("年龄（岁）") },
                singleLine = true,
                isError = age.isNotEmpty() && validAge == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
                enabled = !saving,
            )
            OutlinedTextField(
                value = height,
                onValueChange = { height = it.filter(Char::isDigit).take(3) },
                label = { Text("身高（cm）") },
                singleLine = true,
                isError = height.isNotEmpty() && validHeight == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
                enabled = !saving,
            )
        }
        if ((age.isNotEmpty() && validAge == null) || (height.isNotEmpty() && validHeight == null)) {
            Text("请输入 1–120 岁及 30–250 cm。", style = MaterialTheme.typography.bodySmall)
        }
        Text("用于体脂估算的性别", color = MutedInk, style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProfileSex.entries.forEach { option ->
                FilterChip(
                    selected = sex == option,
                    onClick = { sex = option },
                    label = { Text(if (option == ProfileSex.MALE) "男" else "女") },
                    enabled = !saving,
                )
            }
        }
        Button(
            enabled = !saving && name.isNotBlank() && validAge != null && validHeight != null && sex != null,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val values = FamilyProfile(
                    name = name.trim(),
                    age = checkNotNull(validAge),
                    heightCm = checkNotNull(validHeight),
                    sex = checkNotNull(sex),
                )
                onSave(if (profile == null) values else values.copy(id = profile.id))
            },
        ) {
            if (saving) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else Text(actionLabel)
        }
    }
}

@Composable
internal fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = CardShape,
        color = Color.White,
        border = BorderStroke(1.dp, Hairline),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

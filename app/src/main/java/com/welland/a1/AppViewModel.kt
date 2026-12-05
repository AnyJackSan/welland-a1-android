package com.welland.a1

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.welland.a1.data.AppMode
import com.welland.a1.data.AppSettings
import com.welland.a1.data.CapturedAt
import com.welland.a1.data.CsvExport
import com.welland.a1.data.FamilyProfile
import com.welland.a1.data.Measurement
import com.welland.a1.data.ProfileSex
import com.welland.a1.data.ScaleStore
import com.welland.a1.data.SyncSummary
import com.welland.a1.health.HealthSyncController
import com.welland.a1.scale.A1ScaleClient
import com.welland.a1.scale.ScaleDevice
import com.welland.a1.scale.ScaleException
import com.welland.a1.scale.ScaleProfile
import com.welland.a1.scale.ScaleProgress
import com.welland.a1.scale.ScaleStage
import com.welland.a1.scale.Sex
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class AppData(
    val settings: AppSettings,
    val profiles: List<FamilyProfile>,
    val measurements: List<Measurement>,
    val syncSummary: SyncSummary,
) {
    val profile: FamilyProfile?
        get() = profiles.firstOrNull { it.id == settings.activeProfileId }
}

internal class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val store = ScaleStore(application)
    private val scale = A1ScaleClient(application)
    val health = HealthSyncController(application, store)
    private val notices = Channel<String>(Channel.BUFFERED)
    val notifications = notices.receiveAsFlow()

    var data by mutableStateOf<AppData?>(null)
        private set
    var loadFailed by mutableStateOf(false)
        private set
    var changing by mutableStateOf(false)
        private set
    var progress by mutableStateOf<ScaleProgress?>(null)
        private set
    var savingMeasurement by mutableStateOf(false)
        private set
    var measurementError by mutableStateOf<String?>(null)
        private set
    var deviceChoices by mutableStateOf(emptyList<ScaleDevice>())
        private set

    private var measurementJob: Job? = null
    private var devicePicker: CompletableDeferred<ScaleDevice>? = null
    private var healthJob: Job? = null
    private var healthRefreshRequested = false
    private var foreground = false
    private var csvSelection: Pair<String, List<Measurement>>? = null

    init {
        reload()
    }

    fun reload() = change(setupFailure = true) {}

    fun saveProfile(profile: FamilyProfile, initialMode: AppMode?) = change {
        if (initialMode != null) {
            store.initialize(initialMode, profile)
        } else {
            store.saveProfile(profile)
            store.selectProfile(profile.id)
        }
        measurementError = null
    }

    fun selectProfile(id: String) = change {
        store.selectProfile(id)
        measurementError = null
    }

    fun changeMode(mode: AppMode, individualProfileId: String? = null) {
        if (changing || progress != null) return
        healthJob?.cancel()
        change {
            store.setMode(mode, individualProfileId)
            measurementError = null
        }
    }

    fun startMeasurement(expectedProfileId: String) {
        if (changing || progress != null || measurementJob?.isActive == true) return
        val member = data?.profile?.takeIf { it.id == expectedProfileId } ?: return
        val measurementId = UUID.randomUUID().toString()
        val profile = ScaleProfile(
            member.age,
            member.heightCm,
            if (member.sex == ProfileSex.MALE) Sex.MALE else Sex.FEMALE,
        )
        measurementError = null
        progress = ScaleProgress(ScaleStage.SCANNING)
        measurementJob = viewModelScope.launch {
            var saved = false
            try {
                val reading = scale.measure(profile, onProgress = { progress = it }) { candidates ->
                    val picker = CompletableDeferred<ScaleDevice>()
                    devicePicker = picker
                    deviceChoices = candidates
                    try {
                        picker.await()
                    } finally {
                        deviceChoices = emptyList()
                        devicePicker = null
                    }
                }
                savingMeasurement = true
                val measurement = Measurement(
                    id = measurementId,
                    profileId = member.id,
                    capturedAt = CapturedAt.now(),
                    weightKg = reading.weightKg,
                    bodyFatPercent = reading.bodyFatPercent,
                    bmi = reading.bmi,
                    impedanceOhm = reading.resistanceOhm,
                    rawImpedance = reading.rawAdc.map(Int::toDouble),
                    algorithm = "segal-a1-v1".takeIf { reading.bodyFatPercent != null },
                    algorithmType = reading.algorithmType,
                    normalizedImpedance = reading.normalizedImpedance,
                )
                store.insertMeasurement(measurement)
                saved = true
                refreshData()
                notifyUser(if (reading.bodyFatPercent == null) "已保存体重" else "已保存本次测量")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: ScaleException) {
                measurementError = error.message
            } catch (_: Exception) {
                measurementError = if (saved) "记录已保存，请重新打开 App 查看。" else "测量未能完成，请重试。"
            } finally {
                savingMeasurement = false
                progress = null
            }
            if (saved) refreshHealth()
        }
    }

    fun chooseDevice(device: ScaleDevice) {
        devicePicker?.complete(device)
    }

    fun cancelMeasurement(showNotice: Boolean = false) {
        val job = measurementJob ?: return
        if (!job.isActive || savingMeasurement) return
        job.cancel()
        if (showNotice) notifyUser("已取消测量")
    }

    fun setSyncEnabled(enabled: Boolean) {
        if (changing || progress != null) return
        if (!enabled) healthJob?.cancel()
        change {
            store.setHealthConnectEnabled(enabled)
        }
    }

    fun refreshHealth() {
        if (!foreground || data?.settings?.mode == AppMode.FAMILY) return
        healthRefreshRequested = true
        if (healthJob?.isActive == true) return
        healthJob = viewModelScope.launch {
            try {
                do {
                    healthRefreshRequested = false
                    val current = data
                    if (current?.settings?.healthConnectEnabled == true) {
                        health.sync()
                        val summary = store.syncStatus()
                        if (data === current) data = current.copy(syncSummary = summary)
                    } else {
                        health.refresh()
                    }
                } while (healthRefreshRequested && foreground && data?.settings?.mode != AppMode.FAMILY)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notifyUser("暂时无法更新 Health Connect 状态")
            }
        }
    }

    fun setForeground(inForeground: Boolean) {
        foreground = inForeground
        if (inForeground) refreshHealth() else healthJob?.cancel()
    }

    fun prepareCsv(): Boolean {
        val current = data ?: return false
        val profile = current.profile ?: return false
        if (current.measurements.isEmpty() || changing || progress != null) return false
        csvSelection = profile.id to current.measurements
        return true
    }

    fun exportCsv(uri: Uri?) {
        val selection = csvSelection
        csvSelection = null
        if (uri == null) return
        if (selection == null) {
            notifyUser("请重新发起导出。")
            return
        }
        viewModelScope.launch {
            try {
                val resolver = getApplication<Application>().contentResolver
                withContext(Dispatchers.IO) {
                    val output = resolver.openOutputStream(uri) ?: error("No output stream")
                    output.use { CsvExport.write(it, selection.first, selection.second) }
                }
                notifyUser("CSV 已保存")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notifyUser("CSV 保存失败，请重新选择文件位置。")
            }
        }
    }

    fun notifyUser(message: String) {
        notices.trySend(message)
    }

    private fun change(setupFailure: Boolean = false, action: suspend () -> Unit) {
        if (changing || progress != null) return
        changing = true
        viewModelScope.launch {
            try {
                action()
                refreshData()
                loadFailed = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                loadFailed = setupFailure
                notifyUser("无法保存或读取本机数据，请重试。")
            } finally {
                changing = false
            }
            refreshHealth()
        }
    }

    private suspend fun refreshData() {
        val settings = store.settings()
        val profiles = store.profiles()
        val measurements = settings.activeProfileId?.let { store.measurements(it) }.orEmpty()
        data = AppData(settings, profiles, measurements, store.syncStatus())
    }
}

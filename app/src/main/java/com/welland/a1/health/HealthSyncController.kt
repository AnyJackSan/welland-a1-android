package com.welland.a1.health

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.net.toUri
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import com.welland.a1.data.Metric
import com.welland.a1.data.ScaleStore
import com.welland.a1.data.SyncTask
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class HealthAvailability {
    AVAILABLE,
    PROVIDER_UPDATE_REQUIRED,
    UNAVAILABLE,
}

data class HealthMetricAttempt(val succeeded: Int = 0, val failed: Int = 0)

data class HealthMetricStatus(
    val permissionGranted: Boolean = false,
    val pendingCount: Int = 0,
    val lastAttempt: HealthMetricAttempt? = null,
)

data class HealthSyncState(
    val availability: HealthAvailability = HealthAvailability.UNAVAILABLE,
    val metrics: Map<Metric, HealthMetricStatus> = Metric.entries.associateWith { HealthMetricStatus() },
    val isSyncing: Boolean = false,
    val permissionCheckFailed: Boolean = false,
)

class HealthSyncController internal constructor(
    private val queue: HealthSyncQueue,
    private val provider: HealthSyncProvider,
) {
    constructor(context: Context, store: ScaleStore) : this(
        queue = object : HealthSyncQueue {
            override suspend fun pending() = store.pendingSync()
            override suspend fun canSync(task: SyncTask) = store.canSync(task)
            override suspend fun markSynced(task: SyncTask) = store.markSynced(task)
        },
        provider = AndroidHealthSyncProvider(context.applicationContext),
    )

    private val gate = Mutex()
    private val mutableState = MutableStateFlow(HealthSyncState())
    val state = mutableState.asStateFlow()

    suspend fun refresh() = gate.withLock { publishState() }

    suspend fun sync() = gate.withLock {
        mutableState.value = mutableState.value.copy(isSyncing = true)
        val attempts = mutableMapOf<Metric, HealthMetricAttempt>()
        try {
            val pending = queue.pending()
            publishState(pending)
            val granted = mutableState.value.metrics.filterValues { it.permissionGranted }.keys.toMutableSet()
            for (task in pending) {
                if (task.metric !in granted || !queue.canSync(task)) continue
                val previous = attempts[task.metric] ?: HealthMetricAttempt()
                try {
                    provider.write(task)
                    queue.markSynced(task)
                    attempts[task.metric] = previous.copy(succeeded = previous.succeeded + 1)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: SecurityException) {
                    granted.remove(task.metric)
                    attempts[task.metric] = previous.copy(failed = previous.failed + 1)
                } catch (_: Exception) {
                    attempts[task.metric] = previous.copy(failed = previous.failed + 1)
                }
            }
            publishState(attempts = attempts)
        } finally {
            mutableState.value = mutableState.value.copy(isSyncing = false)
        }
    }

    fun settingsIntent(): Intent = Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)

    fun providerIntent(): Intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        settingsIntent()
    } else {
        Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$PROVIDER_PACKAGE".toUri())
    }

    private suspend fun publishState(
        pending: List<SyncTask>? = null,
        attempts: Map<Metric, HealthMetricAttempt> = emptyMap(),
    ) {
        val previous = mutableState.value
        val availability = provider.availability()
        var permissionCheckFailed = false
        val granted = if (availability == HealthAvailability.AVAILABLE) {
            try {
                provider.grantedMetrics()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                permissionCheckFailed = true
                emptySet()
            }
        } else {
            emptySet()
        }
        val pendingCounts = (pending ?: queue.pending()).groupingBy { it.metric }.eachCount()
        mutableState.value = previous.copy(
            availability = availability,
            permissionCheckFailed = permissionCheckFailed,
            metrics = Metric.entries.associateWith { metric ->
                HealthMetricStatus(
                    permissionGranted = metric in granted,
                    pendingCount = pendingCounts[metric] ?: 0,
                    lastAttempt = attempts[metric] ?: previous.metrics[metric]?.lastAttempt,
                )
            },
        )
    }

    companion object {
        val permissions: Set<String> get() = Metric.entries.mapTo(mutableSetOf(), ::permissionFor)

        fun permissionContract(): ActivityResultContract<Set<String>, Set<String>> =
            PermissionController.createRequestPermissionResultContract(PROVIDER_PACKAGE)
    }
}

internal interface HealthSyncQueue {
    suspend fun pending(): List<SyncTask>
    suspend fun canSync(task: SyncTask): Boolean
    suspend fun markSynced(task: SyncTask)
}

internal interface HealthSyncProvider {
    fun availability(): HealthAvailability
    suspend fun grantedMetrics(): Set<Metric>
    suspend fun write(task: SyncTask)
}

private const val PROVIDER_PACKAGE = "com.google.android.apps.healthdata"

private fun permissionFor(metric: Metric): String = when (metric) {
    Metric.WEIGHT -> HealthPermission.getWritePermission(WeightRecord::class)
    Metric.BODY_FAT -> HealthPermission.getWritePermission(BodyFatRecord::class)
}

private class AndroidHealthSyncProvider(private val context: Context) : HealthSyncProvider {
    override fun availability(): HealthAvailability = when (HealthConnectClient.getSdkStatus(context, PROVIDER_PACKAGE)) {
        HealthConnectClient.SDK_AVAILABLE -> HealthAvailability.AVAILABLE
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthAvailability.PROVIDER_UPDATE_REQUIRED
        else -> HealthAvailability.UNAVAILABLE
    }

    override suspend fun grantedMetrics(): Set<Metric> {
        val granted = client().permissionController.getGrantedPermissions()
        return Metric.entries.filterTo(mutableSetOf()) { permissionFor(it) in granted }
    }

    override suspend fun write(task: SyncTask) {
        client().insertRecords(listOf(healthRecord(task)))
    }

    private fun client() = HealthConnectClient.getOrCreate(context, PROVIDER_PACKAGE)
}

internal fun healthRecord(task: SyncTask): Record {
    val measurement = task.measurement
    val time = Instant.ofEpochMilli(measurement.capturedAt.epochMillis)
    val offset = ZoneOffset.ofTotalSeconds(measurement.capturedAt.zoneOffsetSeconds)
    val metadata = Metadata.autoRecorded(
        device = Device(manufacturer = "Welland", model = "AFU-WL-TZ-A1", type = Device.TYPE_SCALE),
        clientRecordId = task.clientRecordId,
        clientRecordVersion = 1,
    )
    return when (task.metric) {
        Metric.WEIGHT -> WeightRecord(time, offset, Mass.kilograms(measurement.weightKg), metadata)
        Metric.BODY_FAT -> BodyFatRecord(time, offset, Percentage(requireNotNull(measurement.bodyFatPercent)), metadata)
    }
}

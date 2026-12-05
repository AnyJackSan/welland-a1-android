package com.welland.a1.health

import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import com.welland.a1.data.CapturedAt
import com.welland.a1.data.Measurement
import com.welland.a1.data.Metric
import com.welland.a1.data.SyncTask
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthSyncControllerTest {
    @Test
    fun partialPermissionWritesOnlyThatMetricAndRetriesTheOtherAfterGrant() = runBlocking {
        val queue = FakeQueue(listOf(weight, bodyFat))
        val provider = FakeProvider(granted = setOf(Metric.WEIGHT))
        val controller = HealthSyncController(queue, provider)

        controller.sync()

        assertEquals(listOf(weight), provider.writes)
        assertEquals(HealthMetricStatus(true, 0, HealthMetricAttempt(1, 0)), controller.status(Metric.WEIGHT))
        assertEquals(HealthMetricStatus(false, 1), controller.status(Metric.BODY_FAT))

        provider.granted += Metric.BODY_FAT
        controller.sync()

        assertEquals(listOf(weight, bodyFat), provider.writes)
        assertTrue(queue.pending().isEmpty())
        assertEquals(HealthMetricStatus(true, 0, HealthMetricAttempt(1, 0)), controller.status(Metric.BODY_FAT))
    }

    @Test
    fun failedWritesKeepTheirStableIdAndConcurrentRetryDoesNotRepeatSuccess() = runBlocking {
        val queue = FakeQueue(listOf(weight, bodyFat))
        val provider = FakeProvider().apply { nextFailure = Metric.BODY_FAT }
        val controller = HealthSyncController(queue, provider)

        controller.sync()

        assertEquals(listOf(bodyFat), queue.pending())
        assertEquals(HealthMetricStatus(true, 1, HealthMetricAttempt(0, 1)), controller.status(Metric.BODY_FAT))

        coroutineScope {
            launch { controller.sync() }
            launch { controller.sync() }
        }

        assertEquals(listOf(weight, bodyFat, bodyFat), provider.writes)
        assertEquals(provider.writes[1].clientRecordId, provider.writes[2].clientRecordId)
        assertFalse(controller.state.value.isSyncing)
    }

    @Test
    fun gatesEveryForegroundWriteOnCurrentOwnershipAndRefreshDoesNotWrite() = runBlocking {
        val familyWeight = SyncTask(measurement.copy(profileId = "family", id = "family-uuid"), Metric.WEIGHT)
        val queue = FakeQueue(listOf(weight, bodyFat, familyWeight))
        val provider = FakeProvider().apply { afterWrite = { queue.owner = null } }
        val controller = HealthSyncController(queue, provider)

        controller.refresh()
        assertTrue(provider.writes.isEmpty())

        controller.sync()

        assertEquals(listOf(weight), provider.writes)
        assertTrue(bodyFat in queue.pending())
        assertTrue(familyWeight in queue.pending())
    }

    @Test
    fun unavailableHealthConnectKeepsLocalQueueForLater() = runBlocking {
        val queue = FakeQueue(listOf(weight))
        val provider = FakeProvider().apply { status = HealthAvailability.PROVIDER_UPDATE_REQUIRED }
        val controller = HealthSyncController(queue, provider)

        controller.sync()

        assertTrue(provider.writes.isEmpty())
        assertEquals(HealthAvailability.PROVIDER_UPDATE_REQUIRED, controller.state.value.availability)
        assertEquals(HealthMetricStatus(false, 1), controller.status(Metric.WEIGHT))
    }

    @Test
    fun recordsKeepTheCapturedOffsetAndUseDistinctIdsAndUnits() {
        val weightOnly = weight.copy(measurement = measurement.copy(bodyFatPercent = null))
        val weightRecord = healthRecord(weightOnly) as WeightRecord
        val fatRecord = healthRecord(bodyFat) as BodyFatRecord

        assertEquals(time, weightRecord.time)
        assertEquals(time, fatRecord.time)
        assertEquals(ZoneOffset.ofHours(8), weightRecord.zoneOffset)
        assertEquals(ZoneOffset.ofHours(8), fatRecord.zoneOffset)
        assertEquals(58.10, weightRecord.weight.inKilograms, 0.0)
        assertEquals(11.4, fatRecord.percentage.value, 0.0)
        assertEquals(Device.TYPE_SCALE, weightRecord.metadata.device?.type)
        assertEquals(weight.clientRecordId, weightRecord.metadata.clientRecordId)
        assertEquals(bodyFat.clientRecordId, fatRecord.metadata.clientRecordId)
        assertNotEquals(weightRecord.metadata.clientRecordId, fatRecord.metadata.clientRecordId)
    }

    private fun HealthSyncController.status(metric: Metric) = state.value.metrics.getValue(metric)

    private class FakeQueue(initial: List<SyncTask>) : HealthSyncQueue {
        var owner: String? = "personal"
        private val tasks = initial.toMutableList()

        override suspend fun pending() = tasks.toList()
        override suspend fun canSync(task: SyncTask) = task.measurement.profileId == owner && task in tasks
        override suspend fun markSynced(task: SyncTask) {
            tasks.remove(task)
        }
    }

    private class FakeProvider(var granted: Set<Metric> = Metric.entries.toSet()) : HealthSyncProvider {
        var nextFailure: Metric? = null
        var status = HealthAvailability.AVAILABLE
        var afterWrite: () -> Unit = {}
        val writes = mutableListOf<SyncTask>()

        override fun availability() = status
        override suspend fun grantedMetrics() = granted
        override suspend fun write(task: SyncTask) {
            yield()
            writes += task
            if (task.metric == nextFailure) {
                nextFailure = null
                throw IOException()
            }
            afterWrite()
        }
    }

    private companion object {
        val time = Instant.parse("2026-12-05T16:02:00Z")
        val measurement = Measurement(
            id = "d08cf24e-abf3-445f-9559-556710f11034",
            profileId = "personal",
            capturedAt = CapturedAt.from(time, ZoneId.of("Asia/Hong_Kong")),
            weightKg = 58.10,
            bodyFatPercent = 11.4,
        )
        val weight = SyncTask(measurement, Metric.WEIGHT)
        val bodyFat = SyncTask(measurement, Metric.BODY_FAT)
    }
}

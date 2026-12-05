package com.welland.a1.data

import android.test.InstrumentationTestCase
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.runBlocking

@Suppress("DEPRECATION")
class ScaleStoreTest : InstrumentationTestCase() {
    fun testHistorySurvivesReopenAndPreservesEachIndependentSession(): Unit = withStore { store ->
        val first = profile("甲")
        val other = profile("乙")
        store.initialize(AppMode.FAMILY, first)
        store.saveProfile(other)
        val morning = measurement(first, "2026-12-05T00:00:00Z", 59.0, 12.0)
        val evening = measurement(first, "2026-12-05T12:00:00Z", 59.0)
        val nextDay = measurement(first, "2026-12-05T16:00:00Z", 59.0)
        val otherReading = morning.copy(id = UUID.randomUUID().toString(), profileId = other.id)

        assertTrue(store.insertMeasurement(morning))
        assertFalse(store.insertMeasurement(morning))
        assertFalse(store.insertMeasurement(morning.copy(profileId = other.id, weightKg = 72.0)))
        assertTrue(store.insertMeasurement(evening))
        assertTrue(store.insertMeasurement(nextDay))
        assertTrue(store.insertMeasurement(otherReading))
        store.selectProfile(other.id)
        store.close()

        assertEquals(other.id, store.settings().activeProfileId)
        assertEquals(listOf(nextDay, evening, morning), store.measurements(first.id))
        assertEquals(listOf(otherReading), store.measurements(other.id))
        assertEquals(2, store.measurements(first.id).count { it.capturedAt.localDate == "2026-12-05" })
    }

    fun testSyncQueuesOnlyPersonalReadingsAfterOptInAndTracksMetricsIndependently(): Unit = withStore { store ->
        val personal = profile("本人")
        val family = profile("家人")
        store.initialize(AppMode.INDIVIDUAL, personal)
        val localOnly = measurement(personal, "2026-12-05T00:00:00Z", 59.0, 12.0)
        val full = measurement(personal, "2026-12-05T02:00:00Z", 59.3, 12.4)
        val weightOnly = measurement(personal, "2026-12-05T04:00:00Z", 59.4)
        store.insertMeasurement(localOnly)
        store.setHealthConnectEnabled(true)
        store.insertMeasurement(full)
        store.insertMeasurement(weightOnly)

        assertEquals(SyncSummary(weightPending = 2, bodyFatPending = 1), store.syncStatus())
        val fullWeight = store.pendingSync().first()
        assertEquals("${full.id}:weight", fullWeight.clientRecordId)
        assertTrue(store.canSync(fullWeight))
        store.markSynced(fullWeight)
        store.markSynced(fullWeight)
        assertFalse(store.canSync(fullWeight))
        assertEquals(SyncSummary(weightPending = 1, weightSent = 1, bodyFatPending = 1), store.syncStatus())

        val fullFat = store.pendingSync().first()
        store.setMode(AppMode.FAMILY)
        store.saveProfile(family)
        store.selectProfile(family.id)
        store.insertMeasurement(measurement(family, "2026-12-05T05:00:00Z", 72.0, 22.0))
        val familyModeOwnerReading = measurement(personal, "2026-12-05T06:00:00Z", 59.4, 12.3)
        store.insertMeasurement(familyModeOwnerReading)
        assertEquals(SyncStatus.NONE, store.measurements(personal.id).first().weightSync)
        assertEquals(SyncSummary(), store.syncStatus())
        assertEquals(emptyList<SyncTask>(), store.pendingSync())
        assertFalse(store.canSync(fullFat))

        store.setMode(AppMode.INDIVIDUAL, family.id)
        try {
            store.setHealthConnectEnabled(true)
            fail("The other family profile must not be sent to the same health store")
        } catch (_: IllegalArgumentException) {
            assertFalse(store.settings().healthConnectEnabled)
        }
        assertTrue(store.measurements(personal.id).isEmpty())
        store.setMode(AppMode.INDIVIDUAL, personal.id)
        assertTrue(store.pendingSync().isEmpty())
        store.setHealthConnectEnabled(true)
        assertEquals(listOf("${full.id}:fat", "${weightOnly.id}:weight"), store.pendingSync().map { it.clientRecordId })
    }

    fun testInvalidMeasurementLeavesHistoryAndSyncQueueUntouched(): Unit = withStore { store ->
        val personal = profile("本人")
        store.initialize(AppMode.INDIVIDUAL, personal)
        store.setHealthConnectEnabled(true)
        val invalid = measurement(personal, "2026-12-05T03:00:00Z", 59.4, Double.NaN)

        try {
            store.insertMeasurement(invalid)
            fail("Non-finite body fat must not be recorded")
        } catch (_: IllegalArgumentException) {
            assertTrue(store.measurements(personal.id).isEmpty())
            assertEquals(SyncSummary(), store.syncStatus())
        }
        assertTrue(store.insertMeasurement(invalid.copy(bodyFatPercent = null)))
        assertEquals(SyncSummary(weightPending = 1), store.syncStatus())
    }

    private fun withStore(block: suspend (ScaleStore) -> Unit): Unit = runBlocking {
        val context = instrumentation.targetContext
        val name = "scale-test-${UUID.randomUUID()}.db"
        try {
            ScaleStore(context, name).use { block(it) }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private fun profile(name: String) = FamilyProfile(name = name, age = 36, sex = ProfileSex.FEMALE, heightCm = 167)

    private fun measurement(profile: FamilyProfile, instant: String, weight: Double, fat: Double? = null) = Measurement(
        profileId = profile.id,
        capturedAt = CapturedAt.from(Instant.parse(instant), ZoneId.of("Asia/Hong_Kong")),
        weightKg = weight,
        bodyFatPercent = fat,
    )
}

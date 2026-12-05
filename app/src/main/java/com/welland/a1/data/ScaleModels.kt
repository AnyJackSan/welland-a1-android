package com.welland.a1.data

import java.time.Instant
import java.time.ZoneId
import java.util.UUID

enum class AppMode { INDIVIDUAL, FAMILY }

enum class ProfileSex { MALE, FEMALE }

data class FamilyProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val age: Int,
    val sex: ProfileSex,
    val heightCm: Int,
)

data class AppSettings(
    val mode: AppMode = AppMode.INDIVIDUAL,
    val activeProfileId: String? = null,
    val individualProfileId: String? = null,
    val healthConnectEnabled: Boolean = false,
    val healthConnectOwnerId: String? = null,
)

data class CapturedAt(
    val epochMillis: Long,
    val localDate: String,
    val zoneId: String,
    val zoneOffsetSeconds: Int,
) {
    companion object {
        fun now(): CapturedAt = from(Instant.now(), ZoneId.systemDefault())

        fun from(instant: Instant, zone: ZoneId): CapturedAt {
            val localTime = instant.atZone(zone)
            return CapturedAt(
                epochMillis = instant.toEpochMilli(),
                localDate = localTime.toLocalDate().toString(),
                zoneId = zone.id,
                zoneOffsetSeconds = localTime.offset.totalSeconds,
            )
        }
    }
}

enum class Metric { WEIGHT, BODY_FAT }

enum class SyncStatus(val code: Int) {
    NONE(0),
    PENDING(1),
    SENT(2);

    companion object {
        internal fun fromCode(code: Int): SyncStatus = entries.first { it.code == code }
    }
}

data class Measurement(
    val id: String = UUID.randomUUID().toString(),
    val profileId: String,
    val capturedAt: CapturedAt,
    val weightKg: Double,
    val bodyFatPercent: Double? = null,
    val bmi: Double? = null,
    val impedanceOhm: Double? = null,
    val rawImpedance: List<Double> = emptyList(),
    val algorithm: String? = null,
    val algorithmType: Int? = null,
    val normalizedImpedance: List<Double> = emptyList(),
    val weightSync: SyncStatus = SyncStatus.NONE,
    val bodyFatSync: SyncStatus = SyncStatus.NONE,
)

data class SyncTask(val measurement: Measurement, val metric: Metric) {
    val clientRecordId: String
        get() = when (metric) {
            Metric.WEIGHT -> "${measurement.id}:weight"
            Metric.BODY_FAT -> "${measurement.id}:fat"
        }
}

data class SyncSummary(
    val weightPending: Int = 0,
    val weightSent: Int = 0,
    val bodyFatPending: Int = 0,
    val bodyFatSent: Int = 0,
)

data class TrendPoint(val localDate: String, val value: Double)

fun dailyTrend(measurements: List<Measurement>, metric: Metric): List<TrendPoint> {
    val profileId = measurements.firstOrNull()?.profileId ?: return emptyList()
    require(measurements.all { it.profileId == profileId })
    val latestByDay = linkedMapOf<String, Double>()
    val ordered = measurements.sortedWith(compareBy({ it.capturedAt.epochMillis }, { it.id }))
    for (measurement in ordered) {
        val value = when (metric) {
            Metric.WEIGHT -> measurement.weightKg
            Metric.BODY_FAT -> measurement.bodyFatPercent
        }
        if (value != null) {
            latestByDay[measurement.capturedAt.localDate] = value
        }
    }
    return latestByDay.toSortedMap().map { (date, value) -> TrendPoint(date, value) }
}

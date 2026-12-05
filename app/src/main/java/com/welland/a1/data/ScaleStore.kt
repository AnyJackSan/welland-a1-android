package com.welland.a1.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.Closeable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ScaleStore(
    context: Context,
    databaseName: String = "welland-scale.db",
) : Closeable {
    private val helper = ScaleDatabase(context.applicationContext, databaseName)

    suspend fun settings(): AppSettings = read { readSettings() }

    suspend fun profiles(): List<FamilyProfile> = read {
        query("profiles", null, null, null, null, null, "rowid").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.profile()) }
        }
    }

    suspend fun initialize(mode: AppMode, profile: FamilyProfile): Unit = write {
        check(!hasProfiles()) { "Profiles have already been initialized" }
        insertOrThrow("profiles", null, profile.values())
        updateSettings(
            AppSettings(
                mode = mode,
                activeProfileId = profile.id,
                individualProfileId = profile.id.takeIf { mode == AppMode.INDIVIDUAL },
            ),
        )
    }

    suspend fun saveProfile(profile: FamilyProfile): Unit = write {
        val values = profile.values()
        if (update("profiles", values, "id = ?", arrayOf(profile.id)) == 0) {
            insertOrThrow("profiles", null, values)
        }
        val current = readSettings()
        if (current.activeProfileId == null) {
            val individual = current.mode == AppMode.INDIVIDUAL
            updateSettings(
                current.copy(
                    activeProfileId = profile.id,
                    individualProfileId = profile.id.takeIf { individual },
                ),
            )
        }
    }

    suspend fun selectProfile(id: String): Unit = write {
        require(profileExists(id)) { "Unknown profile" }
        val current = readSettings()
        require(current.mode == AppMode.FAMILY || current.individualProfileId == id) {
            "Individual mode uses the personal profile"
        }
        updateSettings(current.copy(activeProfileId = id))
    }

    suspend fun setMode(mode: AppMode, individualProfileId: String? = null): Unit = write {
        val current = readSettings()
        val updated = when (mode) {
            AppMode.FAMILY -> current.copy(mode = mode, healthConnectEnabled = false)
            AppMode.INDIVIDUAL -> {
                val owner = individualProfileId ?: current.individualProfileId ?: current.activeProfileId
                require(owner == null || profileExists(owner)) { "Unknown personal profile" }
                current.copy(
                    mode = mode,
                    activeProfileId = owner,
                    individualProfileId = owner,
                    healthConnectEnabled = current.healthConnectEnabled &&
                        current.mode == AppMode.INDIVIDUAL && current.healthConnectOwnerId == owner,
                )
            }
        }
        updateSettings(updated)
    }

    suspend fun setHealthConnectEnabled(enabled: Boolean): Unit = write {
        val current = readSettings()
        if (enabled) {
            val owner = current.individualProfileId
            require(current.mode == AppMode.INDIVIDUAL && owner != null) {
                "Health Connect requires a personal profile"
            }
            require(current.healthConnectOwnerId == null || current.healthConnectOwnerId == owner) {
                "Health Connect is linked to a different profile"
            }
            updateSettings(current.copy(healthConnectEnabled = true, healthConnectOwnerId = owner))
        } else {
            updateSettings(current.copy(healthConnectEnabled = false))
        }
    }

    suspend fun insertMeasurement(measurement: Measurement): Boolean = write {
        val duplicate = rawQuery(
            "SELECT 1 FROM measurements WHERE id = ?", arrayOf(measurement.id),
        ).use { it.moveToFirst() }
        if (duplicate) return@write false
        val current = readSettings()
        val shouldSync = current.syncProfileId() == measurement.profileId
        insertOrThrow("measurements", null, measurement.values(shouldSync))
        true
    }

    suspend fun measurements(profileId: String): List<Measurement> = read {
        rawQuery(
            """
            SELECT m.* FROM measurements m JOIN app_settings s ON s.id = 1
            WHERE m.profile_id = ? AND (s.mode = 'FAMILY' OR m.profile_id = s.individual_profile_id)
            ORDER BY m.local_date DESC, m.epoch_millis DESC, m.id DESC
            """.trimIndent(),
            arrayOf(profileId),
        ).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.measurement()) }
        }
    }

    suspend fun syncStatus(): SyncSummary = read {
        rawQuery(
            """
            SELECT COUNT(CASE WHEN m.weight_sync = 1 THEN 1 END),
                   COUNT(CASE WHEN m.weight_sync = 2 THEN 1 END),
                   COUNT(CASE WHEN m.fat_sync = 1 THEN 1 END),
                   COUNT(CASE WHEN m.fat_sync = 2 THEN 1 END)
            FROM measurements m JOIN app_settings s ON s.id = 1
            WHERE s.mode = 'INDIVIDUAL' AND m.profile_id = s.individual_profile_id
              AND m.profile_id = s.hc_owner_id
            """.trimIndent(),
            null,
        ).use { cursor ->
            check(cursor.moveToFirst())
            SyncSummary(cursor.getInt(0), cursor.getInt(1), cursor.getInt(2), cursor.getInt(3))
        }
    }

    suspend fun pendingSync(): List<SyncTask> = read {
        rawQuery(
            """
            SELECT m.* FROM measurements m JOIN app_settings s ON s.id = 1
            WHERE s.mode = 'INDIVIDUAL' AND s.hc_enabled = 1
              AND m.profile_id = s.individual_profile_id AND m.profile_id = s.hc_owner_id
              AND (m.weight_sync = 1 OR m.fat_sync = 1)
            ORDER BY m.epoch_millis, m.id
            """.trimIndent(),
            null,
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val measurement = cursor.measurement()
                    if (measurement.weightSync == SyncStatus.PENDING) add(SyncTask(measurement, Metric.WEIGHT))
                    if (measurement.bodyFatSync == SyncStatus.PENDING) add(SyncTask(measurement, Metric.BODY_FAT))
                }
            }
        }
    }

    suspend fun canSync(task: SyncTask): Boolean = read {
        val id = task.measurement.id
        val owner = task.measurement.profileId
        rawQuery(
            """
            SELECT 1 FROM measurements m JOIN app_settings s ON s.id = 1
            WHERE m.id = ? AND m.profile_id = ? AND m.${task.metric.syncColumn} = ?
              AND s.mode = 'INDIVIDUAL' AND s.hc_enabled = 1
              AND s.hc_owner_id = m.profile_id AND s.individual_profile_id = m.profile_id
            """.trimIndent(),
            arrayOf(id, owner, SyncStatus.PENDING.code.toString()),
        ).use { it.moveToFirst() }
    }

    suspend fun markSynced(task: SyncTask): Unit = write {
        val column = task.metric.syncColumn
        update(
            "measurements", ContentValues().apply { put(column, SyncStatus.SENT.code) },
            "id = ? AND profile_id = ? AND $column = ?",
            arrayOf(task.measurement.id, task.measurement.profileId, SyncStatus.PENDING.code.toString()),
        )
    }

    override fun close() = helper.close()

    private suspend fun <T> read(operation: SQLiteDatabase.() -> T): T =
        withContext(Dispatchers.IO) { helper.readableDatabase.operation() }

    private suspend fun <T> write(operation: SQLiteDatabase.() -> T): T =
        withContext(Dispatchers.IO) {
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                db.operation().also { db.setTransactionSuccessful() }
            } finally {
                db.endTransaction()
            }
        }
}

private val Metric.syncColumn: String
    get() = when (this) {
        Metric.WEIGHT -> "weight_sync"
        Metric.BODY_FAT -> "fat_sync"
    }

private fun AppSettings.syncProfileId(): String? =
    individualProfileId?.takeIf {
        mode == AppMode.INDIVIDUAL && healthConnectEnabled && healthConnectOwnerId == it
    }

private fun SQLiteDatabase.readSettings(): AppSettings = query(
    "app_settings", null, "id = 1", null, null, null, null,
).use { cursor ->
    check(cursor.moveToFirst())
    AppSettings(
        mode = AppMode.valueOf(cursor.text("mode")),
        activeProfileId = cursor.optionalText("active_profile_id"),
        individualProfileId = cursor.optionalText("individual_profile_id"),
        healthConnectEnabled = cursor.int("hc_enabled") != 0,
        healthConnectOwnerId = cursor.optionalText("hc_owner_id"),
    )
}

private fun SQLiteDatabase.updateSettings(settings: AppSettings) {
    update("app_settings", ContentValues().apply {
        put("mode", settings.mode.name)
        put("active_profile_id", settings.activeProfileId)
        put("individual_profile_id", settings.individualProfileId)
        put("hc_enabled", if (settings.healthConnectEnabled) 1 else 0)
        put("hc_owner_id", settings.healthConnectOwnerId)
    }, "id = 1", null)
}

private fun SQLiteDatabase.hasProfiles(): Boolean =
    rawQuery("SELECT 1 FROM profiles LIMIT 1", null).use { it.moveToFirst() }

private fun SQLiteDatabase.profileExists(id: String): Boolean =
    rawQuery("SELECT 1 FROM profiles WHERE id = ?", arrayOf(id)).use { it.moveToFirst() }

private fun FamilyProfile.values(): ContentValues {
    require(name.isNotBlank()) { "A profile name is required" }
    require(age in 1..120) { "Age must be between 1 and 120" }
    require(heightCm in 30..250) { "Height must be between 30 and 250 cm" }
    return ContentValues().apply {
        put("id", id)
        put("name", name.trim())
        put("age", age)
        put("sex", sex.name)
        put("height_cm", heightCm)
    }
}

private fun Measurement.values(shouldSync: Boolean): ContentValues {
    require(weightKg.isFinite() && weightKg > 0) { "Weight must be positive" }
    require(bodyFatPercent == null || bodyFatPercent in 0.0..100.0) { "Invalid body fat percentage" }
    require(bmi == null || (bmi.isFinite() && bmi > 0)) { "BMI must be positive" }
    require(impedanceOhm == null || (impedanceOhm.isFinite() && impedanceOhm > 0)) { "Invalid impedance" }
    require(rawImpedance.all(Double::isFinite) && normalizedImpedance.all(Double::isFinite)) {
        "Invalid impedance samples"
    }
    return ContentValues().apply {
        put("id", id)
        put("profile_id", profileId)
        put("epoch_millis", capturedAt.epochMillis)
        put("local_date", capturedAt.localDate)
        put("zone_id", capturedAt.zoneId)
        put("zone_offset_seconds", capturedAt.zoneOffsetSeconds)
        put("weight_kg", weightKg)
        put("body_fat_percent", bodyFatPercent)
        put("bmi", bmi)
        put("impedance_ohm", impedanceOhm)
        put("raw_impedance", rawImpedance.joinToString(","))
        put("algorithm", algorithm)
        put("algorithm_type", algorithmType)
        put("normalized_impedance", normalizedImpedance.joinToString(","))
        put("weight_sync", if (shouldSync) SyncStatus.PENDING.code else SyncStatus.NONE.code)
        put("fat_sync", if (shouldSync && bodyFatPercent != null) SyncStatus.PENDING.code else SyncStatus.NONE.code)
    }
}

private fun Cursor.profile(): FamilyProfile = FamilyProfile(
    id = text("id"),
    name = text("name"),
    age = int("age"),
    sex = ProfileSex.valueOf(text("sex")),
    heightCm = int("height_cm"),
)

private fun Cursor.measurement(): Measurement = Measurement(
    id = text("id"),
    profileId = text("profile_id"),
    capturedAt = CapturedAt(
        epochMillis = getLong(getColumnIndexOrThrow("epoch_millis")),
        localDate = text("local_date"),
        zoneId = text("zone_id"),
        zoneOffsetSeconds = int("zone_offset_seconds"),
    ),
    weightKg = getDouble(getColumnIndexOrThrow("weight_kg")),
    bodyFatPercent = optionalDouble("body_fat_percent"),
    bmi = optionalDouble("bmi"),
    impedanceOhm = optionalDouble("impedance_ohm"),
    rawImpedance = decimals("raw_impedance"),
    algorithm = optionalText("algorithm"),
    algorithmType = getColumnIndexOrThrow("algorithm_type").let { column ->
        if (isNull(column)) null else getInt(column)
    },
    normalizedImpedance = decimals("normalized_impedance"),
    weightSync = SyncStatus.fromCode(int("weight_sync")),
    bodyFatSync = SyncStatus.fromCode(int("fat_sync")),
)

private fun Cursor.text(column: String): String = getString(getColumnIndexOrThrow(column))

private fun Cursor.optionalText(column: String): String? = getString(getColumnIndexOrThrow(column))

private fun Cursor.int(column: String): Int = getInt(getColumnIndexOrThrow(column))

private fun Cursor.optionalDouble(column: String): Double? = getColumnIndexOrThrow(column).let {
    if (isNull(it)) null else getDouble(it)
}

private fun Cursor.decimals(column: String): List<Double> = text(column).let { value ->
    if (value.isEmpty()) emptyList() else value.split(',').map(String::toDouble)
}

package com.welland.a1.data

import com.welland.a1.scale.BODY_COMPOSITION_VERSION
import com.welland.a1.scale.estimateBodyComposition
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

object CsvExport {
    const val MIME_TYPE = "text/csv"

    /** Writes a snapshot of one profile. The caller owns the stream. */
    fun write(output: OutputStream, profileId: String, measurements: List<Measurement>) {
        output.write(byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()))
        val writer = output.bufferedWriter(Charsets.UTF_8)
        writer.write(
            "measured_at,local_date,time_zone,weight_kg,body_fat_pct,bmi,fat_source," +
                "fat_mass_kg,fat_free_mass_kg,fat_free_pct,body_water_pct,body_water_kg," +
                "basal_metabolism_kcal_per_day,body_composition_version\r\n",
        )
        val selected = measurements.filter { it.profileId == profileId }
            .sortedWith(compareByDescending<Measurement> { it.capturedAt.epochMillis }.thenByDescending { it.id })
        for (measurement in selected) {
            val time = measurement.capturedAt
            val instant = Instant.ofEpochMilli(time.epochMillis)
            val offset = ZoneOffset.ofTotalSeconds(time.zoneOffsetSeconds)
            val row = listOf(
                DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(instant.atOffset(offset)),
                time.localDate,
                time.zoneId,
                measurement.weightKg.toString(),
                measurement.bodyFatPercent?.toString().orEmpty(),
                measurement.bmi?.toString().orEmpty(),
                if (measurement.bodyFatPercent == null) "" else "bia_estimate",
            )
            val composition = estimateBodyComposition(measurement.weightKg, measurement.bodyFatPercent)
            val estimates = if (composition == null) {
                List(7) { "" }
            } else {
                val decimals = listOf(
                    composition.fatMassKg,
                    composition.fatFreeMassKg,
                    composition.fatFreePercent,
                    composition.bodyWaterPercent,
                    composition.bodyWaterKg,
                ).map { "%.1f".format(Locale.ROOT, it) }
                decimals + listOf(
                    "%.0f".format(Locale.ROOT, composition.basalMetabolismKcalPerDay),
                    BODY_COMPOSITION_VERSION,
                )
            }
            writer.write((row + estimates).joinToString(",", transform = ::escape))
            writer.write("\r\n")
        }
        writer.flush()
    }

    private fun escape(field: String): String =
        if (field.any { it == ',' || it == '"' || it == '\r' || it == '\n' }) {
            "\"${field.replace("\"", "\"\"")}\""
        } else {
            field
        }
}

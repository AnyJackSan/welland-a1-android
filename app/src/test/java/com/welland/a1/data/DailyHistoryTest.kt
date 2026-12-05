package com.welland.a1.data

import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class DailyHistoryTest {
    @Test
    fun trendChoosesLatestAvailableMetricForEachCapturedDate() {
        val morning = measurement("person", "2026-12-05T00:00:00Z", 59.3, 12.4)
        val evening = measurement("person", "2026-12-05T14:00:00Z", 59.6)
        val nextDay = measurement("person", "2026-12-05T16:02:00Z", 59.1, 12.0)
        val history = listOf(nextDay, morning, evening)

        assertEquals(
            listOf(TrendPoint("2026-12-05", 59.6), TrendPoint("2026-12-06", 59.1)),
            dailyTrend(history, Metric.WEIGHT),
        )
        assertEquals(
            listOf(TrendPoint("2026-12-05", 12.4), TrendPoint("2026-12-06", 12.0)),
            dailyTrend(history, Metric.BODY_FAT),
        )
        assertEquals(28_800, nextDay.capturedAt.zoneOffsetSeconds)
    }

    @Test(expected = IllegalArgumentException::class)
    fun trendRejectsMixedProfiles() {
        val first = measurement("person-a", "2026-12-05T00:00:00Z", 59.3)
        val second = measurement("person-b", "2026-12-05T14:00:00Z", 71.6)
        dailyTrend(listOf(first, second), Metric.WEIGHT)
    }

    @Test
    fun csvIncludesOnlySelectedProfileAndKeepsBothReadingsAndEmptyBodyFat() {
        val morning = measurement("person-a", "2026-12-05T00:00:00Z", 59.3, 12.4)
        val evening = measurement("person-a", "2026-12-05T14:00:00Z", 59.6)
        val other = measurement("person-b", "2026-12-05T16:02:00Z", 71.1, 12.0)
        val output = ByteArrayOutputStream()
        CsvExport.write(output, "person-a", listOf(morning, other, evening))
        val bytes = output.toByteArray()

        assertArrayEquals(byteArrayOf(-17, -69, -65), bytes.copyOf(3))
        assertEquals(
            "measured_at,local_date,time_zone,weight_kg,body_fat_pct,bmi,fat_source," +
                "fat_mass_kg,fat_free_mass_kg,fat_free_pct,body_water_pct,body_water_kg," +
                "basal_metabolism_kcal_per_day,body_composition_version\r\n" +
                "2026-12-05T22:00:00+08:00,2026-12-05,Asia/Hong_Kong,59.6,,,,,,,,,,\r\n" +
                "2026-12-05T08:00:00+08:00,2026-12-05,Asia/Hong_Kong,59.3,12.4,,bia_estimate," +
                "7.4,51.9,87.6,63.9,37.9,1643,wang73_cunningham_1980_v1\r\n",
            bytes.decodeToString(startIndex = 3),
        )
    }

    private fun measurement(profileId: String, timestamp: String, weight: Double, fat: Double? = null) =
        Measurement(
            profileId = profileId,
            capturedAt = CapturedAt.from(Instant.parse(timestamp), ZoneId.of("Asia/Hong_Kong")),
            weightKg = weight,
            bodyFatPercent = fat,
        )
}

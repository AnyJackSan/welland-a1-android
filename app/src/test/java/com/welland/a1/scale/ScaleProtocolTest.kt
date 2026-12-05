package com.welland.a1.scale

import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScaleProtocolTest {
    private val profile = ScaleProfile(age = 23, heightCm = 170, sex = Sex.MALE)

    @Test fun `known A1 notifications decode stable weight and dual ADC`() {
        val weight = decode("AC298068E2C2020005400000000000000029D511") as ScalePacket.Weight
        val impedance = decode("AC290200020501D8018068E2C20000000029D60E") as ScalePacket.Impedance

        assertEquals(58.05, weight.kg, 0.001)
        assertTrue(weight.stable)
        assertEquals(listOf(517, 472), impedance.channels)
        assertEquals(58.05, requireNotNull(impedance.weight).kg, 0.001)
        assertTrue(requireNotNull(impedance.weight).stable)
        assertEquals(41, impedance.algorithmType)
    }

    @Test fun `short corrupt and impossible notifications are ignored`() {
        assertNull(decode("AC298068E2C2020005400000000000000029D5"))
        assertNull(decode("AC298068E2C2020005400000000000000029D51F"))
        assertNull(decode("AC291400020501D8018068E2C20000000029D600"))
    }

    @Test fun `estimation requires valid resistance in the studied age range`() {
        val result = BodyFatEstimate.reading(58.1, profile, listOf(506, 465))
        assertEquals(20.1, result.bmi, 0.001)
        assertEquals(11.4, requireNotNull(result.bodyFatPercent), 0.001)
        assertEquals(506.0, requireNotNull(result.resistanceOhm), 0.001)
        assertNull(BodyFatEstimate.reading(58.1, profile, listOf(0, 0)).bodyFatPercent)
        assertNull(BodyFatEstimate.reading(58.1, profile.copy(age = 63), listOf(506, 465)).bodyFatPercent)
    }

    @Test fun `session accepts the two live frames in either order`() {
        val weight = requireNotNull(decode("AC298068E2C2020005400000000000000029D511"))
        // Remove the embedded stable flag so each order must wait for the independent weight packet.
        val impedance = requireNotNull(decode("AC290200020501D8010068E2C20000000029D60E"))
        for ((first, second) in listOf(weight to impedance, impedance to weight)) {
            val session = MeasurementSession(profile)
            assertNull(session.accept(first))
            val reading = requireNotNull(session.accept(second))
            assertEquals(58.05, reading.weightKg, 0.001)
            assertNotNull(reading.bodyFatPercent)
            assertEquals(listOf(517.0, 472.0), reading.normalizedImpedance)
        }
    }

    @Test fun `A1 final weight with no electrode contact still produces a reading`() {
        val session = MeasurementSession(profile)
        val reading = requireNotNull(session.accept(requireNotNull(decode("AC2902000000000001806813EC0000000029D609"))))
        assertEquals(5.10, reading.weightKg, 0.001)
        assertEquals(listOf(0, 0), reading.rawAdc)
        assertNull(reading.resistanceOhm)
        assertNull(reading.bodyFatPercent)
    }

    @Test fun `session avoids mismatched ADC and records stable weight after step off`() {
        val session = MeasurementSession(profile)
        assertNull(session.accept(ScalePacket.Weight(65.0, stable = true)))
        assertNull(session.accept(ScalePacket.Impedance(listOf(507, 462), ScalePacket.Weight(75.0, stable = true))))
        val reading = requireNotNull(session.accept(ScalePacket.Weight(0.0, stable = false)))
        assertEquals(65.0, reading.weightKg, 0.001)
        assertNull(reading.bodyFatPercent)
    }

    @Test fun `profile command contains timezone profile fields and outgoing checksum`() {
        val result = ScaleProtocol.initialize(profile, Instant.ofEpochSecond(0x01020304), ZoneOffset.ofHoursMinutes(-3, -30))
        assertArrayEquals("AC2701020304F20001AA0000170100000300D092".hexBytes(), result)
    }

    private fun decode(value: String): ScalePacket? = ScaleProtocol.decode(value.hexBytes())
    private fun String.hexBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}

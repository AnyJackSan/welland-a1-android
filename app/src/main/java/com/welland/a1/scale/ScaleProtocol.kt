package com.welland.a1.scale

import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt

enum class Sex { MALE, FEMALE }

data class ScaleProfile(val age: Int, val heightCm: Int, val sex: Sex)

data class ScaleDevice(val name: String, val address: String, val rssi: Int)

enum class ScaleStage { SCANNING, CONNECTING, WAITING_FOR_WEIGHT, WAITING_FOR_IMPEDANCE }

data class ScaleProgress(val stage: ScaleStage, val weightKg: Double? = null)

data class ScaleReading(
    val weightKg: Double,
    val bmi: Double,
    val bodyFatPercent: Double?,
    val resistanceOhm: Double?,
    val rawAdc: List<Int>,
    val algorithmType: Int? = null,
    val normalizedImpedance: List<Double> = emptyList(),
)

class ScaleException(message: String) : Exception(message)

internal sealed interface ScalePacket {
    data class Weight(val kg: Double, val stable: Boolean, val algorithmType: Int? = null) : ScalePacket
    data class Impedance(val channels: List<Int>, val weight: Weight?, val algorithmType: Int? = null) : ScalePacket
}

internal object ScaleProtocol {
    const val DEVICE_NAME_PREFIX = "AFU-WL"
    const val CONNECTED_DEVICE_TYPE = 0x27

    fun isSupportedAdvertisement(name: String, vendorType: Int): Boolean =
        name.startsWith(DEVICE_NAME_PREFIX, ignoreCase = true) && vendorType == CONNECTED_DEVICE_TYPE

    fun decode(value: ByteArray): ScalePacket? {
        if (value.size != 20 || value.unsigned(0) != 0xAC || value.unsigned(1) and 0x80 != 0) return null
        val checksum = (2..18).sumOf { value.unsigned(it) } and 0x1F
        if (checksum != value.unsigned(19) and 0x1F) return null

        return when (value.unsigned(18)) {
            0xD5 -> value.weightAt(2).copy(algorithmType = value.unsigned(17))
            0xD6 -> decodeImpedance(value)
            else -> null
        }
    }

    private fun decodeImpedance(value: ByteArray): ScalePacket.Impedance? {
        val count = value.unsigned(2)
        val modeIndex = 4 + count * 2
        // Byte 17 carries the algorithm identifier. Neither ADC nor weight may read into it.
        if (modeIndex >= 17) return null
        val channels = (0 until count).map { index ->
            val offset = 4 + 2 * index
            (value.unsigned(offset) shl 8) or value.unsigned(offset + 1)
        }
        val weight = if (value.unsigned(modeIndex) == 1 && modeIndex + 4 < 17) {
            value.weightAt(modeIndex + 1)
        } else {
            null
        }
        return ScalePacket.Impedance(channels, weight, value.unsigned(17))
    }

    private fun ByteArray.weightAt(offset: Int): ScalePacket.Weight {
        val flags = unsigned(offset)
        val high = unsigned(offset + 1)
        val grams = ((high and 0x03) shl 16) or (unsigned(offset + 2) shl 8) or unsigned(offset + 3)
        val division = (high shr 2) and 0x07
        val tenGrams = (grams + if (grams % 10 == 9) 1 else 0) / 10
        val kg = when (division) {
            0 -> ((grams + 5) / 10) / 100.0
            1 -> {
                val centiKg = (if (grams % 10 == 9) grams + 10 else grams) / 10
                (((centiKg + 1) / 2) * 2) / 100.0
            }
            2 -> (((grams + 20) / 50) * 5) / 100.0
            3 -> ((tenGrams + 5) / 10) / 10.0
            4 -> {
                val deciKg = (if (tenGrams % 10 == 9) tenGrams + 10 else tenGrams) / 10
                (((deciKg + 1) / 2) * 2) / 10.0
            }
            else -> round(grams / 100.0) / 10.0
        }
        return ScalePacket.Weight(kg, grams > 0 && flags and 0x80 != 0)
    }

    fun initialize(profile: ScaleProfile, now: Instant, offset: ZoneOffset): ByteArray {
        val epochSeconds = now.epochSecond.coerceIn(0, 0xFFFF_FFFFL)
        return ByteArray(20).apply {
            this[0] = 0xAC.toByte()
            this[1] = CONNECTED_DEVICE_TYPE.toByte()
            repeat(4) { index -> this[2 + index] = (epochSeconds shr (24 - index * 8)).toByte() }
            this[6] = (offset.totalSeconds / 900).toByte()
            this[8] = 1 // The scale uses its first profile slot.
            this[9] = profile.heightCm.toByte()
            this[12] = profile.age.toByte()
            this[13] = if (profile.sex == Sex.MALE) 1 else 2
            this[16] = 0x03 // Enable impedance measurement.
            this[18] = 0xD0.toByte()
            this[19] = (2..18).sumOf { unsigned(it) }.toByte()
        }
    }

    private fun ByteArray.unsigned(index: Int): Int = this[index].toInt() and 0xFF
}

internal object BodyFatEstimate {
    fun reading(
        weightKg: Double,
        profile: ScaleProfile,
        channels: List<Int>,
        algorithmType: Int? = null,
        adcWeightKg: Double = weightKg,
    ): ScaleReading {
        val heightMeters = profile.heightCm / 100.0
        val bmi = ((weightKg / (heightMeters * heightMeters)) * 10).roundToInt() / 10.0
        val normalized = normalize(channels, adcWeightKg)
        // Five-channel variants place the whole-body reading last. Keep stored values in wire order.
        val preferred = if (normalized.size == 5) listOf(normalized.last()) + normalized.dropLast(1) else normalized
        val resistance = preferred.firstOrNull { it in 100.0..1500.0 }
        val bodyFat = resistance?.let { segal(weightKg, profile, it) }
        return ScaleReading(weightKg, bmi, bodyFat, resistance, channels, algorithmType, normalized)
    }

    private fun normalize(channels: List<Int>, weightKg: Double): List<Double> =
        channels.map { raw ->
            val ohms = if (channels.size != 5 && raw >= 1500 && weightKg > 0) {
                (raw - 1000 - 4 * weightKg) / 6
            } else {
                raw.toDouble()
            }
            (ohms * 100).roundToInt() / 100.0
        }

    private fun segal(weightKg: Double, profile: ScaleProfile, resistance: Double): Double? {
        if (profile.age !in 17..62) return null

        val heightSquared = (profile.heightCm * profile.heightCm).toDouble()
        val age = profile.age
        val male = profile.sex == Sex.MALE
        val lowerFat = if (male) {
            9.33285 + 0.00066360 * heightSquared - 0.02117 * resistance + 0.62854 * weightKg - 0.12380 * age
        } else {
            10.43485 + 0.00064602 * heightSquared - 0.01397 * resistance + 0.42087 * weightKg
        }
        val breakPoint = if (male) 20.0 else 30.0
        val leanKg = when {
            100 * (weightKg - lowerFat) / weightKg < breakPoint -> lowerFat
            male -> 14.52435 + 0.00088580 * heightSquared - 0.02999 * resistance + 0.42688 * weightKg - 0.07002 * age
            else -> 9.37938 + 0.00091186 * heightSquared - 0.01466 * resistance + 0.29990 * weightKg - 0.07012 * age
        }
        val boundedLeanKg = leanKg.coerceIn(weightKg * 0.35, weightKg * 0.97)
        val bodyFat = (100 * (weightKg - boundedLeanKg) / weightKg).coerceIn(if (male) 3.0 else 8.0, 60.0)
        return (bodyFat * 10).roundToInt() / 10.0
    }
}

internal class MeasurementSession(private val profile: ScaleProfile) {
    private var stableWeight: ScalePacket.Weight? = null
    private var pendingImpedance: ScalePacket.Impedance? = null

    val stableWeightKg: Double? get() = stableWeight?.kg

    fun accept(packet: ScalePacket): ScaleReading? {
        when (packet) {
            is ScalePacket.Weight -> {
                if (packet.stable && packet.kg >= 1.0) {
                    pendingImpedance = pendingImpedance?.takeIf { it.matches(packet) }
                    stableWeight = packet
                } else if (packet.kg >= 1.0 && stableWeight?.let { abs(it.kg - packet.kg) > 0.5 } == true) {
                    stableWeight = null
                    pendingImpedance = null
                } else if (packet.kg < 1.0) {
                    weightOnly()?.let { return it }
                    pendingImpedance = null
                }
            }
            is ScalePacket.Impedance -> {
                val weight = stableWeight ?: packet.weight?.takeIf { it.stable && it.kg >= 1.0 }
                if (weight == null || packet.matches(weight)) pendingImpedance = packet
                if (weight?.stable == true && pendingImpedance === packet) stableWeight = weight
            }
        }

        val weight = stableWeight ?: return null
        val adc = pendingImpedance ?: return null
        val reading = reading(weight, adc)
        return reading.takeIf { it.resistanceOhm != null || adc.weight?.stable == true }
    }

    fun weightOnly(): ScaleReading? = stableWeight?.let { reading(it, pendingImpedance) }

    private fun reading(weight: ScalePacket.Weight, adc: ScalePacket.Impedance?): ScaleReading =
        BodyFatEstimate.reading(
            weightKg = weight.kg,
            profile = profile,
            channels = adc?.channels.orEmpty(),
            algorithmType = adc?.algorithmType ?: weight.algorithmType,
            adcWeightKg = adc?.weight?.kg?.takeIf { it > 0 } ?: weight.kg,
        )

    private fun ScalePacket.Impedance.matches(weight: ScalePacket.Weight): Boolean =
        this.weight?.kg?.takeIf { it > 0 }?.let { abs(it - weight.kg) <= 0.5 } ?: true
}

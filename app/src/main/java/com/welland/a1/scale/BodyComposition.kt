package com.welland.a1.scale

const val BODY_COMPOSITION_VERSION = "wang73_cunningham_1980_v1"

data class BodyComposition(
    val fatMassKg: Double,
    val fatFreeMassKg: Double,
    val fatFreePercent: Double,
    val bodyWaterPercent: Double,
    val bodyWaterKg: Double,
    val basalMetabolismKcalPerDay: Double,
)

/**
 * Derives composition from the weight and body-fat value stored at measurement time. Fat and
 * fat-free mass are arithmetic quantities. Water and basal metabolism use adult population
 * estimates from the same fat-free mass input and can vary with individual physiology.
 */
fun estimateBodyComposition(
    weightKg: Double,
    bodyFatPercent: Double?,
): BodyComposition? {
    if (!weightKg.isFinite() || weightKg <= 0) return null
    if (bodyFatPercent == null || !bodyFatPercent.isFinite() || bodyFatPercent <= 0 || bodyFatPercent >= 100) return null

    val fatFreePercent = 100 - bodyFatPercent
    val fatFreeMassKg = weightKg * (fatFreePercent / 100)

    // Wang et al. describe an average adult fat-free mass hydration fraction near 0.73.
    // https://doi.org/10.1111/j.1749-6632.2000.tb06472.x
    val hydrationFraction = 0.73
    // Cunningham's adult population prediction uses lean body mass in kilograms.
    // https://pubmed.ncbi.nlm.nih.gov/7435418/
    val basalMetabolism = 500 + 22 * fatFreeMassKg
    if (!basalMetabolism.isFinite()) return null

    return BodyComposition(
        fatMassKg = weightKg * (bodyFatPercent / 100),
        fatFreeMassKg = fatFreeMassKg,
        fatFreePercent = fatFreePercent,
        bodyWaterPercent = fatFreePercent * hydrationFraction,
        bodyWaterKg = fatFreeMassKg * hydrationFraction,
        basalMetabolismKcalPerDay = basalMetabolism,
    )
}

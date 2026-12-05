package com.welland.a1.scale

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BodyCompositionTest {
    @Test fun `upstream weight and body fat feed the Wang and Cunningham models`() {
        val result = requireNotNull(estimateBodyComposition(58.10, 11.4))

        assertEquals(6.6234, result.fatMassKg, 0.000001)
        assertEquals(51.4766, result.fatFreeMassKg, 0.000001)
        assertEquals(88.6, result.fatFreePercent, 0.000001)
        assertEquals(64.678, result.bodyWaterPercent, 0.000001)
        assertEquals(37.577918, result.bodyWaterKg, 0.000001)
        assertEquals(1632.4852, result.basalMetabolismKcalPerDay, 0.000001)
    }

    @Test fun `same fat fraction at a different weight keeps the same water fraction`() {
        val lighter = requireNotNull(estimateBodyComposition(60.0, 20.0))
        val heavier = requireNotNull(estimateBodyComposition(75.0, 20.0))

        assertEquals(lighter.bodyWaterPercent, heavier.bodyWaterPercent, 0.000001)
        assertEquals(35.04, lighter.bodyWaterKg, 0.000001)
        assertEquals(43.8, heavier.bodyWaterKg, 0.000001)
        assertEquals(75.0, heavier.fatMassKg + heavier.fatFreeMassKg, 0.000001)
    }

    @Test fun `weight only or invalid inputs do not produce estimates`() {
        assertNull(estimateBodyComposition(58.0, null))
        assertNull(estimateBodyComposition(0.0, 21.0))
        assertNull(estimateBodyComposition(Double.POSITIVE_INFINITY, 21.0))
        assertNull(estimateBodyComposition(Double.MAX_VALUE, 21.0))
        assertNull(estimateBodyComposition(58.0, Double.NaN))
        assertNull(estimateBodyComposition(58.0, 0.0))
        assertNull(estimateBodyComposition(58.0, 100.0))
    }
}

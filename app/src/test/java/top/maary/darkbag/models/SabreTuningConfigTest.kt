package top.maary.darkbag.models

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SabreTuningConfigTest {

    @Test
    fun testDefaultsAndDisabledEffective() {
        val cfg = SabreTuningConfig.DEFAULT
        assertEquals(0.15f, cfg.sharpenStrength, 1e-6f)
        assertEquals(2.0f, cfg.coringThreshold, 1e-6f)
        assertEquals(1.0f, cfg.kernelScale, 1e-6f)
        assertEquals(1.0f, cfg.motionStrictness, 1e-6f)
        assertEquals(0.0f, cfg.dynamicUnderexposureMaxEv, 1e-6f)
        assertNull(cfg.effectiveDynamicUnderexposureCap())
        assertNull(cfg.formatMetadataSummary())

        val disabledCustom = SabreTuningConfig(
            enabled = false,
            sharpenStrength = 0.50f,
            coringThreshold = 3.5f,
            kernelScale = 0.80f,
            motionStrictness = 1.8f,
            dynamicUnderexposureMaxEv = -1.0f
        )
        assertArrayEquals(
            floatArrayOf(0.15f, 2.0f, 1.0f, 1.0f),
            disabledCustom.toNativeFloatArray(),
            1e-6f
        )
        assertNull(disabledCustom.effectiveDynamicUnderexposureCap())
        assertNull(disabledCustom.formatMetadataSummary())
    }

    @Test
    fun testSanitizedClampsAndRejectsNonFinite() {
        val outOfBounds = SabreTuningConfig(
            enabled = true,
            sharpenStrength = 2.0f,
            coringThreshold = 0.1f,
            kernelScale = 5.0f,
            motionStrictness = 0.0f,
            dynamicUnderexposureMaxEv = -4.0f
        ).sanitized()
        assertEquals(0.60f, outOfBounds.sharpenStrength, 1e-6f)
        assertEquals(1.0f, outOfBounds.coringThreshold, 1e-6f)
        assertEquals(1.25f, outOfBounds.kernelScale, 1e-6f)
        assertEquals(0.5f, outOfBounds.motionStrictness, 1e-6f)
        assertEquals(-2.0f, outOfBounds.dynamicUnderexposureMaxEv, 1e-6f)

        val nonFinite = SabreTuningConfig(
            enabled = true,
            sharpenStrength = Float.NaN,
            coringThreshold = Float.POSITIVE_INFINITY,
            kernelScale = Float.NEGATIVE_INFINITY,
            motionStrictness = Float.NaN,
            dynamicUnderexposureMaxEv = 1.5f
        ).sanitized()
        assertEquals(0.15f, nonFinite.sharpenStrength, 1e-6f)
        assertEquals(2.0f, nonFinite.coringThreshold, 1e-6f)
        assertEquals(1.0f, nonFinite.kernelScale, 1e-6f)
        assertEquals(1.0f, nonFinite.motionStrictness, 1e-6f)
        assertEquals(0.0f, nonFinite.dynamicUnderexposureMaxEv, 1e-6f)
    }

    @Test
    fun testPresetsAndMetadataSummary() {
        val natural = SabreTuningConfig.PRESET_NATURAL_RAW
        assertArrayEquals(floatArrayOf(0.0f, 2.0f, 0.85f, 1.35f), natural.toNativeFloatArray(), 1e-6f)
        assertEquals(-1.0f, natural.effectiveDynamicUnderexposureCap()!!, 1e-6f)
        val summary = natural.formatMetadataSummary()
        assertNotNull(summary)
        assertTrue(summary!!.contains("Sharp 0.00"))
        assertTrue(summary.contains("Kernel 0.85×"))
        assertTrue(summary.contains("Deghost 1.35×"))
        assertTrue(summary.contains("Cap -1.0 EV"))
    }
}

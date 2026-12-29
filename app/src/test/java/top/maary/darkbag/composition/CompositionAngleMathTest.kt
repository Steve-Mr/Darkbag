package top.maary.darkbag.composition

import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.maary.darkbag.models.AngleGuidance

class CompositionAngleMathTest {

    @Test
    fun computeTilt_uprightPortrait_isZeroPitchAndRoll() {
        val sample = CompositionAngleMath.computeTilt(0f, 9.81f, 0f, Surface.ROTATION_0)
        assertEquals(0f, sample.pitchDeg, 0.5f)
        assertEquals(0f, sample.rollDeg, 0.5f)
        assertTrue(CompositionAngleMath.isAligned(sample, AngleGuidance(0f, 5f, 0f, 3f)))
    }

    @Test
    fun computeTilt_flatLayStraightDown_isMinus90() {
        val sample = CompositionAngleMath.computeTilt(0f, 0f, 9.81f, Surface.ROTATION_0)
        assertEquals(-90f, sample.pitchDeg, 0.5f)
        val guidance = AngleGuidance(targetPitchDeg = -90f, toleranceDeg = 6f)
        assertTrue(guidance.isFlatLay)
        assertTrue(CompositionAngleMath.isAligned(sample, guidance))
    }

    @Test
    fun computeTilt_tabletop45Down_isMinus45() {
        val comp = 6.93f
        val sample = CompositionAngleMath.computeTilt(0f, comp, comp, Surface.ROTATION_0)
        assertEquals(-45f, sample.pitchDeg, 0.5f)
        assertEquals(0f, sample.rollDeg, 0.5f)
        assertTrue(CompositionAngleMath.isAligned(sample, AngleGuidance(-45f, 6f, 0f, 3f)))
        assertFalse(CompositionAngleMath.isAligned(sample, AngleGuidance(0f, 6f, 0f, 3f)))
    }

    @Test
    fun computeTilt_lowAngleUpward_isPositivePitch() {
        val sample = CompositionAngleMath.computeTilt(0f, 9.3f, -3.1f, Surface.ROTATION_0)
        assertTrue(sample.pitchDeg > 15f)
        assertTrue(CompositionAngleMath.isAligned(sample, AngleGuidance(18f, 6f, 0f, 3f)))
    }

    @Test
    fun computeTilt_rollOutOfTolerance_reportsNotAligned() {
        val sample = CompositionAngleMath.computeTilt(2.5f, 9.4f, 0f, Surface.ROTATION_0)
        assertFalse(CompositionAngleMath.isAligned(sample, AngleGuidance(0f, 6f, 0f, 3f)))
    }

    @Test
    fun computeTilt_rotation90_remapsGravityVector() {
        val sample = CompositionAngleMath.computeTilt(9.81f, 0f, 0f, Surface.ROTATION_90)
        assertEquals(0f, sample.pitchDeg, 0.5f)
        assertEquals(0f, sample.rollDeg, 0.5f)
    }

    @Test
    fun computeTilt_rotation180And270_remapGravityVectorsToZeroPitchAndRoll() {
        val upsideDown = CompositionAngleMath.computeTilt(0f, -9.81f, 0f, Surface.ROTATION_180)
        assertEquals(0f, upsideDown.pitchDeg, 0.5f)
        assertEquals(0f, upsideDown.rollDeg, 0.5f)
        assertTrue(CompositionAngleMath.isAligned(upsideDown, AngleGuidance(0f, 5f, 0f, 3f)))

        val cwLandscape = CompositionAngleMath.computeTilt(-9.81f, 0f, 0f, Surface.ROTATION_270)
        assertEquals(0f, cwLandscape.pitchDeg, 0.5f)
        assertEquals(0f, cwLandscape.rollDeg, 0.5f)
        assertTrue(CompositionAngleMath.isAligned(cwLandscape, AngleGuidance(0f, 5f, 0f, 3f)))
    }
}

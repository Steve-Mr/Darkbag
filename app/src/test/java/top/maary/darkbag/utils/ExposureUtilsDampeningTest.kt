package top.maary.darkbag.utils

import android.util.Range
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class ExposureUtilsDampeningTest {

    @Test
    fun calculateHdrPlusExposure_respectsAllowGainDampeningFlag() {
        val isoRange = Range(50, 3200)
        val timeRange = Range(100_000L, 1_000_000_000L)

        val damped = ExposureUtils.calculateHdrPlusExposure(
            currentIso = 100,
            currentTime = 16_000_000L,
            isoRange = isoRange,
            timeRange = timeRange,
            underexposureMode = "Dynamic (Experimental)",
            clippingRatio = 0.25,
            allowGainDampening = true
        )

        val undamped = ExposureUtils.calculateHdrPlusExposure(
            currentIso = 100,
            currentTime = 16_000_000L,
            isoRange = isoRange,
            timeRange = timeRange,
            underexposureMode = "Dynamic (Experimental)",
            clippingRatio = 0.25,
            allowGainDampening = false
        )

        assertTrue(undamped.digitalGain > damped.digitalGain)
    }
}

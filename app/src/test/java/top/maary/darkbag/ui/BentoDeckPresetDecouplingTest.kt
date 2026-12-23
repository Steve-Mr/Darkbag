package top.maary.darkbag.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.R
import top.maary.darkbag.databinding.CameraUiContainerBinding
import top.maary.darkbag.repository.DarkbagPreferences
import top.maary.darkbag.viewmodel.CameraUiTier

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BentoDeckPresetDecouplingTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.setTheme(R.style.AppTheme)
    }

    @Test
    fun resolveVisibilitySpec_enablesPresetBadgeAcrossAllTiersAndRespectsCustomPref() {
        val defaultPrefs = DarkbagPreferences(showPresetBadge = true)
        assertTrue(BentoDeckPreviewBinder.resolveVisibilitySpec(defaultPrefs, CameraUiTier.POINT_AND_SHOOT).showPresetBadge)
        assertTrue(BentoDeckPreviewBinder.resolveVisibilitySpec(defaultPrefs, CameraUiTier.FILM).showPresetBadge)
        assertTrue(BentoDeckPreviewBinder.resolveVisibilitySpec(defaultPrefs, CameraUiTier.PRO).showPresetBadge)
        assertTrue(BentoDeckPreviewBinder.resolveVisibilitySpec(defaultPrefs, CameraUiTier.CUSTOM).showPresetBadge)

        val hiddenBadgePrefs = DarkbagPreferences(showPresetBadge = false)
        assertFalse(BentoDeckPreviewBinder.resolveVisibilitySpec(hiddenBadgePrefs, CameraUiTier.CUSTOM).showPresetBadge)
        // Standard tiers always keep the preset badge accessible
        assertTrue(BentoDeckPreviewBinder.resolveVisibilitySpec(hiddenBadgePrefs, CameraUiTier.POINT_AND_SHOOT).showPresetBadge)
        assertTrue(BentoDeckPreviewBinder.resolveVisibilitySpec(hiddenBadgePrefs, CameraUiTier.FILM).showPresetBadge)
    }

    @Test
    fun applyVisibilitySpec_keepsProModuleHiddenInPsAndFilmWhenPresetIsActive() {
        val parent = FrameLayout(context)
        val binding = CameraUiContainerBinding.inflate(LayoutInflater.from(context), parent)
        val prefs = DarkbagPreferences()

        val psSpec = BentoDeckPreviewBinder.resolveVisibilitySpec(prefs, CameraUiTier.POINT_AND_SHOOT)
        BentoDeckPreviewBinder.applyVisibilitySpec(binding, psSpec, isAnyManual = false)
        assertEquals(View.GONE, binding.bentoProModule?.visibility)
        assertEquals(View.VISIBLE, binding.presetPillGroup.visibility)

        val filmSpec = BentoDeckPreviewBinder.resolveVisibilitySpec(prefs, CameraUiTier.FILM)
        BentoDeckPreviewBinder.applyVisibilitySpec(binding, filmSpec, isAnyManual = false)
        assertEquals(View.GONE, binding.bentoProModule?.visibility)
        assertEquals(View.VISIBLE, binding.presetPillGroup.visibility)

        val customHidden = BentoDeckPreviewBinder.resolveVisibilitySpec(
            DarkbagPreferences(showPresetBadge = false, showCompositionBadge = false),
            CameraUiTier.CUSTOM
        )
        BentoDeckPreviewBinder.applyVisibilitySpec(binding, customHidden, isAnyManual = false)
        assertEquals(View.GONE, binding.presetPillGroup.visibility)
        assertEquals(View.GONE, binding.compositionPillGroup.visibility)
    }
}

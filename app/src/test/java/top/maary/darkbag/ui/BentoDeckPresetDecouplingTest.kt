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

    @Test
    fun resolveVisibilitySpec_honorsMotionPhotoAndPlaygroundSwitchesAndGlobalEnablePlayground() {
        val defaults = DarkbagPreferences()
        assertFalse(BentoDeckPreviewBinder.resolveVisibilitySpec(defaults, CameraUiTier.POINT_AND_SHOOT).showMotionPhoto)
        assertFalse(BentoDeckPreviewBinder.resolveVisibilitySpec(defaults, CameraUiTier.POINT_AND_SHOOT).showPlaygroundButton)
        assertTrue(BentoDeckPreviewBinder.resolveVisibilitySpec(defaults, CameraUiTier.FILM).showMotionPhoto)
        assertTrue(BentoDeckPreviewBinder.resolveVisibilitySpec(defaults, CameraUiTier.FILM).showPlaygroundButton)
        assertTrue(BentoDeckPreviewBinder.resolveVisibilitySpec(defaults, CameraUiTier.PRO).showMotionPhoto)
        assertTrue(BentoDeckPreviewBinder.resolveVisibilitySpec(defaults, CameraUiTier.PRO).showPlaygroundButton)

        val customOff = DarkbagPreferences(showMotionPhotoButton = false, showPlaygroundButton = false)
        val customOffSpec = BentoDeckPreviewBinder.resolveVisibilitySpec(customOff, CameraUiTier.CUSTOM)
        assertFalse(customOffSpec.showMotionPhoto)
        assertFalse(customOffSpec.showPlaygroundButton)

        val globalPgDisabled = DarkbagPreferences(enablePlayground = false, showPlaygroundButton = true)
        assertFalse(BentoDeckPreviewBinder.resolveVisibilitySpec(globalPgDisabled, CameraUiTier.FILM).showPlaygroundButton)
        assertFalse(BentoDeckPreviewBinder.resolveVisibilitySpec(globalPgDisabled, CameraUiTier.PRO).showPlaygroundButton)
        assertFalse(BentoDeckPreviewBinder.resolveVisibilitySpec(globalPgDisabled, CameraUiTier.CUSTOM).showPlaygroundButton)
    }

    @Test
    fun applyVisibilitySpec_keepsFilmRowForMotionPhotoOnlyAndHidesEmptyRightBottomRow() {
        val parent = FrameLayout(context)
        val binding = CameraUiContainerBinding.inflate(LayoutInflater.from(context), parent)

        val motionOnlySpec = CameraBentoDeckView.DeckVisibilitySpec(
            tier = CameraUiTier.CUSTOM,
            showLogAndLut = false,
            showHdrPlusPill = false,
            showUnderexposure = false,
            showMotionPhoto = true,
            showPlaygroundButton = false,
            showSettingsButton = false
        )
        assertTrue(motionOnlySpec.showFilmRow)
        BentoDeckPreviewBinder.applyVisibilitySpec(
            binding,
            motionOnlySpec,
            supportsMotionPhoto = true,
            isFlashOrUnderexposureAvailable = false
        )
        assertEquals(View.VISIBLE, binding.bentoFilmRow?.visibility)
        assertEquals(View.VISIBLE, binding.motionPhotoButton?.visibility)
        assertEquals(View.GONE, binding.btnBentoPlayground?.visibility)
        assertEquals(View.GONE, binding.settingsButton.visibility)
        assertEquals(View.GONE, binding.bentoRightBottomRow?.visibility)
        val tierLp = binding.btnBentoTier?.layoutParams as android.view.ViewGroup.MarginLayoutParams
        assertEquals(0, tierLp.bottomMargin)

        val badge = android.widget.TextView(context)
        top.maary.darkbag.repository.SettingsRepository.resetForTest(context)
        val repo = top.maary.darkbag.repository.SettingsRepository.getInstance(context)
        repo.awaitHydratedBlocking()
        repo.setActiveCompositionTemplateId(null)
        BentoDeckPreviewBinder.bindPreviewCompositionBadge(badge, context, visible = true)
        assertEquals(View.VISIBLE, badge.visibility)
        assertEquals(context.getString(R.string.composition_badge_off), badge.text.toString())

        repo.setActiveCompositionTemplateId("thirds")
        BentoDeckPreviewBinder.bindPreviewCompositionBadge(badge, context, visible = true)
        assertEquals(context.getString(R.string.composition_name_thirds), badge.text.toString())

        BentoDeckPreviewBinder.bindPreviewCompositionBadge(badge, context, visible = false)
        assertEquals(View.GONE, badge.visibility)
    }
}

package top.maary.darkbag.fragments

import android.content.Context
import android.util.Size
import android.view.LayoutInflater
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.R
import top.maary.darkbag.repository.CameraHardwareCapabilities
import top.maary.darkbag.repository.DarkbagPreferences
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.repository.SettingsRepository

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class SettingsFragmentTest {

    @Test
    fun testRawVideoResolutionOptionsAndDefault() {
        assertEquals(
            listOf("Max Native (4:3)", "2K Open Gate (4:3)", "4K UHD (16:9)", "1080p (16:9)"),
            PreferenceKeys.RAW_VIDEO_RESOLUTION_OPTIONS
        )
        assertEquals("Max Native (4:3)", PreferenceKeys.DEFAULT_RAW_VIDEO_RESOLUTION)
    }

    @Test
    fun testSelectRawVideoSize_MaxNative() {
        val sizes = arrayOf(
            Size(1920, 1080),
            Size(3840, 2160),
            Size(4000, 3000),
            Size(1280, 720)
        )
        val selected = CameraHardwareCapabilities.selectRawVideoSize("Max Native (4:3)", sizes)
        assertEquals(Size(4000, 3000), selected)

        val legacySelected = CameraHardwareCapabilities.selectRawVideoSize("Max Native", sizes)
        assertEquals(Size(4000, 3000), legacySelected)

        val emptySelected = CameraHardwareCapabilities.selectRawVideoSize("Max Native (4:3)", emptyArray())
        assertEquals(Size(4000, 3000), emptySelected)
    }

    @Test
    fun testSelectRawVideoSize_2KOpenGate() {
        val sizes = arrayOf(
            Size(1920, 1080),
            Size(3840, 2160),
            Size(4000, 3000),
            Size(1280, 720)
        )
        val selected = CameraHardwareCapabilities.selectRawVideoSize("2K Open Gate (4:3)", sizes)
        assertEquals(Size(4000, 3000), selected)

        val emptySelected = CameraHardwareCapabilities.selectRawVideoSize("2K Open Gate (4:3)", emptyArray())
        assertEquals(Size(4000, 3000), emptySelected)
    }

    @Test
    fun testSelectRawVideoSize_4KUHD_Exact() {
        val sizes = arrayOf(
            Size(1920, 1080),
            Size(3840, 2160),
            Size(4000, 3000)
        )
        val selected = CameraHardwareCapabilities.selectRawVideoSize("4K UHD (16:9)", sizes)
        assertEquals(Size(3840, 2160), selected)

        val legacySelected = CameraHardwareCapabilities.selectRawVideoSize("4K UHD", sizes)
        assertEquals(Size(3840, 2160), legacySelected)
    }

    @Test
    fun testSelectRawVideoSize_4KUHD_Closest16x9() {
        val sizes = arrayOf(
            Size(1920, 1080),
            Size(4096, 2304), // 16:9 near 4K
            Size(4000, 3000)
        )
        val selected = CameraHardwareCapabilities.selectRawVideoSize("4K UHD (16:9)", sizes)
        assertEquals(Size(4096, 2304), selected)
    }

    @Test
    fun testSelectRawVideoSize_4KUHD_FallbackClosestArea() {
        // No 16:9 aspect sizes available (all 4:3)
        val sizes = arrayOf(
            Size(2000, 1500), // 3,000,000 px
            Size(3200, 2400), // 7,680,000 px (closest to 3840*2160 = 8,294,400)
            Size(4000, 3000)  // 12,000,000 px
        )
        val selected = CameraHardwareCapabilities.selectRawVideoSize("4K UHD (16:9)", sizes)
        assertEquals(Size(3200, 2400), selected)
    }

    @Test
    fun testSelectRawVideoSize_1080p_Exact() {
        val sizes = arrayOf(
            Size(1920, 1080),
            Size(3840, 2160),
            Size(4000, 3000)
        )
        val selected = CameraHardwareCapabilities.selectRawVideoSize("1080p (16:9)", sizes)
        assertEquals(Size(1920, 1080), selected)

        val legacySelected = CameraHardwareCapabilities.selectRawVideoSize("1080p", sizes)
        assertEquals(Size(1920, 1080), legacySelected)
    }

    @Test
    fun testSelectRawVideoSize_1080p_Closest16x9UnderWidth() {
        val sizes = arrayOf(
            Size(1280, 720), // 16:9 width <= 1920
            Size(3840, 2160),
            Size(4000, 3000)
        )
        val selected = CameraHardwareCapabilities.selectRawVideoSize("1080p", sizes)
        assertEquals(Size(1280, 720), selected)
    }

    @Test
    fun testSelectRawVideoSize_1080p_FallbackClosestArea() {
        // No 16:9 aspect sizes available (all 4:3)
        val sizes = arrayOf(
            Size(1600, 1200), // 1,920,000 px (closest to 1920*1080 = 2,073,600)
            Size(3200, 2400),
            Size(4000, 3000)
        )
        val selected = CameraHardwareCapabilities.selectRawVideoSize("1080p", sizes)
        assertEquals(Size(1600, 1200), selected)
    }

    @Test
    fun testSelectRawVideoSize_UnknownPreferenceFallsBackToMaxNative() {
        val sizes = arrayOf(
            Size(1920, 1080),
            Size(4000, 3000)
        )
        val selected = CameraHardwareCapabilities.selectRawVideoSize("Unknown", sizes)
        assertEquals(Size(4000, 3000), selected)
    }

    @Test
    fun testHardwareCapabilities_FpsAnd4kCropDetection() {
        // 1. 测试未获取到 characteristics 时的安全 fallback
        assertEquals(30, CameraHardwareCapabilities.getMaxSupportedFps(null))
        assertFalse(CameraHardwareCapabilities.is4kCropSupported(null))
        assertNull(CameraHardwareCapabilities.getMaxRawSize(null))

        // 2. 验证选项展示格式化逻辑
        val maxHardwareFps = 30
        val fpsOptions = listOf("24", "30", "60")
        val formatted = fpsOptions.map { fpsStr ->
            if ((fpsStr.toIntOrNull() ?: 24) > maxHardwareFps) {
                "$fpsStr (Unsupported)"
            } else {
                fpsStr
            }
        }
        assertEquals(listOf("24", "30", "60 (Unsupported)"), formatted)
    }

    @Test
    fun testBurstProcessingStrategies() {
        assertEquals(
            listOf(PreferenceKeys.BURST_STRATEGY_BALANCED, PreferenceKeys.BURST_STRATEGY_AGGRESSIVE),
            PreferenceKeys.BURST_PROCESSING_STRATEGIES
        )
        assertEquals("Balanced (Smooth UI)", PreferenceKeys.BURST_STRATEGY_BALANCED)
        assertEquals("Rapid Burst (Maximum Shots)", PreferenceKeys.BURST_STRATEGY_AGGRESSIVE)
    }

    @Test
    fun testHdrFusionModes() {
        assertEquals("hdr_fusion_mode", PreferenceKeys.KEY_HDR_FUSION_MODE)
        assertEquals(
            listOf(
                PreferenceKeys.HDR_FUSION_AUTO,
                PreferenceKeys.HDR_FUSION_SPATIAL_RCD,
                PreferenceKeys.HDR_FUSION_SABRE,
                PreferenceKeys.HDR_FUSION_CLASSIC
            ),
            PreferenceKeys.HDR_FUSION_MODES
        )
        assertEquals("Auto (Spatial / Sabre Zoom)", PreferenceKeys.HDR_FUSION_AUTO)
        assertEquals("Spatial Merge + RCD", PreferenceKeys.HDR_FUSION_SPATIAL_RCD)
        assertEquals("Sabre (Super-Resolution)", PreferenceKeys.HDR_FUSION_SABRE)
        assertEquals("Classic HDR+ (Wiener)", PreferenceKeys.HDR_FUSION_CLASSIC)
    }

    @Test
    fun testHdrFusionModeConstantsAndMapping() {
        // Verify key and list constants
        assertEquals("hdr_fusion_mode", PreferenceKeys.KEY_HDR_FUSION_MODE)
        assertEquals(4, PreferenceKeys.HDR_FUSION_MODES.size)

        // Verify index contract matches pipeline fusionMode integers:
        // 0 -> Auto, 1 -> Spatial + RCD, 2 -> Sabre, 3 -> Classic
        assertEquals(0, PreferenceKeys.HDR_FUSION_MODES.indexOf(PreferenceKeys.HDR_FUSION_AUTO))
        assertEquals(1, PreferenceKeys.HDR_FUSION_MODES.indexOf(PreferenceKeys.HDR_FUSION_SPATIAL_RCD))
        assertEquals(2, PreferenceKeys.HDR_FUSION_MODES.indexOf(PreferenceKeys.HDR_FUSION_SABRE))
        assertEquals(3, PreferenceKeys.HDR_FUSION_MODES.indexOf(PreferenceKeys.HDR_FUSION_CLASSIC))

        // Contract verification of CameraFragment preference resolution
        fun mapPreferenceToFusionMode(pref: String?): Int = when (pref) {
            PreferenceKeys.HDR_FUSION_SPATIAL_RCD -> 1
            PreferenceKeys.HDR_FUSION_SABRE -> 2
            PreferenceKeys.HDR_FUSION_CLASSIC -> 3
            else -> 0
        }

        assertEquals(0, mapPreferenceToFusionMode(PreferenceKeys.HDR_FUSION_AUTO))
        assertEquals(1, mapPreferenceToFusionMode(PreferenceKeys.HDR_FUSION_SPATIAL_RCD))
        assertEquals(2, mapPreferenceToFusionMode(PreferenceKeys.HDR_FUSION_SABRE))
        assertEquals(3, mapPreferenceToFusionMode(PreferenceKeys.HDR_FUSION_CLASSIC))
        assertEquals(0, mapPreferenceToFusionMode("Unknown"))
        assertEquals(0, mapPreferenceToFusionMode(null))
    }

    @Test
    fun testFragmentSettingsBindingParity() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val themedContext = android.view.ContextThemeWrapper(context, top.maary.darkbag.R.style.AppTheme)
        val inflater = android.view.LayoutInflater.from(themedContext)
        val binding = top.maary.darkbag.databinding.FragmentSettingsBinding.inflate(inflater)

        // 6 top-level domain module trays
        assertNotNull(binding.cardTrayStartup)
        assertNotNull(binding.cardTrayCapture)
        assertNotNull(binding.cardTrayColor)
        assertNotNull(binding.cardTrayHalfFrame)
        assertNotNull(binding.cardTrayOutput)
        assertNotNull(binding.cardTrayAbout)
        assertNotNull(binding.sectionDebug)

        // All 4 embedded drawers start collapsed (View.GONE)
        assertEquals(android.view.View.GONE, binding.containerViewfinderContent.visibility)
        assertEquals(android.view.View.GONE, binding.containerComputeContent.visibility)
        assertEquals(android.view.View.GONE, binding.containerVideoContent.visibility)
        assertEquals(android.view.View.GONE, binding.containerOutputStorageContent.visibility)

        // Multi-camera moved into Experimental Lab (sectionDebug) alongside color harmonization
        assertNotNull(binding.sectionDebug.findViewById(R.id.card_tray_exp_multicam))
        assertNotNull(binding.cardTrayExpMulticam.findViewById(R.id.switch_exp_multicam_color_harmonization))
        assertNotNull(binding.sectionDebug.findViewById(R.id.card_tray_exp_raw_motion))
        assertNotNull(binding.sectionDebug.findViewById(R.id.card_tray_exp_sabre))
        assertNotNull(binding.cardTrayAbout.findViewById(R.id.btn_replay_onboarding))

        assertNotNull(binding.btnCloseExperimental)
        assertNotNull(binding.cardStartupCamera)
        assertNotNull(binding.cardStartupPlayground)
    }

    @Test
    fun testBentoSettingsMatrixParity() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val themedContext = android.view.ContextThemeWrapper(context, top.maary.darkbag.R.style.AppTheme)
        val inflater = android.view.LayoutInflater.from(themedContext)
        val binding = top.maary.darkbag.databinding.FragmentSettingsBinding.inflate(inflater)

        // Top Bento Header
        org.junit.Assert.assertNotNull(binding.cardSettingsHeader)
        org.junit.Assert.assertNotNull(binding.btnSettingsBack)

        // Section 1: Shooting & Capture Modes
        org.junit.Assert.assertNotNull(binding.tileHfSaveRaw)
        org.junit.Assert.assertNotNull(binding.tileMultiCameraSaveRaw)
        org.junit.Assert.assertNotNull(binding.cardStartupCamera)
        org.junit.Assert.assertNotNull(binding.cardStartupPlayground)
        org.junit.Assert.assertNotNull(binding.tileSaveFormat)
        org.junit.Assert.assertNotNull(binding.cbSaveJpg)
        org.junit.Assert.assertNotNull(binding.cbSaveRaw)
        org.junit.Assert.assertNotNull(binding.switchMotionPhoto)
        org.junit.Assert.assertNotNull(binding.switchSaveLocation)
        org.junit.Assert.assertNotNull(binding.btnMenuDefaultLens)
        org.junit.Assert.assertNotNull(binding.btnMenuDefaultFocal1x)
        org.junit.Assert.assertNotNull(binding.switchHalfFrameMode)
        org.junit.Assert.assertNotNull(binding.layoutHalfFrameOptions)
        org.junit.Assert.assertNotNull(binding.switchHalfFrameDateStamp)
        org.junit.Assert.assertNotNull(binding.switchHalfFrameLightLeak)
        org.junit.Assert.assertNotNull(binding.switchHalfFrameDownsample)
        org.junit.Assert.assertNotNull(binding.cbHfSaveRaw)
        org.junit.Assert.assertNotNull(binding.switchMirrorFront)

        // Section 2: Color Science & Recipes
        org.junit.Assert.assertNotNull(binding.btnMenuColorLook)
        org.junit.Assert.assertNotNull(binding.btnManageLuts)
        org.junit.Assert.assertNotNull(binding.switchLivePreview)

        // Embedded Collapsible Drawers across the 6 Modules
        assertNotNull(binding.headerViewfinderToggle)
        assertNotNull(binding.ivViewfinderArrow)
        assertNotNull(binding.containerViewfinderContent)
        assertNotNull(binding.headerComputeToggle)
        assertNotNull(binding.ivComputeArrow)
        assertNotNull(binding.containerComputeContent)
        assertNotNull(binding.headerVideoToggle)
        assertNotNull(binding.ivVideoArrow)
        assertNotNull(binding.containerVideoContent)
        assertNotNull(binding.headerOutputStorageToggle)
        assertNotNull(binding.ivOutputStorageArrow)
        assertNotNull(binding.containerOutputStorageContent)
        assertNotNull(binding.rowDngEncoding)

        // Sub-Matrix A: HDR+ & Compute Pipeline
        org.junit.Assert.assertNotNull(binding.btnMenuHdrFusionMode)
        org.junit.Assert.assertNotNull(binding.btnMenuHdrBurstMode)
        org.junit.Assert.assertNotNull(binding.btnMenuUnderexposureMode)
        org.junit.Assert.assertNotNull(binding.switchHdrPlusOis)
        org.junit.Assert.assertNotNull(binding.btnMenuAntibanding)
        org.junit.Assert.assertNotNull(binding.btnMenuBurstProcessingStrategy)
        org.junit.Assert.assertNotNull(binding.btnMenuShutterLongPress)

        // Sub-Matrix B: RAW Video & Multi-Camera
        org.junit.Assert.assertNotNull(binding.btnMenuRawVideo)
        org.junit.Assert.assertNotNull(binding.btnMenuMultiCameraDualPair)
        org.junit.Assert.assertNotNull(binding.tvMultiCameraStatus)
        org.junit.Assert.assertNotNull(binding.switchMultiCameraMode)
        org.junit.Assert.assertNotNull(binding.btnMenuMultiCameraCount)
        org.junit.Assert.assertNotNull(binding.switchMultiCameraForceEnable)
        org.junit.Assert.assertNotNull(binding.cbMultiCameraSaveRaw)

        // Sub-Matrix C: DNG Format & Storage
        org.junit.Assert.assertNotNull(binding.btnMenuDngCompression)
        org.junit.Assert.assertNotNull(binding.btnMenuDngFormat)
        org.junit.Assert.assertNotNull(binding.layoutJpgStorage)
        org.junit.Assert.assertNotNull(binding.layoutRawStorage)

        // Sub-Matrix D: Advanced UI Customization
        org.junit.Assert.assertNotNull(binding.toggleUiTiers)
        org.junit.Assert.assertNotNull(binding.btnTierPs)
        org.junit.Assert.assertNotNull(binding.btnTierFilm)
        org.junit.Assert.assertNotNull(binding.btnTierPro)
        org.junit.Assert.assertNotNull(binding.btnTierCustom)
        org.junit.Assert.assertNotNull(binding.btnOpenDeckCustomizer)
        org.junit.Assert.assertNotNull(binding.btnReplayOnboarding)
        org.junit.Assert.assertNotNull(binding.switchUseInternalViewer)
        org.junit.Assert.assertNotNull(binding.btnMenuExternalViewer)

        // Section 4: System & About
        org.junit.Assert.assertNotNull(binding.btnClearCache)
        org.junit.Assert.assertNotNull(binding.cardAbout)

        // Section 5: Experimental Lab
        org.junit.Assert.assertNotNull(binding.sectionDebug)
        org.junit.Assert.assertNotNull(binding.switchForce60fps)
        org.junit.Assert.assertNotNull(binding.switchZsl)
        org.junit.Assert.assertNotNull(binding.cardZslStatus)
        org.junit.Assert.assertNotNull(binding.tvZslStatus)
        org.junit.Assert.assertNotNull(binding.tvZslDebug)
        org.junit.Assert.assertNotNull(binding.switchZslAdaptive)
        org.junit.Assert.assertNotNull(binding.switchZslLazyRing)
        org.junit.Assert.assertNotNull(binding.tvDebugStats)
        org.junit.Assert.assertNotNull(binding.btnCopyDebugLogs)
        org.junit.Assert.assertNotNull(binding.btnClearDebugLogs)
        org.junit.Assert.assertNotNull(binding.btnCloseExperimental)
    }

    @Test
    fun testUnderexposureFormatting() {
        fun formatUnderexposure(saved: String): String = when {
            saved.endsWith("EV") -> saved
            saved == "Off" || saved.startsWith("Off") -> saved
            saved.startsWith("Dynamic") -> "Dynamic"
            else -> "$saved EV"
        }

        assertEquals("-1 EV", formatUnderexposure("-1 EV"))
        assertEquals("-2 EV", formatUnderexposure("-2 EV"))
        assertEquals("Off", formatUnderexposure("Off"))
        assertEquals("Dynamic", formatUnderexposure("Dynamic"))
        assertEquals("Dynamic", formatUnderexposure("Dynamic (Experimental)"))
        assertEquals("-0.5 EV", formatUnderexposure("-0.5"))
    }

    @Test
    fun testCameraUiTierCustomCycleAndParsing() {
        assertEquals(top.maary.darkbag.viewmodel.CameraUiTier.FILM, top.maary.darkbag.viewmodel.CameraUiTier.POINT_AND_SHOOT.next())
        assertEquals(top.maary.darkbag.viewmodel.CameraUiTier.PRO, top.maary.darkbag.viewmodel.CameraUiTier.FILM.next())
        assertEquals(top.maary.darkbag.viewmodel.CameraUiTier.CUSTOM, top.maary.darkbag.viewmodel.CameraUiTier.PRO.next())
        assertEquals(top.maary.darkbag.viewmodel.CameraUiTier.POINT_AND_SHOOT, top.maary.darkbag.viewmodel.CameraUiTier.CUSTOM.next())

        assertEquals(top.maary.darkbag.viewmodel.CameraUiTier.CUSTOM, top.maary.darkbag.viewmodel.CameraUiTier.fromKey("CUSTOM"))
        assertEquals(top.maary.darkbag.viewmodel.CameraUiTier.CUSTOM, top.maary.darkbag.viewmodel.CameraUiTier.fromKey("custom"))
    }

    @Test
    fun testSheetViewfinderCustomizerBindingParity() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val themedContext = android.view.ContextThemeWrapper(context, R.style.AppTheme)
        val inflater = LayoutInflater.from(themedContext)
        val binding = top.maary.darkbag.databinding.SheetViewfinderCustomizerBinding.inflate(inflater)
        val deckBinding = top.maary.darkbag.databinding.CameraUiContainerBinding.inflate(inflater, binding.previewDeckHost)

        // Preview stage & authentic CameraUiContainerBinding host
        assertNotNull(binding.cardViewfinderPreview)
        assertNotNull(binding.previewViewfinderStage)
        assertNotNull(binding.previewFocusPeakingBadge)
        assertNotNull(binding.previewDeckHost)

        // Authentic CameraUiContainerBinding components inside previewDeckHost
        assertNotNull(deckBinding.bottomIslandCard)
        assertNotNull(deckBinding.bentoDeckView)
        assertNotNull(deckBinding.bentoProModule)
        assertNotNull(deckBinding.bentoFilmRow)
        assertNotNull(deckBinding.cameraLookSwatch)
        assertNotNull(deckBinding.lutSwitcherButton)
        assertNotNull(deckBinding.hdrPlusPill)
        assertNotNull(deckBinding.flashButton)
        assertNotNull(deckBinding.motionPhotoButton)
        assertNotNull(deckBinding.lensControlRow)
        assertNotNull(deckBinding.modeSwitchButton)
        assertNotNull(deckBinding.lensControlsCard)
        assertNotNull(deckBinding.cameraSwitchButtonAlt)
        assertNotNull(deckBinding.bentoShutterRow)
        assertNotNull(deckBinding.photoViewCard)
        assertNotNull(deckBinding.cameraCaptureButton)
        assertNotNull(deckBinding.btnBentoTier)
        assertNotNull(deckBinding.btnBentoPlayground)
        assertNotNull(deckBinding.settingsButton)

        // Verify bindAuthenticPreview populates lens buttons and binds state cleanly
        val prefs = DarkbagPreferences()
        val spec = top.maary.darkbag.ui.CameraBentoDeckView.resolveVisibilitySpec(prefs, top.maary.darkbag.viewmodel.CameraUiTier.PRO)
        top.maary.darkbag.ui.CameraBentoDeckView.bindAuthenticPreview(deckBinding, themedContext, prefs, spec)
        val nonOverflowLensCount = (0 until deckBinding.lensControlsContainer.childCount).count {
            deckBinding.lensControlsContainer.getChildAt(it).tag != com.google.android.material.button.MaterialButtonGroup.OVERFLOW_BUTTON_TAG
        }
        assertEquals(5, nonOverflowLensCount)
        assertEquals(android.view.View.VISIBLE, deckBinding.bentoProModule?.visibility)
        assertEquals(android.view.View.VISIBLE, deckBinding.bentoFilmRow?.visibility)
        assertEquals(android.view.View.VISIBLE, deckBinding.lensControlRow.visibility)

        // Template buttons
        assertNotNull(binding.btnTemplatePs)
        assertNotNull(binding.btnTemplateFilm)
        assertNotNull(binding.btnTemplatePro)

        // Switch controls
        assertNotNull(binding.switchLensControls)
        assertNotNull(binding.switchCameraSwitch)
        assertNotNull(binding.switchSettingsButton)
        assertNotNull(binding.switchLutSwitcher)
        assertNotNull(binding.switchHdrPlus)
        assertNotNull(binding.switchUnderexposure)
        assertNotNull(binding.switchModeSwitch)
        assertNotNull(binding.switchManualControls)
        assertNotNull(binding.switchFocusPeaking)
    }

    @Test
    fun testDeckVisibilitySpecTierParity() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val themedContext = android.view.ContextThemeWrapper(context, R.style.AppTheme)
        val prefs = DarkbagPreferences()

        // 1. POINT_AND_SHOOT preset
        val psSpec = top.maary.darkbag.ui.CameraBentoDeckView.resolveVisibilitySpec(prefs, top.maary.darkbag.viewmodel.CameraUiTier.POINT_AND_SHOOT)
        assertFalse(psSpec.showProModule)
        assertFalse(psSpec.showFilmRow)
        assertFalse(psSpec.showLogAndLut)
        assertFalse(psSpec.showHdrPlusPill)
        assertTrue(psSpec.showLensRow)
        assertTrue(psSpec.showModeSwitch)
        assertTrue(psSpec.showSettingsButton)

        // 2. FILM preset
        val filmSpec = top.maary.darkbag.ui.CameraBentoDeckView.resolveVisibilitySpec(prefs, top.maary.darkbag.viewmodel.CameraUiTier.FILM)
        assertFalse(filmSpec.showProModule)
        assertTrue(filmSpec.showFilmRow)
        assertTrue(filmSpec.showLogAndLut)
        assertTrue(filmSpec.showHdrPlusPill)
        assertTrue(filmSpec.showLensRow)

        // 3. PRO preset
        val proSpec = top.maary.darkbag.ui.CameraBentoDeckView.resolveVisibilitySpec(prefs, top.maary.darkbag.viewmodel.CameraUiTier.PRO)
        assertTrue(proSpec.showProModule)
        assertTrue(proSpec.showFilmRow)
        assertTrue(proSpec.enableFocusPeaking)

        // 4. CUSTOM respects granular prefs and collapses Row B when all 4 Row B switches are off
        val collapsedPrefs = DarkbagPreferences(
            enableManualControls = false,
            showLutSwitcher = false,
            showHdrPlusSwitch = false,
            showHdrUnderexposureButton = false,
            showMotionPhotoButton = false,
            showSettingsButton = false
        )

        val customCollapsedSpec = top.maary.darkbag.ui.CameraBentoDeckView.resolveVisibilitySpec(collapsedPrefs, top.maary.darkbag.viewmodel.CameraUiTier.CUSTOM)
        assertFalse(customCollapsedSpec.showFilmRow)

        // 5. CUSTOM keeps Row B visible when HDR+ is on, and dynamically expands fixed pills when Log/LUT is off
        val customPrefs = DarkbagPreferences(
            enableManualControls = true,
            showLutSwitcher = false,
            showHdrPlusSwitch = true,
            showLensControls = false,
            showModeSwitchButton = true,
            showCameraSwitchButton = true
        )

        val customSpec = top.maary.darkbag.ui.CameraBentoDeckView.resolveVisibilitySpec(customPrefs, top.maary.darkbag.viewmodel.CameraUiTier.CUSTOM)
        assertTrue(customSpec.showProModule)
        assertFalse(customSpec.showLogAndLut)
        assertTrue(customSpec.showHdrPlusPill)
        assertTrue(customSpec.showFilmRow)

        val inflater = LayoutInflater.from(themedContext)
        val host = androidx.constraintlayout.widget.ConstraintLayout(themedContext)
        val deckBinding = top.maary.darkbag.databinding.CameraUiContainerBinding.inflate(inflater, host)
        top.maary.darkbag.ui.CameraBentoDeckView.bindAuthenticPreview(deckBinding, themedContext, customPrefs, customSpec)

        val hdrLp = deckBinding.hdrPlusPill.layoutParams as android.widget.LinearLayout.LayoutParams
        assertEquals(0, hdrLp.width)
        assertEquals(1f, hdrLp.weight, 0.001f)

        val modeLp = deckBinding.modeSwitchButton.layoutParams as android.widget.LinearLayout.LayoutParams
        assertEquals(0, modeLp.width)
        assertEquals(1f, modeLp.weight, 0.001f)
    }

    @Test
    fun testBentoSettingsHeadersAndTelemetryLocalization() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // 1. Verify English header and telemetry strings exist and do not contain bilingual duplication
        val enHdrTitle = context.getString(R.string.settings_adv_hdr_title)
        assertEquals("Compute & Merge", enHdrTitle)

        val enVideoTitle = context.getString(R.string.settings_adv_video_title)
        assertEquals("Video & Encoding", enVideoTitle)

        val enMulticamTitle = context.getString(R.string.settings_adv_multicam_title)
        assertEquals("Multi-Camera", enMulticamTitle)

        val enStorageTitle = context.getString(R.string.settings_adv_storage_title)
        assertEquals("RAW & Storage", enStorageTitle)

        val enHdrFusionLabel = context.getString(R.string.pref_hdr_fusion_label)
        assertEquals("HDR+ MERGE", enHdrFusionLabel)

        val enBurstFramesLabel = context.getString(R.string.pref_burst_frames_label)
        assertEquals("BURST FRAMES", enBurstFramesLabel)

        // 2. Multi-camera count & dual pair preferences localized display names
        val autoCountName = top.maary.darkbag.utils.MultiCameraCountPreference.AUTO_MAX.getDisplayName(context)
        assertEquals("Auto (Max Available)", autoCountName)

        val dualPairName = top.maary.darkbag.utils.DualLensPairPreference.WIDE_ULTRAWIDE.getDisplayName(context)
        assertEquals("Ultra-Wide + Wide", dualPairName)

        // 3. Compact tier label formatter
        val tierText = top.maary.darkbag.ui.CameraBentoDeckView.formatCompactTierLabel(
            context = context,
            title = context.getString(R.string.settings_tier_ps_tag),
            subtitle = context.getString(R.string.settings_tier_ps_sub),
            isActive = true
        )
        assertEquals("P&S\nAuto", tierText.toString())

        // 4. Default startup entry titles use clean labels without emojis
        val enCameraStartup = context.getString(R.string.settings_startup_camera_title)
        assertEquals("Camera", enCameraStartup)

        val enPlaygroundStartup = context.getString(R.string.settings_startup_playground_title)
        assertEquals("Playground", enPlaygroundStartup)
    }

    @Test
    fun testChineseLocaleStringsCleanAndNoParentheses() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val config = android.content.res.Configuration(context.resources.configuration)
        config.setLocale(java.util.Locale.SIMPLIFIED_CHINESE)
        val zhContext = context.createConfigurationContext(config)

        val zhHdrTitle = zhContext.getString(R.string.settings_adv_hdr_title)
        assertEquals("HDR+ 计算摄影与合成", zhHdrTitle)
        assertFalse(zhHdrTitle.contains("COMPUTE", ignoreCase = true))

        val zhRelay = zhContext.getString(R.string.multi_camera_hw_relay)
        assertEquals("极速接力快拍模式", zhRelay)
        assertFalse(zhRelay.contains("("))
        assertFalse(zhRelay.contains(")"))

        val zhNative = zhContext.getString(R.string.multi_camera_hw_native)
        assertEquals("硬件原生逻辑多摄", zhNative)
        assertFalse(zhNative.contains("("))

        val zhConcurrent = zhContext.getString(R.string.multi_camera_hw_concurrent)
        assertEquals("独立多摄并发模式", zhConcurrent)
        assertFalse(zhConcurrent.contains("("))

        val zhMotionPhoto = zhContext.getString(R.string.motion_photo_title)
        assertEquals("实况照片", zhMotionPhoto)
        assertFalse(zhMotionPhoto.contains("("))

        val zhBurstFramesLabel = zhContext.getString(R.string.pref_burst_frames_label)
        assertEquals("连拍帧数", zhBurstFramesLabel)

        val zhTierText = top.maary.darkbag.ui.CameraBentoDeckView.formatCompactTierLabel(
            context = zhContext,
            title = zhContext.getString(R.string.settings_tier_ps_tag),
            subtitle = zhContext.getString(R.string.settings_tier_ps_sub),
            isActive = false
        )
        assertEquals("P&S\n极简", zhTierText.toString())

        // Additional checks for eliminated parentheses
        val zhHalfDownsample = zhContext.getString(R.string.half_frame_downsample_title)
        assertEquals("省流经济模式", zhHalfDownsample)
        assertFalse(zhHalfDownsample.contains("("))

        val zhMultiCamSaveRaw = zhContext.getString(R.string.multi_camera_save_raw)
        assertEquals("为所有物理机位保存独立 RAW", zhMultiCamSaveRaw)
        assertFalse(zhMultiCamSaveRaw.contains("("))

        val zhColorPreset = zhContext.getString(R.string.export_hub_section_color_preset)
        assertEquals("调色预设", zhColorPreset)
        assertFalse(zhColorPreset.contains("("))

        val zhVideoDelivery = zhContext.getString(R.string.export_hub_section_video_delivery)
        assertEquals("视频导出", zhVideoDelivery)
        assertFalse(zhVideoDelivery.contains("("))

        val zhResolution = zhContext.getString(R.string.export_hub_resolution_title)
        assertEquals("导出分辨率", zhResolution)
        assertFalse(zhResolution.contains("("))

        val zhBayerRaw = zhContext.getString(R.string.raw_output_type_bayer)
        assertEquals("Bayer CFA RAW (~12MB)", zhBayerRaw)
        assertFalse(zhBayerRaw.contains("默认"))

        val enBayerRaw = context.getString(R.string.raw_output_type_bayer)
        assertEquals("Bayer CFA RAW (~12MB)", enBayerRaw)
        assertFalse(enBayerRaw.contains("Default"))

        val zhCameraStartup = zhContext.getString(R.string.settings_startup_camera_title)
        assertEquals("相机", zhCameraStartup)

        val zhPlaygroundStartup = zhContext.getString(R.string.settings_startup_playground_title)
        assertEquals("暗房", zhPlaygroundStartup)
    }

    @Test
    fun testMotionPhotoAudioSwitchAndPreference() {
        assertEquals("motion_photo_audio_enabled", PreferenceKeys.KEY_MOTION_PHOTO_AUDIO)

        val context = ApplicationProvider.getApplicationContext<Context>()
        SettingsRepository.resetForTest(context)
        val themedContext = android.view.ContextThemeWrapper(context, R.style.AppTheme)
        val inflater = LayoutInflater.from(themedContext)
        val binding = top.maary.darkbag.databinding.FragmentSettingsBinding.inflate(inflater)

        assertNotNull(binding.switchMotionPhoto)
        assertNotNull(binding.switchMotionPhotoAudio)
        assertEquals("AUDIO", binding.switchMotionPhotoAudio.badgeText)

        val repo = SettingsRepository.getInstance(context).apply { awaitHydratedBlocking() }
        repo.setMotionPhotoAudioEnabled(true)
        assertTrue(repo.current().motionPhotoAudioEnabled)

        repo.setMotionPhotoAudioEnabled(false)
        assertFalse(repo.current().motionPhotoAudioEnabled)
    }

    @Test
    fun testSettingsFragmentLifecycleAttachmentAndViewModelResolution() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        SettingsRepository.resetForTest(appContext)
        val repo = SettingsRepository.getInstance(appContext).apply { awaitHydratedBlocking() }
        repo.setFlashEnabled(true)
        repo.setRawOutputFormatIndex(1)
        repo.setHdrBurstCount(6)
        repo.setDefaultFocal1x("28mm")

        val activity = org.robolectric.Robolectric.buildActivity(androidx.fragment.app.FragmentActivity::class.java).setup().get()
        activity.setTheme(top.maary.darkbag.R.style.AppTheme)
        val fragment = SettingsFragment()
        activity.supportFragmentManager.beginTransaction()
            .add(fragment, "settings_test")
            .commitNow()

        assertNotNull(fragment.view)
    }

    @Test
    fun testSettingsBentoDelegateUsesBorderlessPorcelainRestingTilesAndPreservesSabreLab() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val themedContext = android.view.ContextThemeWrapper(context, R.style.AppTheme)
        val binding = top.maary.darkbag.databinding.FragmentSettingsBinding.inflate(LayoutInflater.from(themedContext))
        val cameraRepo = top.maary.darkbag.utils.CameraRepository(themedContext)
        val delegate = top.maary.darkbag.fragments.settings.SettingsBentoDelegate(themedContext, cameraRepo)
        val colorPrimary = com.google.android.material.color.MaterialColors.getColor(
            binding.root, android.R.attr.colorPrimary, 0
        )
        val colorSecondary = com.google.android.material.color.MaterialColors.getColor(
            binding.root, com.google.android.material.R.attr.colorSecondary, 0
        )
        val colorSurface = com.google.android.material.color.MaterialColors.getColor(
            binding.root, com.google.android.material.R.attr.colorSurface, 0
        )

        delegate.updateSaveFormatCardStyling(binding, isJpg = true, isRaw = false)
        assertTrue(binding.tileFormatJpg.isSelected)
        assertEquals(0, binding.tileFormatJpg.strokeWidth)
        assertEquals(colorSecondary, binding.tileFormatJpg.cardBackgroundColor.defaultColor)
        assertFalse(binding.tileFormatRaw.isSelected)
        assertEquals(0, binding.tileFormatRaw.strokeWidth)
        assertEquals(colorSurface, binding.tileFormatRaw.cardBackgroundColor.defaultColor)

        delegate.updateStartupCards(binding, PreferenceKeys.STARTUP_CAMERA, enableCamera = true, enablePlayground = true)
        assertTrue(binding.cardStartupCamera.isSelected)
        assertEquals(0, binding.cardStartupCamera.strokeWidth)
        assertEquals(colorPrimary, binding.cardStartupCamera.cardBackgroundColor.defaultColor)
        assertFalse(binding.cardStartupPlayground.isSelected)
        assertEquals(0, binding.cardStartupPlayground.strokeWidth)
        assertEquals(colorSurface, binding.cardStartupPlayground.cardBackgroundColor.defaultColor)

        delegate.styleTierButton(binding.btnTierPs, "P&S", "Auto", isActive = false)
        assertFalse(binding.btnTierPs.isSelected)
        assertEquals(0, binding.btnTierPs.strokeWidth)
        assertEquals(colorSurface, binding.btnTierPs.backgroundTintList?.defaultColor)

        // Sabre Lab tray from feat/exp-sabre-tuning remains intact
        assertNotNull(binding.cardTrayExpSabre)
        assertNotNull(binding.switchExpSabreTuning)
        assertNotNull(binding.btnMenuColorLook)
        assertNotNull(binding.btnManageLuts)
    }

    @Test
    fun testSettingsBentoDelegateBindsOpticalValueTiles() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val themedContext = android.view.ContextThemeWrapper(context, R.style.AppTheme)
        val binding = top.maary.darkbag.databinding.FragmentSettingsBinding.inflate(LayoutInflater.from(themedContext))
        val cameraRepo = top.maary.darkbag.utils.CameraRepository(themedContext)
        val delegate = top.maary.darkbag.fragments.settings.SettingsBentoDelegate(themedContext, cameraRepo)
        val prefs = top.maary.darkbag.repository.DarkbagPreferences(hdrBurstCount = 7)

        delegate.renderPreferences(binding, prefs)

        assertTrue(binding.btnMenuDefaultLens.isSelected)
        assertFalse(binding.btnMenuDefaultFocal1x.isSelected)
        assertTrue(binding.btnMenuHdrBurstMode.text.toString().contains("7"))
        assertTrue(binding.btnMenuDefaultLens.contentDescription.toString().isNotBlank())
    }

    @Test
    fun testSettingsExpressiveDashboardComponentsAndCompactToggleMatrix() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val themedContext = android.view.ContextThemeWrapper(context, R.style.AppTheme)
        val binding = top.maary.darkbag.databinding.FragmentSettingsBinding.inflate(LayoutInflater.from(themedContext))
        val cameraRepo = top.maary.darkbag.utils.CameraRepository(themedContext)
        val delegate = top.maary.darkbag.fragments.settings.SettingsBentoDelegate(themedContext, cameraRepo)
        val prefs = top.maary.darkbag.repository.DarkbagPreferences(
            halfFrameMode = true,
            halfFrameDateStamp = true,
            halfFrameLightLeak = true
        )
        delegate.renderPreferences(binding, prefs)

        // 7a: Mini-deck tier buttons draw cleanly
        val tierBmp = android.graphics.Bitmap.createBitmap(180, 180, android.graphics.Bitmap.Config.ARGB_8888)
        val tierCanvas = android.graphics.Canvas(tierBmp)
        listOf(binding.btnTierPs, binding.btnTierFilm, binding.btnTierPro, binding.btnTierCustom).forEach { btn ->
            btn.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(180, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(180, android.view.View.MeasureSpec.EXACTLY)
            )
            btn.layout(0, 0, 180, 180)
            btn.draw(tierCanvas)
        }
        tierBmp.recycle()

        // 7c: Visual Color/LUT/Presets dashboard types
        assertEquals("Everyday", binding.btnMenuColorLook.text.toString())
        assertTrue(binding.btnManageLuts.contentDescription.toString().isNotBlank())
        assertTrue(binding.btnManageScenePresets.text.toString().isNotBlank())

        // 7d: Motion Photo morphs cleanly between horizontal (OFF) and 2-col compact (ON), title above badge
        val density = themedContext.resources.displayMetrics.density
        assertFalse(binding.switchMotionPhoto.isCompactTile)
        assertTrue(binding.switchMotionPhotoAudio.isCompactTile)
        assertEquals("AUDIO", binding.switchMotionPhotoAudio.badgeText)

        delegate.renderPreferences(binding, prefs.copy(motionPhotoEnabled = true))
        assertTrue(binding.switchMotionPhoto.isCompactTile)
        val compactRoot = binding.switchMotionPhoto.getChildAt(0) as android.widget.LinearLayout
        assertEquals(binding.switchMotionPhoto.titleViewInternal, compactRoot.getChildAt(0))
        binding.switchMotionPhoto.isChecked = false
        assertEquals(14f * density, binding.switchMotionPhoto.radius, 0.5f)
        binding.switchMotionPhoto.isChecked = true
        assertEquals(20f * density, binding.switchMotionPhoto.radius, 0.5f)

        // 7e: Half-Frame inner checked tile uses porcelain colorSurface (distinct from yellow tertiaryContainer tray)
        val colorSurface = com.google.android.material.color.MaterialColors.getColor(
            binding.root, com.google.android.material.R.attr.colorSurface, 0
        )
        assertTrue(binding.switchHalfFrameDateStamp.isOnColoredTray)
        assertEquals(colorSurface, binding.switchHalfFrameDateStamp.cardBackgroundColor.defaultColor)

        // 7f: Cache visual bar & clearing indicator present
        assertNotNull(binding.cacheUsageBar)
        assertNotNull(binding.cacheClearingIndicator)
    }
}

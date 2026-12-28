package top.maary.darkbag.fragments.onboarding

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.R
import top.maary.darkbag.databinding.FragmentPermissionsBinding
import top.maary.darkbag.models.ColorLook
import top.maary.darkbag.models.FilmStock
import top.maary.darkbag.models.toColorLook
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.repository.SettingsRepository
import top.maary.darkbag.ui.CameraBentoDeckView
import top.maary.darkbag.viewmodel.CameraUiTier

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class OnboardingStepBinderTest {

    private lateinit var themedContext: Context
    private lateinit var binding: FragmentPermissionsBinding
    private lateinit var repo: SettingsRepository
    private var finishedOnboarding = false
    private var colorLookSheetOpenCount = 0
    private var lutImportFlowCount = 0
    private var locationPermissionRequestCount = 0
    private var jpgPickerLaunchCount = 0
    private var rawPickerLaunchCount = 0
    private var customizerOpenCount = 0

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        SettingsRepository.resetForTest(app)
        repo = SettingsRepository.getInstance(app).apply { awaitHydratedBlocking() }
        themedContext = android.view.ContextThemeWrapper(app, R.style.AppTheme)
        binding = FragmentPermissionsBinding.inflate(LayoutInflater.from(themedContext))
        finishedOnboarding = false
        colorLookSheetOpenCount = 0
        lutImportFlowCount = 0
        locationPermissionRequestCount = 0
        jpgPickerLaunchCount = 0
        rawPickerLaunchCount = 0
        customizerOpenCount = 0
    }

    private fun createBinder(): OnboardingStepBinder {
        return OnboardingStepBinder(
            binding = binding,
            settingsRepository = repo,
            callbacks = object : OnboardingStepBinder.Callbacks {
                override fun requestCameraPermission() {}
                override fun requestNotificationPermission() {}
                override fun requestAudioPermission() {}
                override fun requestLocationPermissions(permissions: Array<String>) {
                    locationPermissionRequestCount++
                }
                override fun requestBatchStartupPermissions(permissions: Array<String>) {}
                override fun openColorLookSheet(onUpdated: () -> Unit) {
                    colorLookSheetOpenCount++
                    onUpdated()
                }
                override fun launchLutImportFlow() {
                    lutImportFlowCount++
                }
                override fun launchJpgStoragePicker() {
                    jpgPickerLaunchCount++
                }
                override fun launchRawStoragePicker() {
                    rawPickerLaunchCount++
                }
                override fun openDeckCustomizer(onUpdated: () -> Unit) {
                    customizerOpenCount++
                    onUpdated()
                }
                override fun onFinishOnboarding() {
                    finishedOnboarding = true
                }
            }
        )
    }

    @Test
    fun stepNavigationUpdatesVisibilityBackButtonAndCompletion() {
        val binder = createBinder()
        binder.setupAllSteps()
        binder.goToStep(1)

        assertEquals(1, binder.currentStep)
        assertEquals(View.VISIBLE, binding.containerStep1.visibility)
        assertEquals(View.GONE, binding.containerStep2.visibility)
        assertEquals(View.INVISIBLE, binding.btnHeaderBack.visibility)

        binder.goToStep(2)
        assertEquals(2, binder.currentStep)
        assertEquals(View.GONE, binding.containerStep1.visibility)
        assertEquals(View.VISIBLE, binding.containerStep2.visibility)
        assertEquals(View.VISIBLE, binding.btnHeaderBack.visibility)

        binding.btnHeaderBack.performClick()
        assertEquals(1, binder.currentStep)

        binder.goToStep(4)
        binding.btnPrimaryCta.performClick()
        assertTrue(finishedOnboarding)
    }

    @Test
    fun startupOpticsTierAndShutterHoldActionsUpdateRepository() {
        val binder = createBinder()
        binder.setupAllSteps()
        binder.goToStep(1)

        binding.cardStartupPlayground.performClick()
        assertEquals(PreferenceKeys.STARTUP_PLAYGROUND, repo.current().defaultStartupPage)

        binding.tileFocal28.performClick()
        assertEquals("28mm", repo.current().defaultFocal1xName)

        binding.btnOnboardingLookFilm.performClick()
        assertTrue(repo.current().toColorLook() is ColorLook.ModernFilm)
        assertEquals(FilmStock.STANDARD, (repo.current().toColorLook() as ColorLook.ModernFilm).recipe.stock)

        binding.btnOnboardingColorLook.performClick()
        assertEquals(1, colorLookSheetOpenCount)

        binding.btnImportLut.performClick()
        assertEquals(1, lutImportFlowCount)

        binding.tileTierPro.performClick()
        val proSpec = CameraBentoDeckView.resolveVisibilitySpec(repo.current(), CameraUiTier.PRO)
        assertEquals("PRO", repo.current().uiTier)
        assertEquals(proSpec.showProModule, repo.current().enableManualControls)
        assertEquals(proSpec.enableFocusPeaking, repo.current().expFocusPeaking)
        assertEquals(proSpec.showModeSwitch, repo.current().showModeSwitchButton)

        binding.tileTierPs.performClick()
        val psSpec = CameraBentoDeckView.resolveVisibilitySpec(repo.current(), CameraUiTier.POINT_AND_SHOOT)
        assertEquals("PS", repo.current().uiTier)
        assertEquals(psSpec.showProModule, repo.current().enableManualControls)
        assertEquals(psSpec.showLogAndLut, repo.current().showLutSwitcher)
        assertEquals(psSpec.showHdrPlusPill, repo.current().showHdrPlusSwitch)
        assertEquals(psSpec.showUnderexposure, repo.current().showHdrUnderexposureButton)
        assertEquals(psSpec.showModeSwitch, repo.current().showModeSwitchButton)

        binding.tileShutterHoldAction.performClick()
        assertEquals(PreferenceKeys.SHUTTER_LONG_PRESS_RAW_VIDEO, repo.current().shutterLongPressAction)
    }

    @Test
    fun hydrationAndRefreshPreservePersistedProTierAndSaveRawFalseWithoutSpuriousWrites() = runBlocking {
        repo.edit {
            this[PreferenceKeys.UI_TIER] = "PRO"
            this[PreferenceKeys.MANUAL_CONTROLS] = true
            this[PreferenceKeys.EXP_FOCUS_PEAKING] = true
            this[PreferenceKeys.SAVE_JPG] = true
            this[PreferenceKeys.SAVE_RAW] = false
            this[PreferenceKeys.MOTION_PHOTO] = true
            this[PreferenceKeys.ENABLE_LUT_PREVIEW] = false
            this[PreferenceKeys.SAVE_LOCATION] = true
        }
        repo.awaitPersisted()

        var writeEmissions = 0
        val collectJob = launch(Dispatchers.Unconfined) {
            repo.preferences.drop(1).collect {
                writeEmissions++
            }
        }

        val binder = createBinder()
        binder.setupAllSteps()
        binder.refreshStepsAfterHydration()
        binder.setSaveLocationChecked(true)
        binder.setSaveLocationChecked(false)
        repo.awaitPersisted()

        assertEquals("PRO", binder.selectedUiTier)
        assertEquals("PRO", repo.current().uiTier)
        assertTrue(repo.current().enableManualControls)
        assertTrue(repo.current().expFocusPeaking)
        assertTrue(repo.current().saveJpg)
        assertFalse(repo.current().saveRaw)
        assertTrue(binding.cbSaveJpg.isChecked)
        assertFalse(binding.cbSaveRaw.isChecked)
        assertTrue(binding.switchMotionPhoto.isChecked)
        assertFalse(binding.switchLivePreview.isChecked)
        assertEquals(0, locationPermissionRequestCount)
        assertEquals(0, writeEmissions)

        collectJob.cancel()
    }

    @Test
    fun disablingCameraSwitchLinksPermissionsAndSkipsStorageAndViewfinderSteps() {
        val binder = createBinder()
        binder.setupAllSteps()
        binder.goToStep(1)

        assertEquals(listOf(1, 2, 3, 4), binder.getActiveSteps())
        assertEquals(View.VISIBLE, binding.tilePermCamera.visibility)
        assertEquals(View.VISIBLE, binding.tilePermAudio.visibility)
        assertEquals(View.GONE, binding.cardPermPlaygroundOnlyHint.visibility)
        assertEquals(View.VISIBLE, binding.cardTrayLivePreview.visibility)

        // Turn off Camera module -> switches startup to Playground, hides camera/audio perms, 2-step flow [1, 3]
        binding.switchEnableCamera.isChecked = false
        assertFalse(repo.current().enableCamera)
        assertEquals(PreferenceKeys.STARTUP_PLAYGROUND, repo.current().defaultStartupPage)
        assertFalse(binding.switchEnablePlayground.isEnabled)
        assertEquals(View.GONE, binding.tilePermCamera.visibility)
        assertEquals(View.GONE, binding.tilePermAudio.visibility)
        assertEquals(View.VISIBLE, binding.cardPermPlaygroundOnlyHint.visibility)
        assertEquals(View.GONE, binding.cardTrayLivePreview.visibility)
        assertEquals(listOf(1, 3), binder.getActiveSteps())
        assertEquals(View.GONE, binding.progStep3.visibility)
        assertEquals(View.GONE, binding.progStep4.visibility)

        binder.goToNextStep()
        assertEquals(3, binder.currentStep)
        assertEquals(View.VISIBLE, binding.containerStep3.visibility)

        binder.goToNextStep()
        assertTrue(finishedOnboarding)
    }

    @Test
    fun step2FreshInstallMatchesDefaultSaveRawFalseAndPersistsToggle() {
        val binder = createBinder()
        binder.setupAllSteps()
        binder.goToStep(2)

        assertFalse("Fresh install default saveRaw is false", repo.current().saveRaw)
        assertFalse("UI must reflect persisted saveRaw=false instead of fake true", binding.cbSaveRaw.isChecked)
        assertEquals(View.VISIBLE, binding.layoutJpgStorage.visibility)
        assertEquals(View.GONE, binding.layoutRawStorage.visibility)
        assertEquals(themedContext.getString(R.string.pref_storage_default_path), binding.tvJpgPath.text.toString())

        binding.layoutJpgStorage.performClick()
        assertEquals(1, jpgPickerLaunchCount)

        binding.cbSaveRaw.isChecked = true
        assertTrue(repo.current().saveRaw)
        assertEquals(View.VISIBLE, binding.layoutRawStorage.visibility)
        binding.layoutRawStorage.performClick()
        assertEquals(1, rawPickerLaunchCount)

        binding.cbSaveRaw.isChecked = false
        assertFalse(repo.current().saveRaw)
        assertEquals(View.GONE, binding.layoutRawStorage.visibility)
    }

    @Test
    fun step3ColorLookSelectionSyncsStep2JpgLock() {
        val binder = createBinder()
        binder.setupAllSteps()
        binder.goToStep(3)

        // Default is Everyday -> JPG not forced
        assertTrue(repo.current().toColorLook() is ColorLook.Everyday)
        assertEquals(View.VISIBLE, binding.btnImportLut.visibility)

        // Select Film Standard -> requires JPG output
        binding.btnOnboardingLookFilm.performClick()
        assertTrue(repo.current().toColorLook() is ColorLook.ModernFilm)
        assertTrue(repo.current().saveJpg)
        binder.goToStep(2)
        assertTrue(binding.cbSaveJpg.isChecked)
        assertFalse("JPG checkbox must be locked when ColorLook requires JPG", binding.cbSaveJpg.isEnabled)

        // Switch back to Everyday -> JPG unlocked when RAW is enabled
        binder.goToStep(3)
        binding.btnOnboardingLookEveryday.performClick()
        assertTrue(repo.current().toColorLook() is ColorLook.Everyday)
        binder.goToStep(2)
        binding.cbSaveRaw.isChecked = true
        assertTrue(binding.cbSaveJpg.isEnabled)
    }

    @Test
    fun step3RefreshReflectsAllColorLookVariants() {
        val binder = createBinder()
        binder.setupAllSteps()
        binder.goToStep(3)

        // Everyday
        repo.setColorLook(ColorLook.Everyday)
        binder.refreshStep3ColorLook()
        assertTrue(binding.btnOnboardingLookEveryday.isSelected)
        assertFalse(binding.btnOnboardingLookFilm.isSelected)
        assertEquals(View.GONE, binding.layoutPairingResult.visibility)

        // ModernFilm (Standard)
        repo.setColorLook(ColorLook.ModernFilm())
        binder.refreshStep3ColorLook()
        assertFalse(binding.btnOnboardingLookEveryday.isSelected)
        assertTrue(binding.btnOnboardingLookFilm.isSelected)
        assertEquals(View.GONE, binding.layoutPairingResult.visibility)

        // Standard engine look
        repo.setColorLook(ColorLook.Standard(engineMode = 2))
        binder.refreshStep3ColorLook()
        assertFalse(binding.btnOnboardingLookEveryday.isSelected)
        assertFalse(binding.btnOnboardingLookFilm.isSelected)
        assertEquals(ColorLook.Standard.engineDisplayName(2), binding.btnOnboardingColorLook.text.toString())

        // Log-only (no LUT)
        repo.setColorLook(ColorLook.LogLut(logCurve = "F-Log2", lutFileName = null))
        binder.refreshStep3ColorLook()
        assertEquals(View.GONE, binding.layoutPairingResult.visibility)

        // Log + LUT paired
        repo.setColorLook(ColorLook.LogLut(logCurve = "F-Log2", lutFileName = "ClassicNeg.cube"))
        binder.refreshStep3ColorLook()
        assertEquals(View.VISIBLE, binding.layoutPairingResult.visibility)
        assertTrue(binding.tvPairingDesc.text.toString().contains("ClassicNeg.cube"))
    }

    @Test
    fun step4CustomTierPreservesCustomFlagsAndRendersAuthenticLivePreview() {
        repo.edit {
            this[PreferenceKeys.MANUAL_CONTROLS] = true
            this[PreferenceKeys.SHOW_LUT_SWITCHER] = false
        }
        val binder = createBinder()
        binder.setupAllSteps()
        binder.goToStep(4)

        assertTrue(binding.previewDeckHost.childCount > 0)

        binding.tileTierCustom.performClick()
        assertEquals("CUSTOM", binder.selectedUiTier)
        assertEquals("CUSTOM", repo.current().uiTier)
        assertTrue(repo.current().enableManualControls)
        assertFalse(repo.current().showLutSwitcher)
        assertEquals(View.VISIBLE, binding.btnCustomizeDeck.visibility)

        binding.btnCustomizeDeck.performClick()
        assertEquals(1, customizerOpenCount)

        binding.tileTierPs.performClick()
        assertEquals("PS", binder.selectedUiTier)
        assertEquals(View.GONE, binding.btnCustomizeDeck.visibility)
    }

    @Test
    fun step4PresetTierPersistsMotionPhotoAndPlaygroundFlags() {
        repo.edit {
            this[PreferenceKeys.ENABLE_PLAYGROUND] = true
        }
        val binder = createBinder()
        binder.setupAllSteps()
        binder.goToStep(4)

        binding.tileTierPs.performClick()
        assertFalse(repo.current().showMotionPhotoButton)
        assertFalse(repo.current().showPlaygroundButton)

        binding.tileTierFilm.performClick()
        assertTrue(repo.current().showMotionPhotoButton)
        assertTrue(repo.current().showPlaygroundButton)

        binding.tileTierPro.performClick()
        assertTrue(repo.current().showMotionPhotoButton)
        assertTrue(repo.current().showPlaygroundButton)

        // When global Playground is disabled, selecting a preset must not clobber saved playground flag
        repo.edit {
            this[PreferenceKeys.ENABLE_PLAYGROUND] = false
            this[PreferenceKeys.SHOW_PLAYGROUND_BUTTON] = true
            this[PreferenceKeys.SHOW_MOTION_PHOTO_BUTTON] = false
        }
        binding.tileTierFilm.performClick()
        assertTrue(repo.current().showMotionPhotoButton)
        assertTrue(repo.current().showPlaygroundButton)
    }
}

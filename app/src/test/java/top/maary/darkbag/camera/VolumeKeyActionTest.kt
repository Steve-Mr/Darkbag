package top.maary.darkbag.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.net.Uri
import android.util.Range
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.FragmentActivity
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.MainActivity
import top.maary.darkbag.MainApplication
import top.maary.darkbag.R
import top.maary.darkbag.camera.delegate.CameraCoordinatorHost
import top.maary.darkbag.camera.delegate.CameraEnvironmentHost
import top.maary.darkbag.camera.delegate.CameraLensController
import top.maary.darkbag.camera.delegate.CameraTierController
import top.maary.darkbag.camera.delegate.CameraUiHost
import top.maary.darkbag.camera.session.CameraSessionArbiter
import top.maary.darkbag.camera.state.CameraRuntimeStateHolder
import top.maary.darkbag.databinding.CameraUiContainerBinding
import top.maary.darkbag.databinding.FragmentCameraBinding
import top.maary.darkbag.modes.CaptureMode
import top.maary.darkbag.modes.CaptureModeCoordinator
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.repository.SettingsRepository
import top.maary.darkbag.utils.CameraRepository
import top.maary.darkbag.utils.LensInfo
import top.maary.darkbag.utils.LocationHelper
import top.maary.darkbag.utils.LutManager
import top.maary.darkbag.viewmodel.CameraViewModel

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class VolumeKeyActionTest {

    private lateinit var app: MainApplication
    private lateinit var settings: SettingsRepository
    private lateinit var themedContext: Context
    private lateinit var fragmentBinding: FragmentCameraBinding
    private lateinit var uiBinding: CameraUiContainerBinding
    private lateinit var viewModel: CameraViewModel
    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        themedContext = ContextThemeWrapper(app, R.style.AppTheme)
        app.getSharedPreferences(PreferenceKeys.LEGACY_PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        SettingsRepository.resetForTest(app)
        settings = SettingsRepository.getInstance(app)
        settings.awaitHydratedBlocking()
        fragmentBinding = FragmentCameraBinding.inflate(LayoutInflater.from(themedContext))
        uiBinding = CameraUiContainerBinding.inflate(LayoutInflater.from(themedContext), fragmentBinding.root)
        viewModel = CameraViewModel()
    }

    private fun buildActivityWithDestination(destId: Int): MainActivity {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val activity = controller.get()
        val field = MainActivity::class.java.getDeclaredField("currentDestId")
        field.isAccessible = true
        field.setInt(activity, destId)
        return activity
    }

    @Test
    fun settingsRepository_defaultsAndPersistsVolumeKeyAction() {
        assertEquals(PreferenceKeys.VOLUME_KEY_ACTION_SHUTTER, settings.current().volumeKeyAction)
        settings.setVolumeKeyAction(PreferenceKeys.VOLUME_KEY_ACTION_EV)
        assertEquals(PreferenceKeys.VOLUME_KEY_ACTION_EV, settings.current().volumeKeyAction)
        settings.setVolumeKeyAction(PreferenceKeys.VOLUME_KEY_ACTION_VOLUME)
        assertEquals(PreferenceKeys.VOLUME_KEY_ACTION_VOLUME, settings.current().volumeKeyAction)

        assertTrue(settings.current().volumeKeyZoomStops.isEmpty())
        val customStops = setOf("w-28mm", "w-35mm", "w-virtual-2x")
        settings.setVolumeKeyZoomStops(customStops)
        assertEquals(customStops, settings.current().volumeKeyZoomStops)
        settings.setVolumeKeyZoomStops(emptySet())
        assertTrue(settings.current().volumeKeyZoomStops.isEmpty())
    }

    @Test
    fun mainActivity_doesNotInterceptOutsideCameraFragment() {
        settings.setVolumeKeyAction(PreferenceKeys.VOLUME_KEY_ACTION_SHUTTER)
        val activity = buildActivityWithDestination(R.id.settings_fragment)
        val events = mutableListOf<CameraVolumeKeyEvent>()
        val job = testScope.launch { app.cameraVolumeKeyFlow.collect { events.add(it) } }
        try {
            val down = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN)
            assertFalse(activity.onKeyDown(KeyEvent.KEYCODE_VOLUME_DOWN, down))
            assertTrue(events.isEmpty())
        } finally {
            job.cancel()
        }
    }

    @Test
    fun mainActivity_passesThroughInSystemVolumeMode() {
        settings.setVolumeKeyAction(PreferenceKeys.VOLUME_KEY_ACTION_VOLUME)
        val activity = buildActivityWithDestination(R.id.camera_fragment)
        val events = mutableListOf<CameraVolumeKeyEvent>()
        val job = testScope.launch { app.cameraVolumeKeyFlow.collect { events.add(it) } }
        try {
            val downUp = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP)
            val downDn = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN)
            assertFalse(activity.onKeyDown(KeyEvent.KEYCODE_VOLUME_UP, downUp))
            assertFalse(activity.onKeyDown(KeyEvent.KEYCODE_VOLUME_DOWN, downDn))
            assertTrue(events.isEmpty())
        } finally {
            job.cancel()
        }
    }

    @Test
    fun mainActivity_shutterLongPressDisabled_firesOnceOnDownAndIgnoresRepeats() {
        settings.setVolumeKeyAction(PreferenceKeys.VOLUME_KEY_ACTION_SHUTTER)
        settings.setShutterLongPressAction(PreferenceKeys.SHUTTER_LONG_PRESS_DISABLED)
        val activity = buildActivityWithDestination(R.id.camera_fragment)
        val events = mutableListOf<CameraVolumeKeyEvent>()
        val job = testScope.launch { app.cameraVolumeKeyFlow.collect { events.add(it) } }
        try {
            val down0 = KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, 0)
            val down1 = KeyEvent(0L, 100L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, 1)
            val up = KeyEvent(0L, 150L, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_UP, 0)
            assertTrue(activity.onKeyDown(KeyEvent.KEYCODE_VOLUME_UP, down0))
            assertTrue(activity.onKeyDown(KeyEvent.KEYCODE_VOLUME_UP, down1))
            assertTrue(activity.onKeyUp(KeyEvent.KEYCODE_VOLUME_UP, up))
            assertEquals(listOf(CameraVolumeKeyEvent.ShutterTap), events)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun mainActivity_shutterLongPressEnabled_shortTapVsLongPressLifecycle() {
        settings.setVolumeKeyAction(PreferenceKeys.VOLUME_KEY_ACTION_SHUTTER)
        settings.setShutterLongPressAction(PreferenceKeys.SHUTTER_LONG_PRESS_MP4)
        val activity = buildActivityWithDestination(R.id.camera_fragment)
        val events = mutableListOf<CameraVolumeKeyEvent>()
        val job = testScope.launch { app.cameraVolumeKeyFlow.collect { events.add(it) } }
        try {
            // Short tap through Android KeyEvent.DispatcherState (real framework tracking path)
            val dispatcherState = KeyEvent.DispatcherState()
            val shortDown = KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN, 0)
            assertTrue(shortDown.dispatch(activity, dispatcherState, activity))
            assertTrue(dispatcherState.isTracking(shortDown))
            val shortUp = KeyEvent(0L, 80L, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_DOWN, 0)
            assertTrue(shortUp.dispatch(activity, dispatcherState, activity))
            assertEquals(listOf(CameraVolumeKeyEvent.ShutterTap), events)

            // Long press -> start -> release via DispatcherState + onKeyLongPress
            events.clear()
            val lpDown = KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN, 0)
            assertTrue(lpDown.dispatch(activity, dispatcherState, activity))
            val lpRepeat = KeyEvent(
                0L, 500L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN, 1, 0, 0, 0,
                KeyEvent.FLAG_LONG_PRESS
            )
            assertTrue(lpRepeat.dispatch(activity, dispatcherState, activity))
            val lpUp = KeyEvent(0L, 600L, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_DOWN, 0)
            assertTrue(lpUp.dispatch(activity, dispatcherState, activity))
            assertEquals(
                listOf(
                    CameraVolumeKeyEvent.ShutterLongPressStart,
                    CameraVolumeKeyEvent.ShutterLongPressRelease
                ),
                events
            )
        } finally {
            job.cancel()
        }
    }

    @Test
    fun mainActivity_zoomAndEvModes_emitSignedStepsForBothKeys() {
        val activity = buildActivityWithDestination(R.id.camera_fragment)
        val events = mutableListOf<CameraVolumeKeyEvent>()
        val job = testScope.launch { app.cameraVolumeKeyFlow.collect { events.add(it) } }
        try {
            settings.setVolumeKeyAction(PreferenceKeys.VOLUME_KEY_ACTION_ZOOM)
            assertTrue(activity.onKeyDown(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, 0)))
            assertTrue(activity.onKeyDown(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent(0L, 100L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, 1)))
            assertTrue(activity.onKeyDown(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN, 0)))
            assertEquals(
                listOf(CameraVolumeKeyEvent.Step(1), CameraVolumeKeyEvent.Step(-1)),
                events
            )

            events.clear()
            settings.setVolumeKeyAction(PreferenceKeys.VOLUME_KEY_ACTION_EV)
            assertTrue(activity.onKeyDown(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, 0)))
            assertTrue(activity.onKeyDown(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent(0L, 100L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, 1)))
            assertTrue(activity.onKeyDown(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent(0L, 200L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, 2)))
            assertEquals(
                listOf(CameraVolumeKeyEvent.Step(1), CameraVolumeKeyEvent.Step(1)),
                events
            )
        } finally {
            job.cancel()
        }
    }

    @Test
    fun lensAndTierControllers_stepByDeltaUpdatesStateAndHud() {
        val gateway = FakeGateway()
        val lensController = CameraLensController(gateway, gateway, gateway)
        val tierController = CameraTierController(gateway, gateway, gateway)

        val ultraWide = LensInfo(
            id = "0", physicalId = "2", sensorId = "uw", name = "0.6x",
            focalLength = 2.0f, equivalentFocalLength = 14f, multiplier = 0.6f,
            type = top.maary.darkbag.utils.LensType.ULTRA_WIDE, facing = CameraCharacteristics.LENS_FACING_BACK
        )
        val wide = LensInfo(
            id = "0", physicalId = "1", sensorId = "w", name = "1.0x",
            focalLength = 6.0f, equivalentFocalLength = 24f, multiplier = 1.0f,
            type = top.maary.darkbag.utils.LensType.WIDE, facing = CameraCharacteristics.LENS_FACING_BACK
        )
        val tele = LensInfo(
            id = "0", physicalId = "3", sensorId = "t", name = "3.0x",
            focalLength = 18.0f, equivalentFocalLength = 72f, multiplier = 3.0f,
            type = top.maary.darkbag.utils.LensType.TELE, facing = CameraCharacteristics.LENS_FACING_BACK
        )
        gateway.runtimeState.lensFacing = CameraCharacteristics.LENS_FACING_BACK
        gateway.runtimeState.availableLenses = listOf(ultraWide, wide, tele)
        gateway.runtimeState.currentLens = wide

        // Default expands 1x into 24mm / 28mm / 35mm digital focal stops
        lensController.stepLensByDelta(1)
        assertEquals("w-28mm", gateway.runtimeState.currentLens?.sensorId)
        assertEquals(View.VISIBLE, uiBinding.tvProScrubHud.visibility)
        assertEquals("28mm", uiBinding.tvProScrubHud.text.toString())

        gateway.runtimeState.isSwitchingLens = false
        lensController.stepLensByDelta(1)
        assertEquals("w-35mm", gateway.runtimeState.currentLens?.sensorId)
        assertEquals("35mm", uiBinding.tvProScrubHud.text.toString())

        gateway.runtimeState.isSwitchingLens = false
        lensController.stepLensByDelta(1)
        assertEquals("t", gateway.runtimeState.currentLens?.sensorId)
        assertEquals("3.0x", uiBinding.tvProScrubHud.text.toString())

        // Clamps at upper end
        gateway.runtimeState.isSwitchingLens = false
        lensController.stepLensByDelta(1)
        assertEquals("t", gateway.runtimeState.currentLens?.sensorId)

        lensController.stepLensByDelta(-1)
        assertEquals("w-35mm", gateway.runtimeState.currentLens?.sensorId)

        // EV stepping + clamping
        gateway.runtimeState.evRange = Range(-2, 2)
        gateway.runtimeState.currentEvIndex = 0
        tierController.stepEvByDelta(1)
        assertEquals(1, gateway.runtimeState.currentEvIndex)
        assertTrue(gateway.applyCameraControlsCalled)
        assertTrue(uiBinding.tvProScrubHud.text.toString().startsWith("EV"))

        tierController.stepEvByDelta(5)
        assertEquals(2, gateway.runtimeState.currentEvIndex)

        tierController.stepEvByDelta(-10)
        assertEquals(-2, gateway.runtimeState.currentEvIndex)

        // Custom stop subset: stepping stays strictly within selected stops
        val virtual2x = wide.copy(
            sensorId = "w-virtual-2x", name = "2.0x",
            multiplier = 2.0f, isZoomPreset = true, targetZoomRatio = 2.0f
        )
        gateway.runtimeState.availableLenses = listOf(ultraWide, wide, virtual2x, tele)
        settings.setVolumeKeyZoomStops(setOf("w-28mm", "w-35mm", "w-virtual-2x"))

        // Starting outside subset (0.6x) steps in direction delta into nearest selected stop (28mm)
        gateway.runtimeState.currentLens = ultraWide
        gateway.runtimeState.isSwitchingLens = false
        lensController.stepLensByDelta(1)
        assertEquals("w-28mm", gateway.runtimeState.currentLens?.sensorId)

        gateway.runtimeState.isSwitchingLens = false
        lensController.stepLensByDelta(1)
        assertEquals("w-35mm", gateway.runtimeState.currentLens?.sensorId)

        gateway.runtimeState.isSwitchingLens = false
        lensController.stepLensByDelta(1)
        assertEquals("w-virtual-2x", gateway.runtimeState.currentLens?.sensorId)

        // Clamps at upper end of custom subset even though 3.0x exists
        gateway.runtimeState.isSwitchingLens = false
        lensController.stepLensByDelta(1)
        assertEquals("w-virtual-2x", gateway.runtimeState.currentLens?.sensorId)

        // Fewer than 2 matching stops falls back safely to all candidates
        settings.setVolumeKeyZoomStops(setOf("nonexistent-stop"))
        gateway.runtimeState.currentLens = ultraWide
        gateway.runtimeState.isSwitchingLens = false
        lensController.stepLensByDelta(1)
        assertEquals("w-24mm", gateway.runtimeState.currentLens?.sensorId)

        // Multi-camera mode disables digital focal stop expansion
        val multiCamGateway = FakeGateway(
            coordinatorOverride = object : CaptureModeCoordinator {
                override val mode: CaptureMode = CaptureMode.MULTI_CAMERA
                override fun onActivated() {}
                override fun onDeactivated() {}
                override fun onShutterTriggered(timing: top.maary.darkbag.models.StandardTimingTracker) {}
                override fun supportsDigitalFocalStops(): Boolean = false
                override fun filterAvailableLenses(lenses: List<LensInfo>, repoFacing: Int): List<LensInfo> =
                    lenses.filter { it.facing == repoFacing && !it.isZoomPreset }
            }
        )
        multiCamGateway.runtimeState.lensFacing = CameraCharacteristics.LENS_FACING_BACK
        multiCamGateway.runtimeState.availableLenses = listOf(ultraWide, wide, virtual2x, tele)
        multiCamGateway.runtimeState.currentLens = wide
        val multiCamLensController = CameraLensController(multiCamGateway, multiCamGateway, multiCamGateway)
        multiCamLensController.stepLensByDelta(1)
        assertEquals("t", multiCamGateway.runtimeState.currentLens?.sensorId)
        multiCamLensController.onDestroy()

        lensController.onDestroy()
    }

    @Test
    fun mainActivity_releasesActiveVolumeLongPressOnPauseAndFocusLossAndIgnoresCanceledOutsideCamera() {
        settings.setVolumeKeyAction(PreferenceKeys.VOLUME_KEY_ACTION_SHUTTER)
        settings.setShutterLongPressAction(PreferenceKeys.SHUTTER_LONG_PRESS_MP4)
        val activity = buildActivityWithDestination(R.id.camera_fragment)
        val events = mutableListOf<CameraVolumeKeyEvent>()
        val job = testScope.launch { app.cameraVolumeKeyFlow.collect { events.add(it) } }
        try {
            val lpDown = KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN, 0)
            assertTrue(activity.onKeyLongPress(KeyEvent.KEYCODE_VOLUME_DOWN, lpDown))
            activity.onWindowFocusChanged(false)
            assertEquals(
                listOf(
                    CameraVolumeKeyEvent.ShutterLongPressStart,
                    CameraVolumeKeyEvent.ShutterLongPressRelease
                ),
                events
            )

            events.clear()
            assertTrue(activity.onKeyLongPress(KeyEvent.KEYCODE_VOLUME_UP, lpDown))
            val pauseMethod = android.app.Activity::class.java.getDeclaredMethod("onPause")
            pauseMethod.isAccessible = true
            pauseMethod.invoke(activity)
            assertEquals(
                listOf(
                    CameraVolumeKeyEvent.ShutterLongPressStart,
                    CameraVolumeKeyEvent.ShutterLongPressRelease
                ),
                events
            )

            events.clear()
            val field = MainActivity::class.java.getDeclaredField("currentDestId")
            field.isAccessible = true
            field.setInt(activity, R.id.settings_fragment)
            val canceledUp = KeyEvent(
                0L, 600L, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_DOWN, 0, 0, 0, 0,
                KeyEvent.FLAG_CANCELED_LONG_PRESS or KeyEvent.FLAG_CANCELED
            )
            assertFalse(activity.onKeyUp(KeyEvent.KEYCODE_VOLUME_DOWN, canceledUp))
            assertTrue(events.isEmpty())
        } finally {
            job.cancel()
        }
    }

    private inner class FakeGateway(
        private val coordinatorOverride: CaptureModeCoordinator? = null
    ) : CameraEnvironmentHost, CameraUiHost, CameraCoordinatorHost {
        var applyCameraControlsCalled = false
        override val hostContext: Context get() = themedContext
        override val hostActivity: FragmentActivity? = null
        override val isHostAdded: Boolean = true
        override val lifecycleScope: CoroutineScope get() = testScope
        override val cameraViewModel: CameraViewModel get() = viewModel
        override val camera2Manager: CameraManager =
            themedContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        override val runtimeState = CameraRuntimeStateHolder().apply {
            evRange = Range(-4, 4)
            isRawSupported = true
        }
        override val sessionArbiter = CameraSessionArbiter(camera2Manager, runtimeState)
        override val cameraRepository = CameraRepository(themedContext)
        override val imageRepository = top.maary.darkbag.repository.ImageRepository(themedContext)
        override val lutManager = LutManager(themedContext)
        override val locationHelper = LocationHelper(themedContext)
        override val displayRotation: Int = Surface.ROTATION_0
        override val shouldMirror: Boolean = false
        override val fragmentCameraBinding: FragmentCameraBinding get() = fragmentBinding
        override val cameraUiContainerBinding: CameraUiContainerBinding get() = uiBinding
        override val rootViewGroup: ViewGroup? get() = fragmentBinding.root as? ViewGroup
        override val isFloatingOverlayOpen: Boolean = false
        override val activeCoordinator: CaptureModeCoordinator? get() = coordinatorOverride
        override val effectiveCaptureMode: CaptureMode = CaptureMode.NORMAL
        override val halfFrameStep: Int = 0
        override fun shouldShowAudioPermissionRationale(): Boolean = false
        override fun requestAudioPermission() {}
        override fun applyUIVisibility() {}
        override fun dismissFloatingOverlays() {}
        override fun updateProInfoBar() {}
        override fun updateDialPanel() {}
        override fun formatFocusDist(dist: Float): String = "∞"
        override fun formatShutterTime(nanos: Long): String = "1/100s"
        override fun showShutterBlackout() {}
        override fun showProcessingAnimation() {}
        override fun hideProcessingAnimation() {}
        override fun showTransientScrubHud(text: String) {
            uiBinding.tvProScrubHud.text = text
            uiBinding.tvProScrubHud.visibility = View.VISIBLE
        }
        override fun resetBurstUi() {}
        override fun updateCurrentThumbnail(uri: Uri?, timestamp: Long): Boolean = true
        override fun setGalleryThumbnail(filename: String?, timestamp: Long): Boolean = true
        override fun onSessionConfigured() {}
        override fun triggerTapToFocus(x: Float, y: Float) {}
        override fun unlockFocusAndMetering() {}
        override fun ensureActiveCoordinator(): CaptureModeCoordinator? = null
        override fun bindCameraUseCases() {}
        override fun applyCameraControls() { applyCameraControlsCalled = true }
        override fun applyManualSettingsToRequest(request: CaptureRequest.Builder, isHdrBurst: Boolean, isPreviewStream: Boolean) {}
        override fun applyPreviewFocusAndExposureSettings(builder: CaptureRequest.Builder) {}
        override fun updatePreviewToneMapPolicyForDevice(deviceId: String, chars: CameraCharacteristics) {}
        override fun handleCaptureResult(result: TotalCaptureResult) {}
        override fun getCombinedOrientation(): Int = 0
        override fun updateMotionPhotoEncoder() {}
        override fun triggerAutoBurst() {}
        override fun onCaptureModeCycled(modeChanged: Boolean) {}
        override fun readScopedHalfFrameState(requireFileForStep1: Boolean) {}
        override fun writeScopedHalfFrameStep(step: Int, captureTimeMillis: Long?, digitalGain: Float, flareType: Int) {}
        override fun getDigitalGainAndUpdateStep(timestamp: Long, isFrame1Trigger: Boolean, shutterClick: Long?): Float = 1.0f
    }
}

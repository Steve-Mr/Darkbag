package top.maary.darkbag.camera.dispatch

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.net.Uri
import android.os.Looper
import android.util.Range
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.Surface
import android.view.ViewGroup
import androidx.fragment.app.FragmentActivity
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowCameraCharacteristics
import java.nio.ByteBuffer
import top.maary.darkbag.R
import top.maary.darkbag.camera.CameraControllerHub
import top.maary.darkbag.camera.delegate.CameraCoordinatorHost
import top.maary.darkbag.camera.delegate.CameraEnvironmentHost
import top.maary.darkbag.camera.delegate.CameraUiHost
import top.maary.darkbag.camera.zsl.ZslFrame
import top.maary.darkbag.models.StandardTimingTracker
import top.maary.darkbag.processor.HdrPlusRequestManager
import top.maary.darkbag.processor.HdrPlusStreamingBurst
import top.maary.darkbag.processor.StreamingBurstResult
import top.maary.darkbag.modes.CaptureMode
import top.maary.darkbag.modes.CaptureModeCoordinator
import top.maary.darkbag.modes.HalfFrameModeCoordinator
import top.maary.darkbag.modes.ModeExecutionContext
import top.maary.darkbag.camera.session.CameraSessionArbiter
import top.maary.darkbag.camera.state.CameraRuntimeStateHolder
import top.maary.darkbag.databinding.CameraUiContainerBinding
import top.maary.darkbag.databinding.FragmentCameraBinding
import top.maary.darkbag.fragments.HdrPlusBurst
import top.maary.darkbag.pipeline.model.CaptureTaskSpec
import top.maary.darkbag.pipeline.sink.CaptureSink
import top.maary.darkbag.pipeline.sink.SinkOutputTargets
import top.maary.darkbag.repository.ImageRepository
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.repository.SettingsRepository
import top.maary.darkbag.utils.CameraRepository
import top.maary.darkbag.utils.HalfFrameManager
import top.maary.darkbag.utils.HalfFrameSessionStore
import top.maary.darkbag.utils.HalfFrameStagingCoordinator
import top.maary.darkbag.utils.LocationHelper
import top.maary.darkbag.utils.LutManager
import top.maary.darkbag.viewmodel.CameraViewModel

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CameraPipelineExecutorsTest {

    private lateinit var context: Context
    private lateinit var viewModel: CameraViewModel
    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        SettingsRepository.resetForTest(context)
        SettingsRepository.getInstance(context).awaitHydratedBlocking()
        viewModel = CameraViewModel()
        while (HdrPlusRequestManager.pendingTasksCount.value > 0 || HdrPlusRequestManager.pendingForegroundTasksCount.value > 0) {
            HdrPlusRequestManager.onTaskFinished(foregroundAlreadyFinished = false)
        }
    }

    @After
    fun tearDown() {
        HalfFrameStagingCoordinator.resetForTest()
        while (HdrPlusRequestManager.pendingTasksCount.value > 0 || HdrPlusRequestManager.pendingForegroundTasksCount.value > 0) {
            HdrPlusRequestManager.onTaskFinished(foregroundAlreadyFinished = false)
        }
    }

    @Test
    fun dispatcher_takeSingleAndBurst_abortCleanlyWhenDeviceNull() {
        val gateway = FakeGateway()
        val dispatcher = CameraCapturePipelineDispatcher(gateway, gateway, gateway)

        gateway.runtimeState.isBurstActive = true
        dispatcher.takeSinglePictureCamera2()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(gateway.runtimeState.isBurstActive)
        assertTrue(gateway.resetBurstUiCount >= 1)

        gateway.runtimeState.isBurstActive = true
        dispatcher.triggerHdrPlusBurstCamera2()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(gateway.runtimeState.isBurstActive)
        assertTrue(gateway.resetBurstUiCount >= 2)
    }

    @Test
    fun dispatcher_startAndStopProcessingWorker_togglesCleanly() {
        val gateway = FakeGateway()
        val dispatcher = CameraCapturePipelineDispatcher(gateway, gateway, gateway)
        dispatcher.startProcessingWorker(testScope)
        dispatcher.startProcessingWorker(testScope) // idempotent when already active
        dispatcher.stopProcessingWorker()
        dispatcher.stopProcessingWorker() // idempotent when stopped
    }

    @Test
    fun dispatcher_processImageAsync_notifiesSinkOnErrorWhenCharacteristicsUnavailable(): Unit = runBlocking {
        val gateway = FakeGateway()
        val dispatcher = CameraCapturePipelineDispatcher(gateway, gateway, gateway)
        var capturedError: Throwable? = null

        val sink = object : CaptureSink {
            override fun prepareTargets(context: Context, spec: CaptureTaskSpec) = SinkOutputTargets()
            override suspend fun onImageExported(context: Context, spec: CaptureTaskSpec, success: Boolean, outputPath: String?, outputFd: Int) {}
            override suspend fun onRawExported(context: Context, spec: CaptureTaskSpec, success: Boolean, outputPath: String?, outputFd: Int) {}
            override suspend fun onComplete(context: Context, spec: CaptureTaskSpec, jpgSuccess: Boolean, rawSuccess: Boolean) {}
            override suspend fun onError(context: Context, spec: CaptureTaskSpec, error: Throwable) {
                capturedError = error
            }
        }

        val buffer = ByteBuffer.allocateDirect(128)
        val holder = RawImageHolder(
            data = buffer,
            width = 8,
            height = 8,
            timestamp = 123456L,
            rotationDegrees = 0,
            combinedOrientation = 0,
            zoomRatio = 1.0f,
            physicalId = "nonexistent_camera_id",
            sink = sink
        )

        dispatcher.processImageAsync(context, holder)
        // Robolectric throws IllegalArgumentException for nonexistent camera id -> sink.onError invoked
        assertNotNull(capturedError)
    }

    @Test
    fun burstEnqueuer_processHdrPlusBurst_handlesEmptyFramesGracefully() {
        val gateway = FakeGateway()
        val dispatcher = CameraCapturePipelineDispatcher(gateway, gateway, gateway)
        val megaBuffer = ByteBuffer.allocateDirect(64)
        val emptyBurst = top.maary.darkbag.fragments.BurstResult(megaBuffer, emptyList())

        dispatcher.processHdrPlusBurst(
            burstResult = emptyBurst,
            digitalGain = 1.0f
        )
        // Empty frames triggers IndexOutOfBoundsException caught in try/catch -> resets UI
        val deadline = System.currentTimeMillis() + 1000L
        while (gateway.resetBurstUiCount < 1 && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(gateway.resetBurstUiCount >= 1)
    }

    @Test
    fun dispatcher_dispatchZslSingleFrame_frame1HdrPlus_preservesConfiguredGain() {
        val gateway = FakeGateway()
        gateway.hdrPlusEnabledOverride = true
        val dispatcher = CameraCapturePipelineDispatcher(gateway, gateway, gateway)

        val buffer = ByteBuffer.allocateDirect(128)
        val frame = ZslFrame(
            buffer = buffer,
            width = 4, height = 4, rowStride = 4, timestamp = 12345L,
            result = null, iso = 100, exposureTimeNs = 10_000_000L, wb = null, cropKey = null,
            afFocused = true, lensId = "0", zoomRatio = 1f, rotationDegrees = 0, rowLength = 4
        )
        val timing = StandardTimingTracker(shutterClick = 9999L)

        val result = dispatcher.dispatchZslSingleFrame(
            frame = frame,
            sink = null,
            isFrame1Trigger = true,
            hfMetadata = null,
            timing = timing,
            digitalGain = 2.0f
        )
        assertTrue(result)
        assertEquals(1, gateway.writtenStep)
        assertEquals(2.0f, gateway.writtenGain ?: 0f, 0.001f)
        assertFalse(gateway.updatedStepGainCalled)
        assertEquals(1, gateway.autoBurstTriggeredCount)
    }

    @Test
    fun dispatcher_dispatchZslSingleFrame_frame1NonHdrPlus_computesGain() {
        val gateway = FakeGateway()
        gateway.hdrPlusEnabledOverride = false
        val dispatcher = CameraCapturePipelineDispatcher(gateway, gateway, gateway)

        val buffer = ByteBuffer.allocateDirect(128)
        val frame = ZslFrame(
            buffer = buffer,
            width = 4, height = 4, rowStride = 4, timestamp = 12345L,
            result = null, iso = 100, exposureTimeNs = 10_000_000L, wb = null, cropKey = null,
            afFocused = true, lensId = "0", zoomRatio = 1f, rotationDegrees = 0, rowLength = 4
        )
        val timing = StandardTimingTracker(shutterClick = 9999L)

        val result = dispatcher.dispatchZslSingleFrame(
            frame = frame,
            sink = null,
            isFrame1Trigger = true,
            hfMetadata = null,
            timing = timing,
            digitalGain = 1.0f
        )
        assertTrue(result)
        assertNull(gateway.writtenStep)
        assertTrue(gateway.updatedStepGainCalled)
        assertEquals(1, gateway.autoBurstTriggeredCount)
    }

    @Test
    fun dispatcher_dispatchZslSingleFrame_notFrame1_doesNotAdvanceStep() {
        val gateway = FakeGateway()
        val dispatcher = CameraCapturePipelineDispatcher(gateway, gateway, gateway)

        val buffer = ByteBuffer.allocateDirect(128)
        val frame = ZslFrame(
            buffer = buffer,
            width = 4, height = 4, rowStride = 4, timestamp = 12345L,
            result = null, iso = 100, exposureTimeNs = 10_000_000L, wb = null, cropKey = null,
            afFocused = true, lensId = "0", zoomRatio = 1f, rotationDegrees = 0, rowLength = 4
        )
        val timing = StandardTimingTracker(shutterClick = 9999L)

        val result = dispatcher.dispatchZslSingleFrame(
            frame = frame,
            sink = null,
            isFrame1Trigger = false,
            hfMetadata = null,
            timing = timing,
            digitalGain = 1.0f
        )
        assertTrue(result)
        assertNull(gateway.writtenStep)
        assertFalse(gateway.updatedStepGainCalled)
        assertEquals(0, gateway.autoBurstTriggeredCount)
    }

    @Test
    fun hub_triggerAutoBurst_doesNotFireSecondCaptureWhenAutoBurstDisabled() {
        val gateway = FakeGateway()
        val settingsRepo = SettingsRepository.getInstance(context)
        settingsRepo.edit {
            this[PreferenceKeys.HALF_FRAME_MODE] = true
            this[PreferenceKeys.HALF_FRAME_AUTO_BURST] = false
        }
        settingsRepo.awaitHydratedBlocking()

        val hub = CameraControllerHub(gateway, { null }, { null }, { true })
        hub.modeController.updateActiveCoordinator(CaptureMode.HALF_FRAME_SBS)

        val sessionStore = HalfFrameSessionStore(context)
        val profile = HalfFrameSessionStore.PROFILE_HALF_SIDE
        val groupId = "grp_no_autoburst"
        HalfFrameStagingCoordinator.registerFrame1(profile, groupId)
        sessionStore.setBaseName(groupId, profile)
        sessionStore.markStep(1, System.currentTimeMillis(), profile)

        hub.triggerAutoBurst()
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1000))

        assertEquals(1, sessionStore.readSession(profile = profile).step)
        assertFalse(gateway.runtimeState.isBurstActive)
    }

    @Test
    fun dispatcher_triggerAutoBurst_whenDisabled_doesNotClickShutter() {
        val themed = ContextThemeWrapper(context, R.style.AppTheme)
        val fragBinding = FragmentCameraBinding.inflate(LayoutInflater.from(themed))
        val uiBinding = CameraUiContainerBinding.inflate(LayoutInflater.from(themed), fragBinding.root)
        var shutterClicks = 0
        uiBinding.cameraCaptureButton.setOnClickListener { shutterClicks++ }

        val settingsRepo = SettingsRepository.getInstance(context)
        settingsRepo.edit { this[PreferenceKeys.HALF_FRAME_AUTO_BURST] = false }
        settingsRepo.awaitHydratedBlocking()

        val gateway = FakeGateway().apply {
            uiBindingOverride = uiBinding
            activeCoordinatorOverride = fakeHalfFrameCoordinator()
            halfFrameStepOverride = 1
        }
        val dispatcher = CameraCapturePipelineDispatcher(gateway, gateway, gateway)

        dispatcher.triggerAutoBurst()
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1000))

        assertEquals(0, shutterClicks)
    }

    @Test
    fun dispatcher_triggerAutoBurst_whenEnabledAndStepChangedBeforeDelay_doesNotClickShutter() {
        val themed = ContextThemeWrapper(context, R.style.AppTheme)
        val fragBinding = FragmentCameraBinding.inflate(LayoutInflater.from(themed))
        val uiBinding = CameraUiContainerBinding.inflate(LayoutInflater.from(themed), fragBinding.root)
        var shutterClicks = 0
        uiBinding.cameraCaptureButton.setOnClickListener { shutterClicks++ }

        val settingsRepo = SettingsRepository.getInstance(context)
        settingsRepo.edit { this[PreferenceKeys.HALF_FRAME_AUTO_BURST] = true }
        settingsRepo.awaitHydratedBlocking()

        val gateway = FakeGateway().apply {
            uiBindingOverride = uiBinding
            activeCoordinatorOverride = fakeHalfFrameCoordinator()
            halfFrameStepOverride = 1
        }
        val dispatcher = CameraCapturePipelineDispatcher(gateway, gateway, gateway)

        dispatcher.triggerAutoBurst()
        // Simulate manual Frame 2 capture or cancellation before the 800ms timer fires
        gateway.halfFrameStepOverride = 0
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1000))

        assertEquals(0, shutterClicks)
    }

    @Test
    fun burstEnqueuer_processStreamingHdrPlusBurst_doesNotResetUiForNewerActiveBurst() {
        val gateway = FakeGateway()
        val dispatcher = CameraCapturePipelineDispatcher(gateway, gateway, gateway)

        val newerBurst = HdrPlusStreamingBurst(
            sessionHandle = 200L,
            frameCount = 4,
            onBurstComplete = {}
        )
        gateway.runtimeState.hdrPlusStreamingBurstHelper = newerBurst
        gateway.runtimeState.isBurstActive = true

        val chars = ShadowCameraCharacteristics.newCameraCharacteristics()
        val burstContext = StreamingBurstCaptureContext(
            sink = null,
            digitalGain = 1.0f,
            hfMetadata = null,
            timing = null,
            width = 64,
            height = 64,
            combinedOrientation = 0,
            targetCharId = "0",
            chars = chars,
            result = null,
            whiteLevel = 1023,
            blackLevelPattern = intArrayOf(0, 0, 0, 0),
            wb = floatArrayOf(1f, 1f, 1f),
            ccm = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f),
            ccmAlt = null,
            exportMatrixAB = false,
            cfa = 0,
            lensShadingMapData = null,
            lensShadingRows = 0,
            lensShadingCols = 0,
            useSensorColorMatrix = true,
            noiseProfileFlat = null
        )

        val oldResult = StreamingBurstResult(sessionHandle = 100L, frames = emptyList())
        dispatcher.processStreamingHdrPlusBurst(oldResult, burstContext)

        // Allow IO coroutine to enqueue & post the finally block to Main
        Thread.sleep(200)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertTrue(gateway.runtimeState.isBurstActive)
        assertEquals(0, gateway.resetBurstUiCount)
        assertEquals(200L, gateway.runtimeState.hdrPlusStreamingBurstHelper?.sessionHandle)

        // Clear reference without calling abort() on synthetic handle 200L
        gateway.runtimeState.hdrPlusStreamingBurstHelper = null
    }

    private fun fakeHalfFrameCoordinator(): CaptureModeCoordinator = object : CaptureModeCoordinator {
        override val mode: CaptureMode = CaptureMode.HALF_FRAME_SBS
        override fun onActivated() {}
        override fun onDeactivated() {}
        override fun onShutterTriggered(timing: StandardTimingTracker) {}
    }

    private inner class FakeGateway :
        CameraEnvironmentHost,
        CameraUiHost,
        CameraCoordinatorHost {

        var resetBurstUiCount = 0
        var autoBurstTriggeredCount = 0
        var writtenStep: Int? = null
        var writtenGain: Float? = null
        var updatedStepGainCalled = false
        var hdrPlusEnabledOverride: Boolean = true
        var uiBindingOverride: CameraUiContainerBinding? = null
        var activeCoordinatorOverride: CaptureModeCoordinator? = null
        var halfFrameStepOverride: Int = 0

        override val isHdrPlusEnabled: Boolean get() = hdrPlusEnabledOverride

        override val hostContext: Context get() = context
        override val hostActivity: FragmentActivity? = null
        override val isHostAdded: Boolean = true
        override val lifecycleScope: CoroutineScope get() = testScope
        override val cameraViewModel: CameraViewModel get() = viewModel
        override val camera2Manager: CameraManager =
            context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        override val runtimeState = CameraRuntimeStateHolder().apply {
            isoRange = Range(100, 3200)
            exposureTimeRange = Range(1000L, 1_000_000_000L)
            isRawSupported = true
        }
        override val sessionArbiter = CameraSessionArbiter(camera2Manager, runtimeState)
        override val cameraRepository = CameraRepository(context)
        override val imageRepository = ImageRepository(context)
        override val lutManager = LutManager(context)
        override val locationHelper = LocationHelper(context)
        override val displayRotation: Int = Surface.ROTATION_0
        override val shouldMirror: Boolean = false

        override val fragmentCameraBinding: FragmentCameraBinding? = null
        override val cameraUiContainerBinding: CameraUiContainerBinding? get() = uiBindingOverride
        override val rootViewGroup: ViewGroup? = null
        override val isFloatingOverlayOpen: Boolean = false

        override val activeCoordinator: CaptureModeCoordinator? get() = activeCoordinatorOverride
        override val effectiveCaptureMode: CaptureMode get() = activeCoordinatorOverride?.mode ?: CaptureMode.NORMAL
        override val halfFrameStep: Int get() = halfFrameStepOverride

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
        override fun resetBurstUi() { resetBurstUiCount++ }
        override fun updateCurrentThumbnail(uri: Uri?, timestamp: Long): Boolean = true
        override fun setGalleryThumbnail(filename: String?, timestamp: Long): Boolean = true
        override fun onSessionConfigured() {}
        override fun triggerTapToFocus(x: Float, y: Float) {}
        override fun unlockFocusAndMetering() {}
        override fun ensureActiveCoordinator(): CaptureModeCoordinator? = null
        override fun bindCameraUseCases() {}
        override fun applyCameraControls() {}
        override fun applyManualSettingsToRequest(request: CaptureRequest.Builder, isHdrBurst: Boolean, isPreviewStream: Boolean) {}
        override fun applyPreviewFocusAndExposureSettings(builder: CaptureRequest.Builder) {}
        override fun updatePreviewToneMapPolicyForDevice(deviceId: String, chars: android.hardware.camera2.CameraCharacteristics) {}
        override fun handleCaptureResult(result: TotalCaptureResult) {}
        override fun getCombinedOrientation(): Int = 0
        override fun updateMotionPhotoEncoder() {}
        override fun triggerAutoBurst() {
            autoBurstTriggeredCount++
        }
        override fun onCaptureModeCycled(modeChanged: Boolean) {}
        override fun readScopedHalfFrameState(requireFileForStep1: Boolean) {}
        override fun writeScopedHalfFrameStep(step: Int, captureTimeMillis: Long?, digitalGain: Float, flareType: Int) {
            writtenStep = step
            writtenGain = digitalGain
        }
        override fun getDigitalGainAndUpdateStep(timestamp: Long, isFrame1Trigger: Boolean, shutterClick: Long?): Float {
            updatedStepGainCalled = true
            return 1.35f
        }
    }
}

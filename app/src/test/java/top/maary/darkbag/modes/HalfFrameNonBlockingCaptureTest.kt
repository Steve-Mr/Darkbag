package top.maary.darkbag.modes

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.models.StandardTimingTracker
import top.maary.darkbag.pipeline.sink.CaptureSink
import top.maary.darkbag.repository.SettingsRepository
import top.maary.darkbag.utils.HalfFrameManager
import top.maary.darkbag.utils.HalfFrameSessionStore
import top.maary.darkbag.utils.HalfFrameStagingCoordinator
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class HalfFrameNonBlockingCaptureTest {

    private lateinit var context: Context
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var sessionStore: HalfFrameSessionStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        SettingsRepository.resetForTest(context)
        settingsRepository = SettingsRepository.getInstance(context).apply { awaitHydratedBlocking() }
        sessionStore = HalfFrameSessionStore(context)
        HalfFrameStagingCoordinator.resetForTest()
    }

    @After
    fun tearDown() {
        HalfFrameStagingCoordinator.resetForTest()
    }

    private fun createFakeHost(
        recorded: MutableList<Pair<Boolean, HalfFrameManager.Metadata?>>
    ): ModeExecutionContext = object : ModeExecutionContext {
        override val context: Context get() = this@HalfFrameNonBlockingCaptureTest.context
        override val settingsRepository: SettingsRepository get() = this@HalfFrameNonBlockingCaptureTest.settingsRepository
        override val isHdrPlusEnabled: Boolean = true
        override val isRawSupported: Boolean = true
        override val deviceOrientationDegrees: Int = 0
        override fun canTriggerCapture(): Boolean = true
        override fun showShutterVisuals() {}
        override fun captureViewFinderSnapshot(): Bitmap? = null
        override fun showProcessingAnimation() {}
        override fun clearThumbnailPlaceholder() {}
        override fun updateHalfFrameUi(animate: Boolean) {}
        override fun triggerMotionPhotoSnapshot(timestamp: Long): kotlinx.coroutines.CompletableDeferred<Pair<String?, Long>>? = null
        override fun triggerHdrPlusBurst(
            sink: CaptureSink,
            isFrame1: Boolean,
            hfMetadata: HalfFrameManager.Metadata?,
            timing: StandardTimingTracker
        ) {
            recorded.add(isFrame1 to hfMetadata)
        }

        override fun triggerSinglePicture(
            sink: CaptureSink,
            isFrame1: Boolean,
            hfMetadata: HalfFrameManager.Metadata?,
            timing: StandardTimingTracker
        ) {
            recorded.add(isFrame1 to hfMetadata)
        }

        override fun triggerMultiCameraPicture(timing: StandardTimingTracker) {}
    }

    private fun writeTempJpeg(name: String, color: Int): File {
        val file = File(context.cacheDir, name)
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        bmp.recycle()
        return file
    }

    @Test
    fun frame2TriggersImmediatelyBeforeFrame1FileExistsOnDisk() {
        val recorded = mutableListOf<Pair<Boolean, HalfFrameManager.Metadata?>>()
        val coordinator = HalfFrameModeCoordinator(CaptureMode.HALF_FRAME_SBS, createFakeHost(recorded))

        val t1 = StandardTimingTracker(shutterClick = 1_700_000_001_000L)
        coordinator.onShutterTriggered(t1)

        assertEquals(1, recorded.size)
        val (f1Flag, f1Meta) = recorded[0]
        assertTrue(f1Flag)
        assertNotNull(f1Meta)
        assertNull(f1Meta!!.frame1BaseName)
        assertNotNull(f1Meta.groupId)
        assertNotNull(f1Meta.frame1TempPath)
        assertFalse("Frame 1 temp file should not exist yet", File(f1Meta.frame1TempPath!!).exists())
        assertTrue(HalfFrameStagingCoordinator.hasInFlight(HalfFrameSessionStore.PROFILE_HALF_SIDE, f1Meta.groupId))

        // Session read with strict=true must remain valid while Frame 1 is in flight
        val strictSession = sessionStore.readSession(strict = true, profile = HalfFrameSessionStore.PROFILE_HALF_SIDE)
        assertEquals(1, strictSession.step)
        assertEquals(f1Meta.groupId, strictSession.baseName)

        // Immediately tap shutter for Frame 2 before Frame 1 finishes staging
        val t2 = StandardTimingTracker(shutterClick = 1_700_000_002_000L)
        coordinator.onShutterTriggered(t2)

        assertEquals("Frame 2 must NOT be dropped while Frame 1 is still processing", 2, recorded.size)
        val (f2Flag, f2Meta) = recorded[1]
        assertFalse(f2Flag)
        assertNotNull(f2Meta)
        assertEquals(f1Meta.groupId, f2Meta!!.frame1BaseName)
        assertEquals(f1Meta.groupId, f2Meta.groupId)
        assertEquals(f1Meta.frame1TempPath, f2Meta.frame1TempPath)
        assertEquals(f1Meta.frame1TempDngPath, f2Meta.frame1TempDngPath)
        assertEquals(0, sessionStore.readSession(profile = HalfFrameSessionStore.PROFILE_HALF_SIDE).step)
    }

    @Test
    fun consecutivePairsUseDistinctTempFilesAndPair1CompletionDoesNotClobberPair2() {
        val recorded = mutableListOf<Pair<Boolean, HalfFrameManager.Metadata?>>()
        val coordinator = HalfFrameModeCoordinator(CaptureMode.HALF_FRAME_SBS, createFakeHost(recorded))

        // Capture Pair 1 (F1 + F2)
        coordinator.onShutterTriggered(StandardTimingTracker(shutterClick = 1_700_000_010_000L))
        coordinator.onShutterTriggered(StandardTimingTracker(shutterClick = 1_700_000_011_000L))
        // Immediately start Pair 2 (F1)
        coordinator.onShutterTriggered(StandardTimingTracker(shutterClick = 1_700_000_012_000L))

        assertEquals(3, recorded.size)
        val pair1F1 = recorded[0].second!!
        val pair1F2 = recorded[1].second!!
        val pair2F1 = recorded[2].second!!

        assertNotEquals(pair1F1.groupId, pair2F1.groupId)
        assertNotEquals(pair1F1.frame1TempPath, pair2F1.frame1TempPath)

        // Complete Pair 1 F1 & F2 in background
        val manager = HalfFrameManager(context)
        val jpg1 = writeTempJpeg("p1_f1.jpg", android.graphics.Color.RED)
        val jpg2 = writeTempJpeg("p1_f2.jpg", android.graphics.Color.BLUE)
        manager.handleCapture(jpg1.absolutePath, "${pair1F1.groupId}_HF1", isFastPath = false, metadata = pair1F1)
        val stitched = manager.handleCapture(jpg2.absolutePath, "${pair1F2.groupId}_HF2", isFastPath = false, metadata = pair1F2)
        assertNotNull(stitched)

        // Pair 2 session MUST remain intact at step 1!
        val activeSession = sessionStore.readSession(profile = HalfFrameSessionStore.PROFILE_HALF_SIDE)
        assertEquals(1, activeSession.step)
        assertEquals(pair2F1.groupId, activeSession.baseName)
        assertEquals(pair2F1.frame1TempPath, activeSession.tempPath)
    }

    @Test
    fun awaitFrame1SynchronizesStage2RaceAndRespectsCancelAndFail() = runBlocking {
        val profile = HalfFrameSessionStore.PROFILE_HALF_SIDE
        HalfFrameStagingCoordinator.registerFrame1(profile, "grp_ready")

        val waiter = async {
            HalfFrameStagingCoordinator.awaitFrame1(profile, "grp_ready", timeoutMs = 5_000L)
        }
        delay(30L)
        assertFalse(waiter.isCompleted)
        HalfFrameStagingCoordinator.completeFrame1(profile, "grp_ready")
        assertEquals(HalfFrameStagingCoordinator.StagingOutcome.READY, waiter.await())

        // Cancel mid-flight
        HalfFrameStagingCoordinator.registerFrame1(profile, "grp_cancel")
        val cancelWaiter = async {
            HalfFrameStagingCoordinator.awaitFrame1(profile, "grp_cancel", timeoutMs = 5_000L)
        }
        delay(30L)
        HalfFrameStagingCoordinator.cancelFrame1(profile, "grp_cancel")
        assertEquals(HalfFrameStagingCoordinator.StagingOutcome.CANCELLED, cancelWaiter.await())

        // Fail mid-flight
        HalfFrameStagingCoordinator.registerFrame1(profile, "grp_fail")
        val failWaiter = async {
            HalfFrameStagingCoordinator.awaitFrame1(profile, "grp_fail", timeoutMs = 5_000L)
        }
        delay(30L)
        HalfFrameStagingCoordinator.failFrame1(profile, "grp_fail")
        assertEquals(HalfFrameStagingCoordinator.StagingOutcome.FAILED, failWaiter.await())

        // No in-flight entry returns READY immediately (cross-process resume)
        assertEquals(
            HalfFrameStagingCoordinator.StagingOutcome.READY,
            HalfFrameStagingCoordinator.awaitFrame1(profile, "grp_unknown", timeoutMs = 100L)
        )
    }

    @Test
    fun longPressCancelsInFlightFrame1() {
        val recorded = mutableListOf<Pair<Boolean, HalfFrameManager.Metadata?>>()
        val coordinator = HalfFrameModeCoordinator(CaptureMode.HALF_FRAME_SBS, createFakeHost(recorded))

        coordinator.onShutterTriggered(StandardTimingTracker(shutterClick = 1_700_000_020_000L))
        val f1Meta = recorded[0].second!!
        assertTrue(HalfFrameStagingCoordinator.hasInFlight(HalfFrameSessionStore.PROFILE_HALF_SIDE, f1Meta.groupId))

        assertTrue(coordinator.onShutterLongPressed())
        assertEquals(0, sessionStore.readSession(profile = HalfFrameSessionStore.PROFILE_HALF_SIDE).step)
        assertFalse(HalfFrameStagingCoordinator.hasInFlight(HalfFrameSessionStore.PROFILE_HALF_SIDE, f1Meta.groupId))
        // Non-destructive check: reading twice still reports cancelled
        assertTrue(HalfFrameStagingCoordinator.isCancelled(HalfFrameSessionStore.PROFILE_HALF_SIDE, f1Meta.groupId!!))
        assertTrue(HalfFrameStagingCoordinator.isCancelled(HalfFrameSessionStore.PROFILE_HALF_SIDE, f1Meta.groupId!!))
    }

    @Test
    fun subSecondConsecutivePairsProduceUniqueGroupIdsAndPaths() {
        val recorded = mutableListOf<Pair<Boolean, HalfFrameManager.Metadata?>>()
        val coordinator = HalfFrameModeCoordinator(CaptureMode.HALF_FRAME_SBS, createFakeHost(recorded))

        val sameMs = 1_700_000_030_123L
        coordinator.onShutterTriggered(StandardTimingTracker(shutterClick = sameMs))
        coordinator.onShutterTriggered(StandardTimingTracker(shutterClick = sameMs))
        coordinator.onShutterTriggered(StandardTimingTracker(shutterClick = sameMs))

        assertEquals(3, recorded.size)
        val p1f1 = recorded[0].second!!
        val p1f2 = recorded[1].second!!
        val p2f1 = recorded[2].second!!
        assertEquals(p1f1.groupId, p1f2.frame1BaseName)
        assertNotEquals(p1f1.groupId, p2f1.groupId)
        assertNotEquals(p1f1.frame1TempPath, p2f1.frame1TempPath)
        assertNotEquals(p1f1.frame1TempDngPath, p2f1.frame1TempDngPath)
    }

    @Test
    fun awaitFrame1TimeoutClearsInFlightAndReturnsFailed() = runBlocking {
        val profile = HalfFrameSessionStore.PROFILE_HALF_SIDE
        HalfFrameStagingCoordinator.registerFrame1(profile, "grp_timeout")
        assertTrue(HalfFrameStagingCoordinator.hasInFlight(profile, "grp_timeout"))

        val outcome = HalfFrameStagingCoordinator.awaitFrame1(profile, "grp_timeout", timeoutMs = 40L)
        assertEquals(HalfFrameStagingCoordinator.StagingOutcome.FAILED, outcome)
        assertFalse(HalfFrameStagingCoordinator.hasInFlight(profile, "grp_timeout"))
    }

    @Test
    fun missingFrame1FallbackDoesNotClobberActivePair2() {
        val profile = HalfFrameSessionStore.PROFILE_HALF_SIDE
        val manager = HalfFrameManager(context)

        // Pair 2 Frame 1 is staged and active
        val pair2File = sessionStore.tempFileForGroup(profile, "pair2_grp")
        pair2File.writeBytes(byteArrayOf(1, 2, 3, 4))
        sessionStore.setBaseName("pair2_grp", profile)
        sessionStore.setTempPath(pair2File.absolutePath, profile)
        sessionStore.markStep(1, System.currentTimeMillis(), profile)

        // Pair 1 Frame 2 arrives with missing Frame 1 file
        val p1f2Jpg = writeTempJpeg("p1_f2_orphan.jpg", android.graphics.Color.GREEN)
        val orphanMeta = HalfFrameManager.Metadata(
            profile = profile,
            dateStamp = false,
            captureTimeMillis = System.currentTimeMillis(),
            frame1BaseName = "pair1_missing",
            frame1TempPath = sessionStore.tempFileForGroup(profile, "pair1_missing").absolutePath,
            groupId = "pair1_missing"
        )
        val result = manager.handleCapture(p1f2Jpg.absolutePath, "pair1_missing_HF2", isFastPath = false, metadata = orphanMeta)
        assertNull(result)

        // Pair 2 session and staged file MUST remain untouched
        val session = sessionStore.readSession(profile = profile)
        assertEquals(1, session.step)
        assertEquals("pair2_grp", session.baseName)
        assertEquals(pair2File.absolutePath, session.tempPath)
        assertTrue(pair2File.exists())
    }
}

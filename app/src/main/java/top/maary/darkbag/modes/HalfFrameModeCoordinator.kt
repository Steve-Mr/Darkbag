package top.maary.darkbag.modes

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import top.maary.darkbag.models.CaptureTimingMode
import top.maary.darkbag.models.StandardTimingTracker
import top.maary.darkbag.pipeline.sink.HalfFrameCacheSink
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.utils.HalfFrameManager
import top.maary.darkbag.utils.HalfFrameSessionStore
import top.maary.darkbag.utils.HalfFrameStagingCoordinator
import top.maary.darkbag.utils.ImageUtils
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.Random
import java.util.concurrent.atomic.AtomicLong

/**
 * 半格拍摄模式协调器。
 * 遵循半格模式的双帧契约状态机：
 * 帧 1：生成 group baseName，存入 SessionStore，标记 step=1，触发半格 UI 动画与动效，产物定向至本地磁盘暂存；
 * 帧 2：读取帧 1 暂存路径与参数，重置 step=0，触发全图拼接与排版，最终发布入库。
 */
class HalfFrameModeCoordinator(
    override val mode: CaptureMode,
    private val host: ModeExecutionContext
) : CaptureModeCoordinator {

    companion object {
        private const val FILENAME = "yyyyMMdd_HHmmss_SSS"
        private val groupIdLock = Any()
        private var lastTimestampBase: String = ""
        private val sameMsSeq = AtomicLong(0L)

        private fun generateUniqueGroupId(shutterClickMillis: Long): String {
            val base = ImageUtils.getBaseName(SimpleDateFormat(FILENAME, Locale.US).format(shutterClickMillis))
            return synchronized(groupIdLock) {
                if (base == lastTimestampBase) {
                    "${base}_${sameMsSeq.incrementAndGet()}"
                } else {
                    lastTimestampBase = base
                    sameMsSeq.set(0L)
                    base
                }
            }
        }
    }

    private val sessionStore = HalfFrameSessionStore(host.context)

    private val profile: String
        get() = if (mode == CaptureMode.HALF_FRAME_TB) {
            HalfFrameSessionStore.PROFILE_HALF_TOP
        } else {
            HalfFrameSessionStore.PROFILE_HALF_SIDE
        }

    override fun onActivated() {
        val layout = if (mode == CaptureMode.HALF_FRAME_TB) {
            PreferenceKeys.HALF_FRAME_LAYOUT_TB
        } else {
            PreferenceKeys.HALF_FRAME_LAYOUT_SBS
        }
        host.settingsRepository.edit {
            this[PreferenceKeys.HALF_FRAME_LAYOUT] = layout
            this[PreferenceKeys.ACTIVE_CAPTURE_MODE] = mode.key
            this[PreferenceKeys.HALF_FRAME_MODE] = true
        }
        host.updateHalfFrameUi(animate = false)
    }

    override fun onDeactivated() {
        // 模式切换时保留临时文件以便切回继续拍帧 2，但通知 UI 重置
        host.updateHalfFrameUi(animate = false)
    }

    override fun onShutterTriggered(timing: StandardTimingTracker) {
        if (!host.canTriggerCapture()) return

        // 立即截取取景器快照用于转场动效
        host.captureViewFinderSnapshot()

        val currentPrefs = host.settingsRepository.current()
        val currentSession = sessionStore.readSession(profile = profile)
        val step = currentSession.step

        val isFrame1 = step == 0
        val isFrame2 = step == 1

        val hfGroupId = if (isFrame2) {
            currentSession.baseName ?: generateUniqueGroupId(timing.shutterClick)
        } else {
            generateUniqueGroupId(timing.shutterClick)
        }

        var resolvedFlare = -1
        val flarePref = if (currentPrefs.halfFrameLightLeak) 0 else -1
        resolvedFlare = if (flarePref == 0) Random().nextInt(2) + 1 else flarePref

        val f1TempFile = if (isFrame1) {
            sessionStore.tempFileForGroup(profile, hfGroupId)
        } else {
            currentSession.tempPath?.let { java.io.File(it) }
                ?: sessionStore.tempFileForGroup(profile, hfGroupId)
        }
        val f1TempDngFile = if (isFrame1) {
            sessionStore.tempDngFileForGroup(profile, hfGroupId)
        } else {
            currentSession.tempDngPath?.let { java.io.File(it) }
                ?: sessionStore.tempDngFileForGroup(profile, hfGroupId)
        }

        // Start shutter capture animation before advancing the half-frame UI so the
        // sweeping highlight/progress animation stays on the active sub-bento slot.
        host.showShutterVisuals()

        if (isFrame1) {
            HalfFrameStagingCoordinator.registerFrame1(profile, hfGroupId)
            sessionStore.clearProfile(profile)
            sessionStore.setBaseName(hfGroupId, profile = profile)
            sessionStore.setTempPath(f1TempFile.absolutePath, profile = profile)
            sessionStore.setTempDngPath(f1TempDngFile.absolutePath, profile = profile)
            sessionStore.markStep(1, timing.shutterClick, profile = profile, flareType = resolvedFlare)
            host.updateHalfFrameUi(animate = true)
            host.showProcessingAnimation()
        }

        val sessionForMetadata = sessionStore.readSession(profile = profile)
        val hfMetadata = HalfFrameManager.Metadata(
            profile = profile,
            dateStamp = currentPrefs.halfFrameDateStamp,
            captureTimeMillis = timing.shutterClick,
            frame1BaseName = if (isFrame2) hfGroupId else null,
            frame1TempPath = f1TempFile.absolutePath,
            frame1CaptureTime = if (isFrame2) sessionForMetadata.captureTimeMillis else 0L,
            frame1DigitalGain = if (isFrame2) sessionForMetadata.digitalGain else 1.0f,
            flareType = if (isFrame2) sessionForMetadata.flareType else resolvedFlare,
            groupId = hfGroupId,
            frame1TempDngPath = f1TempDngFile.absolutePath
        )

        if (isFrame2) {
            sessionStore.markStep(0, profile = profile)
            host.updateHalfFrameUi(animate = true)
            host.showProcessingAnimation()
            host.clearThumbnailPlaceholder()
        }

        timing.captureMode = CaptureTimingMode.HALF_FRAME
        val sink = HalfFrameCacheSink()

        if (host.isHdrPlusEnabled && host.isRawSupported) {
            host.triggerHdrPlusBurst(
                sink = sink,
                isFrame1 = isFrame1,
                hfMetadata = hfMetadata,
                timing = timing
            )
        } else {
            host.triggerSinglePicture(
                sink = sink,
                isFrame1 = isFrame1,
                hfMetadata = hfMetadata,
                timing = timing
            )
        }
    }

    override fun onShutterLongPressed(): Boolean {
        val currentSession = sessionStore.readSession(profile = profile)
        if (currentSession.step == 1) {
            val groupId = currentSession.baseName
            val filesToDelete = mutableListOf<java.io.File>()
            if (groupId != null) {
                HalfFrameStagingCoordinator.cancelFrame1(profile, groupId)
                filesToDelete.add(sessionStore.tempFileForGroup(profile, groupId))
                filesToDelete.add(sessionStore.tempDngFileForGroup(profile, groupId))
            }
            currentSession.tempPath?.let { filesToDelete.add(java.io.File(it)) }
            currentSession.tempDngPath?.let { filesToDelete.add(java.io.File(it)) }
            filesToDelete.add(sessionStore.tempFileForProfile(profile))
            filesToDelete.add(sessionStore.tempDngFileForProfile(profile))

            sessionStore.clearProfile(profile)
            sessionStore.markStep(0, profile = profile)
            host.updateHalfFrameUi(animate = false)

            CoroutineScope(Dispatchers.IO).launch {
                filesToDelete.forEach { file ->
                    runCatching { file.delete() }
                }
            }
            return true
        }
        return false
    }

    override fun getEffectiveOrientation(deviceOrientationDegrees: Int): Int {
        val layout = host.settingsRepository.current().halfFrameLayout
        return if (layout == PreferenceKeys.HALF_FRAME_LAYOUT_TB) 270 else 0
    }

    override fun getShutterDotRotation(deviceOrientationDegrees: Int): Float {
        val layout = host.settingsRepository.current().halfFrameLayout
        return if (layout == PreferenceKeys.HALF_FRAME_LAYOUT_TB) {
            90f
        } else {
            0f
        }
    }

    override fun filterAvailableLenses(
        lenses: List<top.maary.darkbag.utils.LensInfo>,
        repoFacing: Int
    ): List<top.maary.darkbag.utils.LensInfo> {
        return lenses.filter { it.facing == repoFacing }.filter {
            !it.isZoomPreset || it.sensorId.contains("virtual-2x")
        }.filter {
            !it.sensorId.contains(top.maary.darkbag.utils.CameraRepository.VIRTUAL_TELE_2X_SUFFIX)
        }
    }

    override fun shouldHideGalleryThumbnail(): Boolean {
        return sessionStore.readSession(profile = profile).step == 1
    }

    override fun shouldClearThumbnailOnCapture(): Boolean {
        return sessionStore.readSession(profile = profile).step == 1
    }

    override fun keepsProcessingAnimationActive(): Boolean {
        return sessionStore.readSession(profile = profile).step == 1
    }
}

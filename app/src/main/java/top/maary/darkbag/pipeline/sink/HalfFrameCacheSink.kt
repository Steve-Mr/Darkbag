package top.maary.darkbag.pipeline.sink

import android.content.Context
import android.util.Log
import top.maary.darkbag.pipeline.model.CaptureTaskSpec
import top.maary.darkbag.utils.HalfFrameManager
import top.maary.darkbag.utils.HalfFrameSessionStore
import top.maary.darkbag.utils.HalfFrameStagingCoordinator
import top.maary.darkbag.utils.ImageSaver
import java.io.File

/**
 * 半格模式产物交付 Sink。
 * 遵循半格模式的双帧契约：
 * 帧 1：由 Native Stage 2 写入私有临时文件后截获并暂存，严格禁止向 MediaStore 写入任何公开记录；
 * 帧 2：结合帧 1 执行拼接，渲染排版与时间戳，最后统一发布入库。
 */
class HalfFrameCacheSink : CaptureSink {

    companion object {
        private const val TAG = "HalfFrameCacheSink"
    }

    override fun releasesForegroundOnImageExport(spec: CaptureTaskSpec, targets: SinkOutputTargets): Boolean = false

    override fun prepareTargets(context: Context, spec: CaptureTaskSpec): SinkOutputTargets {
        val hfManager = HalfFrameManager(context)
        val shouldSaveRaw = hfManager.saveRaw

        val dngPathToUse = if (spec.rawOutputType == 0 && spec.linearDngPath.endsWith("_linear.dng")) {
            spec.linearDngPath.removeSuffix("_linear.dng") + ".dng"
        } else {
            spec.linearDngPath
        }

        return SinkOutputTargets(
            outJpgFd = -1,
            // Both halves need a staged image even when normal captures are DNG-only.
            outJpgPath = spec.fullResJpgPath,
            outDngFd = -1,
            outDngPath = if (shouldSaveRaw) dngPathToUse else null
        )
    }

    override suspend fun onImageExported(
        context: Context,
        spec: CaptureTaskSpec,
        success: Boolean,
        outputPath: String?,
        outputFd: Int
    ) {
        // 半格模式单帧不直接发布 MediaStore，等待 onComplete 统一处理拼接
        Log.d(TAG, "Frame exported to staging cache: $outputPath (success=$success)")
    }

    override suspend fun onRawExported(
        context: Context,
        spec: CaptureTaskSpec,
        success: Boolean,
        outputPath: String?,
        outputFd: Int
    ) {
        // DNG 落盘至私有路径，等待 onComplete 存库
        Log.d(TAG, "Raw exported to staging cache: $outputPath (success=$success)")
    }

    override suspend fun onComplete(
        context: Context,
        spec: CaptureTaskSpec,
        jpgSuccess: Boolean,
        rawSuccess: Boolean
    ) {
        val hfManager = HalfFrameManager(context)
        val shouldSaveRaw = hfManager.saveRaw

        val dngPathToUse = if (spec.rawOutputType == 0 && spec.linearDngPath.endsWith("_linear.dng")) {
            spec.linearDngPath.removeSuffix("_linear.dng") + ".dng"
        } else {
            spec.linearDngPath
        }

        val hfMeta = spec.hfMetadata
        val partnerBaseName = hfMeta?.frame1BaseName
        val f1GroupId = if (hfMeta != null && partnerBaseName == null) hfMeta.groupId else null

        if (hfMeta != null && partnerBaseName != null) {
            val outcome = HalfFrameStagingCoordinator.awaitFrame1(hfMeta.profile, partnerBaseName)
            val stagedJpgExists = !hfMeta.frame1TempPath.isNullOrBlank() && File(hfMeta.frame1TempPath).let { it.exists() && it.length() > 0L }
            if (outcome == HalfFrameStagingCoordinator.StagingOutcome.CANCELLED ||
                (outcome == HalfFrameStagingCoordinator.StagingOutcome.FAILED && !stagedJpgExists)
            ) {
                Log.i(TAG, "Frame 2 skipped because Frame 1 $partnerBaseName outcome=$outcome")
                if (jpgSuccess) runCatching { File(spec.fullResJpgPath).delete() }
                if (shouldSaveRaw && rawSuccess) runCatching { File(dngPathToUse).delete() }
                if (outcome == HalfFrameStagingCoordinator.StagingOutcome.FAILED) {
                    val sessionStore = HalfFrameSessionStore(context)
                    if (sessionStore.readSession(profile = hfMeta.profile).baseName == partnerBaseName) {
                        sessionStore.clearProfile(hfMeta.profile)
                        top.maary.darkbag.processor.ColorProcessor.halfFrameFlow.tryEmit(0)
                    }
                }
                return
            }
        }

        if (hfMeta != null && f1GroupId != null && HalfFrameStagingCoordinator.isCancelled(hfMeta.profile, f1GroupId)) {
            Log.i(TAG, "Frame 1 $f1GroupId cancelled prior to staging")
            if (jpgSuccess) runCatching { File(spec.fullResJpgPath).delete() }
            if (shouldSaveRaw && rawSuccess) runCatching { File(dngPathToUse).delete() }
            return
        }

        var stagingSucceeded = false
        try {
            ImageSaver.saveProcessedImage(
                context = context,
                inputBitmap = null,
                bmpPath = if (jpgSuccess) spec.fullResJpgPath else null,
                rotationDegrees = 0,
                zoomFactor = spec.persistedZoomFactor,
                baseName = spec.baseName,
                linearDngPath = if (shouldSaveRaw && rawSuccess) dngPathToUse else null,
                saveJpg = jpgSuccess,
                saveRaw = shouldSaveRaw && rawSuccess,
                jpgFolderUri = spec.jpgFolderUri,
                rawFolderUri = spec.rawFolderUri,
                mirror = false,
                isFastPath = false,
                halfFrameMetadata = spec.hfMetadata,
                editConfig = spec.renderRecipe.editConfig,
                digitalGain = spec.renderRecipe.digitalGain,
                captureMetadata = spec.frameMetadata.captureMetadata,
                isAlreadyCropped = true,
                motionPhotoMp4Path = null, // 半格模式严格禁止动态照片
                motionPhotoStillPtsUs = 0L,
                captureTimestamp = spec.captureTimestampMillis
            )
            if (hfMeta != null && f1GroupId != null) {
                val targetFile = hfMeta.frame1TempPath?.let(::File)
                    ?: HalfFrameSessionStore(context).tempFileForGroup(hfMeta.profile, f1GroupId)
                stagingSucceeded = jpgSuccess &&
                    !HalfFrameStagingCoordinator.isCancelled(hfMeta.profile, f1GroupId) &&
                    targetFile.exists() &&
                    targetFile.length() > 0L
            } else {
                stagingSucceeded = jpgSuccess
            }
        } finally {
            if (hfMeta != null && f1GroupId != null) {
                if (stagingSucceeded) {
                    HalfFrameStagingCoordinator.completeFrame1(hfMeta.profile, f1GroupId)
                } else {
                    if (!HalfFrameStagingCoordinator.isCancelled(hfMeta.profile, f1GroupId)) {
                        HalfFrameStagingCoordinator.failFrame1(hfMeta.profile, f1GroupId)
                    }
                    val sessionStore = HalfFrameSessionStore(context)
                    if (sessionStore.readSession(profile = hfMeta.profile).baseName == f1GroupId) {
                        sessionStore.clearProfile(hfMeta.profile)
                        top.maary.darkbag.processor.ColorProcessor.halfFrameFlow.tryEmit(0)
                    }
                }
            }
        }
    }

    override suspend fun onError(context: Context, spec: CaptureTaskSpec, error: Throwable) {
        Log.e(TAG, "HalfFrameCacheSink encountered error for ${spec.taskId}", error)
        val hfMetadata = spec.hfMetadata ?: return
        try {
            val sessionStore = HalfFrameSessionStore(context)
            if (hfMetadata.frame1BaseName == null) {
                hfMetadata.groupId?.let { groupId ->
                    HalfFrameStagingCoordinator.failFrame1(hfMetadata.profile, groupId)
                }
                val currentSession = sessionStore.readSession(profile = hfMetadata.profile)
                if (hfMetadata.groupId == null || currentSession.baseName == hfMetadata.groupId) {
                    // Frame 1 failed: revert back to step 0 and clear staged session
                    sessionStore.clearProfile(hfMetadata.profile)
                    Log.i(TAG, "Reverted HalfFrame session step to 0 following Frame 1 failure")
                    top.maary.darkbag.processor.ColorProcessor.halfFrameFlow.tryEmit(0)
                }
            } else {
                // Frame 2 failed: only restore step to 1 if this exact pair is still active and Frame 1 is intact
                val currentSession = sessionStore.readSession(profile = hfMetadata.profile)
                val f1StillAvailable = HalfFrameStagingCoordinator.hasInFlight(hfMetadata.profile, hfMetadata.frame1BaseName) ||
                    (!hfMetadata.frame1TempPath.isNullOrBlank() && File(hfMetadata.frame1TempPath).exists())
                if (currentSession.step == 0 &&
                    (currentSession.baseName == null || currentSession.baseName == hfMetadata.frame1BaseName) &&
                    f1StillAvailable
                ) {
                    sessionStore.markStep(
                        step = 1,
                        captureTimeMillis = hfMetadata.frame1CaptureTime,
                        profile = hfMetadata.profile,
                        digitalGain = hfMetadata.frame1DigitalGain,
                        flareType = hfMetadata.flareType
                    )
                    sessionStore.setBaseName(hfMetadata.frame1BaseName, profile = hfMetadata.profile)
                    sessionStore.setTempPath(hfMetadata.frame1TempPath, profile = hfMetadata.profile)
                    sessionStore.setTempDngPath(hfMetadata.frame1TempDngPath, profile = hfMetadata.profile)
                    Log.i(TAG, "Restored HalfFrame session step to 1 following Frame 2 failure")
                    top.maary.darkbag.processor.ColorProcessor.halfFrameFlow.tryEmit(1)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to rollback HalfFrame session state", e)
        }
    }
}

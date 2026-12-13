package top.maary.darkbag.camera.dispatch

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.SurfaceTexture
import android.hardware.camera2.params.MeteringRectangle
import android.net.Uri
import android.os.Build
import android.util.Log
import android.view.TextureView
import android.view.View
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import top.maary.darkbag.R
import top.maary.darkbag.camera.ConcurrentFrontCameraManager
import top.maary.darkbag.camera.MultiCameraCaptureResult
import top.maary.darkbag.camera.MultiCameraManualConfig
import top.maary.darkbag.camera.delegate.CameraCoordinatorHost
import top.maary.darkbag.camera.delegate.CameraEnvironmentHost
import top.maary.darkbag.camera.delegate.CameraUiHost
import top.maary.darkbag.models.StandardTimingTracker
import top.maary.darkbag.processor.ColorProcessor
import top.maary.darkbag.processor.HdrPlusRequestManager
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.repository.SettingsRepository
import top.maary.darkbag.utils.DebugLogManager
import top.maary.darkbag.utils.ImageSaver
import top.maary.darkbag.utils.MultiCameraHelper
import java.io.File
import java.io.FileOutputStream

/**
 * Dispatcher managing multi-camera concurrent lens triggering,
 * concurrent front/back preview pipelines, and parallel frame persistence.
 */
class CameraMultiCaptureDispatcher(
    private val env: CameraEnvironmentHost,
    private val ui: CameraUiHost,
    private val coordinator: CameraCoordinatorHost
) {
    companion object {
        private const val TAG = "CameraMultiCapture"
    }

    fun takeMultiCameraPicture(timing: StandardTimingTracker? = null) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            env.runtimeState.isBurstActive = false
            env.cameraViewModel.setBurstActive(false)
            env.lifecycleScope.launch(Dispatchers.Main) { ui.resetBurstUi() }
            return
        }

        val manager = env.sessionArbiter.multiCameraManager ?: run {
            env.runtimeState.isBurstActive = false
            env.cameraViewModel.setBurstActive(false)
            env.lifecycleScope.launch(Dispatchers.Main) { ui.resetBurstUi() }
            return
        }

        ui.showShutterBlackout()
        HdrPlusRequestManager.onTaskStarted()
        ui.showProcessingAnimation()

        val orientation = coordinator.getCombinedOrientation()
        val saveRaw = SettingsRepository.getInstance(env.hostContext).current().multiCameraSaveRaw
        val primaryLens = manager.resolveActivePreviewLens()
        val isPrimaryRawSupported = if (primaryLens != null) manager.isRawSupportedForLens(primaryLens) else env.runtimeState.isRawSupported
        val isHdrPlusActive = env.isHdrPlusEnabled && isPrimaryRawSupported

        val manualConfig = MultiCameraManualConfig(
            isLinked = env.runtimeState.isMultiCameraManualLinked,
            isManualFocus = env.runtimeState.isManualFocus,
            focusDistance = env.runtimeState.currentFocusDistance,
            isManualIso = env.runtimeState.isManualIso,
            iso = env.runtimeState.currentIso,
            isManualShutter = env.runtimeState.isManualShutter,
            exposureTimeNanos = env.runtimeState.currentExposureTime,
            evIndex = env.runtimeState.effectiveEvIndex(),
            focusMeteringRegion = env.runtimeState.focusMeteringRegion,
            exposureMeteringRegion = env.runtimeState.exposureMeteringRegion
        )

        val frontJpegDeferred = CompletableDeferred<ByteArray?>()
        if (env.runtimeState.isFrontPipActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            env.sessionArbiter.concurrentFrontCameraManager?.captureFrontJpeg(orientation, manualConfig) { data ->
                frontJpegDeferred.complete(data)
            }
        } else {
            frontJpegDeferred.complete(null)
        }

        manager.captureMultiCamera(
            orientationDegrees = orientation,
            isHdrPlusActive = isHdrPlusActive,
            manualConfig = manualConfig,
            onResult = { result ->
                timing?.recordFrameArrival()
                timing?.recordShutterReady()
                env.lifecycleScope.launch(Dispatchers.Main) {
                    env.runtimeState.isBurstActive = false
                    env.cameraViewModel.setBurstActive(false)
                    ui.resetBurstUi()
                }
                env.lifecycleScope.launch(Dispatchers.IO) {
                    val frontJpeg = withTimeoutOrNull(2000L) { frontJpegDeferred.await() }
                    processAndSaveMultiCameraResult(result, saveRaw, frontJpeg, timing)
                }
            },
            onError = { errorMsg ->
                Log.e(TAG, "Multi-camera capture error: $errorMsg")
                HdrPlusRequestManager.onTaskFinished(foregroundAlreadyFinished = false)
                env.lifecycleScope.launch(Dispatchers.Main) {
                    ui.resetBurstUi()
                    ui.hideProcessingAnimation()
                    top.maary.darkbag.ui.DarkbagFeedback.showSnackbar(
                        ui.fragmentCameraBinding?.root,
                        env.hostContext.getString(R.string.error_multi_camera_capture_failed, errorMsg),
                        isError = true
                    )
                }
            }
        )
    }

    suspend fun processAndSaveMultiCameraResult(
        result: MultiCameraCaptureResult,
        saveRaw: Boolean,
        frontJpegData: ByteArray? = null,
        timing: StandardTimingTracker? = null
    ) {
        var foregroundFinished = false
        fun notifyForegroundFinished() {
            if (!foregroundFinished) {
                foregroundFinished = true
                HdrPlusRequestManager.onForegroundTaskFinished()
            }
        }

        try {
            val appContext = env.hostContext.applicationContext
            val settingsRepository = SettingsRepository.getInstance(appContext)
            val snapshot = settingsRepository.current()
            val jpgFolderUri = snapshot.jpgStorageUri
            val rawFolderUri = snapshot.rawStorageUri

            var primarySavedUri: Uri? = null

            val currentLog = env.runtimeState.effectiveTargetLog(snapshot.targetLog)
            val currentLut = env.runtimeState.effectiveActiveLut(snapshot.activeLut)
            val logIndex = PreferenceKeys.LOG_CURVES.indexOf(currentLog)
            val lutPath = if (currentLut != "None" && currentLut.isNotBlank()) {
                val f = File(env.lutManager.lutDir, currentLut)
                if (f.exists()) f.absolutePath else null
            } else null

            val presetAdj = env.runtimeState.effectivePresetAdjustments()
            val rawEngineMode = env.runtimeState.effectiveColorEngineMode(snapshot.colorEngineMode)
            val effectiveOpticalFinish = env.runtimeState.effectiveLutOpticalFinish(snapshot.lutOpticalFinishEnabled)
            val colorEngineMode = if (rawEngineMode == 4 || rawEngineMode == 5) {
                top.maary.darkbag.pipeline.model.DigitalFilmRecipe.resolveNativeColorEngineMode(effectiveOpticalFinish)
            } else {
                rawEngineMode
            }
            val effectiveFilmRecipe = env.runtimeState.effectiveDigitalFilmRecipe(snapshot.resolveDigitalFilmRecipe())
            val wbStrategy = env.runtimeState.effectiveWbMode(snapshot.wbStrategy)
            val wbTempOffset = env.runtimeState.effectiveWbTempOffset()
            val wbTintOffset = env.runtimeState.effectiveWbTintOffset()
            val currentEditConfig = top.maary.darkbag.models.EditConfig(
                log = currentLog,
                lut = currentLut,
                exposure = presetAdj?.exposure ?: 0f,
                contrast = presetAdj?.contrast ?: 0f,
                saturation = presetAdj?.saturation ?: 0f,
                highlights = presetAdj?.highlights ?: 0f,
                shadows = presetAdj?.shadows ?: 0f,
                whites = presetAdj?.whites ?: 0f,
                blacks = presetAdj?.blacks ?: 0f,
                colorEngineMode = colorEngineMode,
                digitalFilmRecipe = effectiveFilmRecipe,
                enableLutOpticalFinish = effectiveOpticalFinish,
                wbMode = wbStrategy,
                wbTempOffset = wbTempOffset,
                wbTintOffset = wbTintOffset,
                wbManualTempK = env.runtimeState.effectiveWbManualTempK()
            )

            for (frame in result.frames) {
                val frameBaseName = "${result.baseName}_MULTI_${frame.lens.name}"
                val frameGain = frame.digitalGain
                val frameEditConfig = if (frameGain > 0f && frameGain != 1.0f) {
                    currentEditConfig.copy(
                        exposure = currentEditConfig.exposure + kotlin.math.log2(frameGain),
                        digitalGain = 1.0f
                    )
                } else {
                    currentEditConfig.copy(digitalGain = 1.0f)
                }
                var jpgPathToSave: String? = null

                // 1. If we have a valid DNG, render it through ColorProcessor (LibRaw + LOG + 3D LUT + LensShading)
                if (frame.tempDngPath != null) {
                    val dngFile = File(frame.tempDngPath)
                    if (dngFile.exists() && dngFile.length() > 0) {
                        val dngBytes = dngFile.readBytes()
                        val renderedFile = File(appContext.cacheDir, "rendered_${frameBaseName}.jpg")
                        val ret = ColorProcessor.processRaw(
                            dngData = dngBytes,
                            targetLog = logIndex,
                            lutPath = lutPath,
                            exposure = currentEditConfig.exposure,
                            contrast = currentEditConfig.contrast,
                            saturation = currentEditConfig.saturation,
                            highlights = currentEditConfig.highlights,
                            shadows = currentEditConfig.shadows,
                            whites = currentEditConfig.whites,
                            blacks = currentEditConfig.blacks,
                            digitalGain = frame.digitalGain,
                            outputJpgPath = renderedFile.absolutePath,
                            outputTiffPath = null,
                            useGpu = true,
                            orientation = frame.orientation,
                            mirror = false,
                            outputBitmap = null,
                            downsampleFactor = 1,
                            zoomFactor = 1.0f,
                            metadata = frame.captureMetadata,
                            enableMemoryColor = false,
                            colorEngineMode = colorEngineMode,
                            lensShadingMap = frame.lensShadingMap,
                            lensShadingRows = frame.lensShadingRows,
                            lensShadingCols = frame.lensShadingCols,
                            wbParams = floatArrayOf(
                                wbStrategy.toFloat(),
                                wbTempOffset,
                                wbTintOffset,
                                currentEditConfig.wbManualTempK
                            ),
                            digitalFilmParams = effectiveFilmRecipe.toNativeFloatArray()
                        )
                        if (ret >= 0 && renderedFile.exists() && renderedFile.length() > 0) {
                            jpgPathToSave = renderedFile.absolutePath
                            Log.i(TAG, "ColorProcessor successfully rendered LOG/LUT JPEG for ${frame.lens.name}")
                        } else {
                            Log.w(TAG, "ColorProcessor failed with code $ret for ${frame.lens.name}, falling back to camera JPEG")
                        }
                    }
                }

                // 2. Fallback to native JPEG if ColorProcessor wasn't used or failed
                if (jpgPathToSave == null && frame.jpegData != null) {
                    val fallbackFile = File(appContext.cacheDir, "temp_${frameBaseName}.jpg")
                    FileOutputStream(fallbackFile).use { it.write(frame.jpegData) }
                    jpgPathToSave = fallbackFile.absolutePath
                }

                // 3. Save the final JPEG to MediaStore / storage folder
                if (jpgPathToSave != null) {
                    val savedUri = ImageSaver.saveProcessedImage(
                        context = appContext,
                        inputBitmap = null,
                        bmpPath = jpgPathToSave,
                        rotationDegrees = 0,
                        zoomFactor = 1.0f,
                        baseName = frameBaseName,
                        linearDngPath = null,
                        saveJpg = true,
                        saveRaw = false,
                        jpgFolderUri = jpgFolderUri,
                        editConfig = frameEditConfig,
                        captureMetadata = frame.captureMetadata
                    )
                    if (primarySavedUri == null && savedUri != null) {
                        primarySavedUri = savedUri
                        if (timing?.firstOutputWritten == 0L) {
                            timing.firstOutputWritten = System.currentTimeMillis()
                        }
                    }
                }

                // 4. Save RAW (DNG) if enabled by user
                if (saveRaw && frame.tempDngPath != null) {
                    ImageSaver.saveProcessedImage(
                        context = appContext,
                        inputBitmap = null,
                        bmpPath = null,
                        rotationDegrees = 0,
                        zoomFactor = 1.0f,
                        baseName = frameBaseName,
                        linearDngPath = frame.tempDngPath,
                        saveJpg = false,
                        saveRaw = true,
                        rawFolderUri = rawFolderUri,
                        editConfig = frameEditConfig,
                        captureMetadata = frame.captureMetadata
                    )
                } else if (!saveRaw && frame.tempDngPath != null) {
                    try { File(frame.tempDngPath).delete() } catch (e: Exception) {}
                }
            }

            // 5. Save Front PiP JPEG if captured
            if (frontJpegData != null) {
                val frontBaseName = "${result.baseName}_MULTI_Front"
                val frontFile = File(appContext.cacheDir, "temp_${frontBaseName}.jpg")
                FileOutputStream(frontFile).use { it.write(frontJpegData) }
                val frontUri = ImageSaver.saveProcessedImage(
                    context = appContext,
                    inputBitmap = null,
                    bmpPath = frontFile.absolutePath,
                    rotationDegrees = 0,
                    zoomFactor = 1.0f,
                    baseName = frontBaseName,
                    linearDngPath = null,
                    saveJpg = true,
                    saveRaw = false,
                    jpgFolderUri = jpgFolderUri,
                    editConfig = currentEditConfig,
                    captureMetadata = null
                )
                if (primarySavedUri == null && frontUri != null) {
                    primarySavedUri = frontUri
                    if (timing?.firstOutputWritten == 0L) {
                        timing.firstOutputWritten = System.currentTimeMillis()
                    }
                }
            }

            withContext(Dispatchers.Main) {
                if (primarySavedUri != null) {
                    env.imageRepository.invalidateCache()
                    val captureTimestamp = timing?.shutterClick?.takeIf { it > 0L } ?: System.currentTimeMillis()
                    if (ui.setGalleryThumbnail(primarySavedUri.toString(), captureTimestamp)) {
                        settingsRepository.setLastCaptureUri(primarySavedUri.toString())
                    }
                }
            }
            notifyForegroundFinished()

            if (timing?.firstOutputWritten == 0L) {
                timing.firstOutputWritten = System.currentTimeMillis()
            }
            timing?.taskCompleted = System.currentTimeMillis()
            timing?.let { t ->
                val report = t.buildSummaryReport()
                Log.i(TAG, report)
                DebugLogManager.addTimingReport(report)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error saving multi-camera result", e)
        } finally {
            if (!saveRaw) {
                for (frame in result.frames) {
                    frame.tempDngPath?.let { path ->
                        try { File(path).delete() } catch (ignored: Exception) {}
                    }
                }
            }
            HdrPlusRequestManager.onTaskFinished(foregroundAlreadyFinished = foregroundFinished)
            withContext(Dispatchers.Main) {
                ui.cameraUiContainerBinding?.cameraCaptureButton?.isEnabled = true
                ui.resetBurstUi()
                ui.hideProcessingAnimation()
            }
        }
    }

    fun toggleFrontPipInMultiCameraMode() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !MultiCameraHelper.isConcurrentFrontBackSupported(env.hostContext)) {
            top.maary.darkbag.ui.DarkbagFeedback.showSnackbar(
                ui.fragmentCameraBinding?.root,
                R.string.concurrent_front_camera_unsupported
            )
            return
        }

        val binding = ui.fragmentCameraBinding ?: return
        val pipContainer = binding.pipContainer
        val pipViewFinder = binding.pipViewFinder
        val switchBtn = ui.cameraUiContainerBinding?.cameraSwitchButtonAlt ?: return

        env.runtimeState.isFrontPipActive = !env.runtimeState.isFrontPipActive
        if (env.runtimeState.isFrontPipActive) {
            pipContainer.visibility = View.VISIBLE
            val onPrimary = MaterialColors.getColor(switchBtn, com.google.android.material.R.attr.colorOnPrimaryContainer)
            val primaryContainer = MaterialColors.getColor(switchBtn, com.google.android.material.R.attr.colorPrimaryContainer)
            switchBtn.iconTint = ColorStateList.valueOf(onPrimary)
            switchBtn.backgroundTintList = ColorStateList.valueOf(primaryContainer)

            if (env.sessionArbiter.concurrentFrontCameraManager == null) {
                env.sessionArbiter.concurrentFrontCameraManager = ConcurrentFrontCameraManager(
                    env.hostContext,
                    env.lifecycleScope
                ).apply {
                    onFailedListener = { error ->
                        env.lifecycleScope.launch(Dispatchers.Main) {
                            Log.e(TAG, "Front PiP camera failed: $error")
                            env.runtimeState.isFrontPipActive = false
                            pipContainer.visibility = View.GONE
                            val onSurface = MaterialColors.getColor(switchBtn, com.google.android.material.R.attr.colorOnSurface)
                            val surfaceContainer = MaterialColors.getColor(switchBtn, com.google.android.material.R.attr.colorSurfaceContainerHighest)
                            switchBtn.iconTint = ColorStateList.valueOf(onSurface)
                            switchBtn.backgroundTintList = ColorStateList.valueOf(surfaceContainer)
                            top.maary.darkbag.ui.DarkbagFeedback.showSnackbar(
                                ui.fragmentCameraBinding?.root,
                                R.string.concurrent_front_camera_unsupported
                            )
                        }
                    }
                }
            }

            if (pipViewFinder.isAvailable) {
                env.lifecycleScope.launch {
                    env.sessionArbiter.concurrentFrontCameraManager?.startFrontPreview(pipViewFinder)
                }
            } else {
                pipViewFinder.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                        env.lifecycleScope.launch {
                            env.sessionArbiter.concurrentFrontCameraManager?.startFrontPreview(pipViewFinder)
                        }
                    }
                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true
                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                }
            }
        } else {
            pipContainer.visibility = View.GONE
            val onSurface = MaterialColors.getColor(switchBtn, com.google.android.material.R.attr.colorOnSurface)
            val surfaceContainer = MaterialColors.getColor(switchBtn, com.google.android.material.R.attr.colorSurfaceContainerHighest)
            switchBtn.iconTint = ColorStateList.valueOf(onSurface)
            switchBtn.backgroundTintList = ColorStateList.valueOf(surfaceContainer)

            env.lifecycleScope.launch {
                env.sessionArbiter.concurrentFrontCameraManager?.stop()
            }
        }
        ui.updateProInfoBar()
    }
}

package top.maary.darkbag.viewer.strategy

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.View
import androidx.appcompat.widget.PopupMenu
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.maary.darkbag.R
import top.maary.darkbag.models.EditConfig
import top.maary.darkbag.models.ImageGroup
import top.maary.darkbag.models.toColorLook
import top.maary.darkbag.pipeline.darkroom.DarkroomRenderEngine
import top.maary.darkbag.pipeline.darkroom.model.DarkroomRenderSpec
import top.maary.darkbag.pipeline.darkroom.model.RenderOutputFormat
import top.maary.darkbag.pipeline.darkroom.sink.MediaStoreExportSink
import top.maary.darkbag.rawvideo.RawVideoNative
import top.maary.darkbag.rawvideo.renderFirstFrame
import top.maary.darkbag.rawvideo.toRawVideoHeader
import top.maary.darkbag.rawvideo.toRawVideoHeaderGrading
import top.maary.darkbag.repository.ImageRepository
import top.maary.darkbag.repository.SettingsRepository
import top.maary.darkbag.utils.HalfFrameManager

class MediaStoreViewerStrategy : ViewerMediaStrategy {

    companion object {
        private const val TAG = "MediaStoreViewerStrategy"
    }

    override val isGallerySupported: Boolean = true
    override val isSandbox: Boolean = false

    override suspend fun loadInitialGroups(
        context: Context,
        args: Bundle?,
        repository: ImageRepository
    ): List<ImageGroup>? {
        // MediaStore 数据集由 DarkroomGalleryViewModel 响应式流加载，此处返回 null
        return null
    }

    override suspend fun saveEdit(
        context: Context,
        group: ImageGroup,
        config: EditConfig,
        isReplacement: Boolean,
        repository: ImageRepository,
        cachedBytes1: ByteArray?,
        cachedBytes2: ByteArray?
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val finalConfig = config.copy(hfLayout = config.hfLayout ?: group.hfLayout)

            if (group.isRawVideo || group.rawVideoUri != null) {
                return@withContext saveRawVideoEdit(context, group, finalConfig, isReplacement, repository)
            }

            val jpgFolderUri = SettingsRepository.getInstance(context).current().jpgStorageUri

            val mediaStoreSink = MediaStoreExportSink(
                baseName = group.baseName,
                targetUri = if (isReplacement) group.jpgUri else null,
                isReplacement = isReplacement,
                jpgFolderUri = if (isReplacement) null else jpgFolderUri
            )

            val spec = DarkroomRenderSpec.fromImageGroup(
                context = context,
                group = group,
                editConfig = finalConfig,
                sink = mediaStoreSink,
                outputFormat = RenderOutputFormat.JPEG,
                cachedBytes1 = cachedBytes1,
                cachedBytes2 = cachedBytes2,
                downsampleHalfFrame = HalfFrameManager(context).downsample,
                repository = repository
            )

            val res = DarkroomRenderEngine.render(context, spec)
            res.success
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to save MediaStore edit", e)
            false
        }
    }

    private suspend fun saveRawVideoEdit(
        context: Context,
        group: ImageGroup,
        config: EditConfig,
        isReplacement: Boolean,
        repository: ImageRepository
    ): Boolean = withContext(Dispatchers.IO) {
        val rawVideoUri = group.rawVideoUri ?: return@withContext false
        try {
            val (log, lut) = config.toColorLook().toRawVideoHeader()
            val gradingMetadata = config.toRawVideoHeaderGrading()
            val updated = context.contentResolver.openFileDescriptor(rawVideoUri, "rw")?.use { fd ->
                RawVideoNative.nativeUpdateHeaderMetadata(
                    fd = fd.fd, activeLog = log, activeLut = lut,
                    exposure = config.exposure, contrast = config.contrast, saturation = config.saturation,
                    gradingMetadata = gradingMetadata
                )
            }
            if (updated != true) return@withContext false

            val jpgUri = group.jpgUri ?: return@withContext true
            val bitmap = context.contentResolver.openFileDescriptor(rawVideoUri, "r")?.use { fd ->
                val handle = RawVideoNative.nativeOpenReaderFd(fd.fd)
                if (handle == 0L) return@use null
                try {
                    RawVideoNative.readHeader(handle)?.renderFirstFrame(context, handle, config = config)
                } finally {
                    RawVideoNative.nativeCloseReader(handle)
                }
            } ?: return@withContext false

            try {
                val rootName = top.maary.darkbag.utils.DarkbagIdentity.prefixedBaseName(group.baseName)
                val baseName = if (isReplacement) rootName else {
                    val timestamp = java.text.SimpleDateFormat("yyyy-MM-dd-HH-mm-ss-SSS", java.util.Locale.US).format(java.util.Date())
                    "${rootName}_edited_$timestamp"
                }
                top.maary.darkbag.utils.ImageSaver.saveProcessedImage(
                    context = context,
                    inputBitmap = bitmap,
                    bmpPath = null,
                    rotationDegrees = 0, // The first frame is already rendered in the header's orientation.
                    zoomFactor = 1.0f,
                    baseName = baseName,
                    linearDngPath = null,
                    saveJpg = true,
                    saveRaw = false,
                    targetUri = if (isReplacement) jpgUri else null,
                    jpgFolderUri = if (isReplacement) null else SettingsRepository.getInstance(context).current().jpgStorageUri,
                    editConfig = config,
                    isAlreadyStitched = true,
                    captureMetadata = repository.getCaptureMetadata(jpgUri)
                ) != null
            } finally {
                bitmap.recycle()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save RAW video adjustments", e)
            false
        }
    }

    override suspend fun deleteImage(
        context: Context,
        group: ImageGroup,
        targetUris: List<Uri>?,
        deleteGroup: Boolean,
        repository: ImageRepository
    ): Boolean = withContext(Dispatchers.IO) {
        val urisToDelete = if (targetUris != null) {
            targetUris
        } else if (deleteGroup) {
            listOfNotNull(
                group.jpgUri,
                group.dngUri,
                group.dngUri1,
                group.dngUri2,
                group.rawVideoUri,
                group.mp4VideoUri,
                group.cinemaDngFirstFrameUri,
                group.cinemaDngAudioUri
            ) + group.derivativeJpgUris + group.derivativeMp4Uris + group.multiJpgUris + group.multiDngUris
        } else {
            listOfNotNull(group.firstAvailableUri)
        }

        var anyDeleted = false
        for (u in urisToDelete) {
            if (u.scheme == "content") {
                try {
                    val count = context.contentResolver.delete(u, null, null)
                    if (count > 0) anyDeleted = true
                } catch (e: Exception) {
                    Log.w(TAG, "ContentResolver delete failed for $u", e)
                }
            } else if (u.scheme == "file") {
                u.path?.let { p ->
                    val f = java.io.File(p)
                    if (f.exists() && f.delete()) anyDeleted = true
                }
            }
        }
        anyDeleted
    }

    override fun showSaveMenu(
        context: Context,
        anchor: View,
        currentGroup: ImageGroup,
        onAction: (ViewerSaveAction) -> Unit,
        onDismiss: () -> Unit
    ) {
        val items = listOf(
            top.maary.darkbag.viewer.chrome.BentoViewerActionMenu.ActionItem(
                id = 1,
                title = context.getString(R.string.save_replacement),
                iconRes = R.drawable.ic_save,
                role = top.maary.darkbag.viewer.chrome.BentoViewerActionMenu.Role.HERO_GRID,
                onClick = { onAction(ViewerSaveAction.SAVE_REPLACE) }
            ),
            top.maary.darkbag.viewer.chrome.BentoViewerActionMenu.ActionItem(
                id = 2,
                title = context.getString(R.string.save_as_new),
                iconRes = R.drawable.ic_save_as,
                role = top.maary.darkbag.viewer.chrome.BentoViewerActionMenu.Role.HERO_GRID,
                onClick = { onAction(ViewerSaveAction.SAVE_AS_NEW) }
            ),
            top.maary.darkbag.viewer.chrome.BentoViewerActionMenu.ActionItem(
                id = 3,
                title = context.getString(R.string.share_as_tiff),
                iconRes = R.drawable.ic_photo,
                role = top.maary.darkbag.viewer.chrome.BentoViewerActionMenu.Role.ROW,
                onClick = { onAction(ViewerSaveAction.SHARE_TIFF) }
            )
        )
        top.maary.darkbag.viewer.chrome.BentoViewerActionMenu(context, items, onDismiss).show(anchor)
    }

    override fun handleDiscard(
        currentGroup: ImageGroup,
        groups: List<ImageGroup>,
        args: Bundle?
    ): Boolean {
        // MediaStore 模式走标准的确认弹窗提示
        return false
    }
}

package top.maary.darkbag.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import top.maary.darkbag.provider.DarkbagDocumentsProvider
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.repository.SettingsRepository
import java.io.File
import java.io.FileOutputStream

class HalfFrameManager(private val context: Context) {
    private val settingsRepository = SettingsRepository.getInstance(context)
    private val sessionStore = HalfFrameSessionStore(context)

    data class Metadata(
        val profile: String,
        val dateStamp: Boolean,
        val captureTimeMillis: Long = System.currentTimeMillis(),
        val frame1BaseName: String? = null,
        val frame1TempPath: String? = null,
        val frame1CaptureTime: Long = 0L,
        val digitalGain: Float = 1.0f,
        val frame1DigitalGain: Float = 1.0f,
        val flareType: Int = -1,
        val groupId: String? = null,
        val frame1TempDngPath: String? = null
    )

    var step: Int
        get() = sessionStore.readSession().step
        set(value) = sessionStore.markStep(value)

    var tempPath: String?
        get() = sessionStore.readSession().tempPath
        set(value) = sessionStore.setTempPath(value)

    var frame1BaseName: String?
        get() = sessionStore.readSession().baseName
        set(value) = sessionStore.setBaseName(value)

    val isEnabled: Boolean
        get() = sessionStore.currentProfile() != HalfFrameSessionStore.PROFILE_NORMAL

    val layout: String
        get() = settingsRepository.current().halfFrameLayout

    val downsample: Boolean
        get() = settingsRepository.current().halfFrameDownsample

    val dateStamp: Boolean
        get() = settingsRepository.current().halfFrameDateStamp

    val lightLeak: Boolean
        get() = settingsRepository.current().halfFrameLightLeak

    val saveJpg: Boolean
        get() = true // Mandatory for half-frame mode

    val saveRaw: Boolean
        get() = settingsRepository.current().halfFrameSaveRaw

    /**
     * Handles the captured JPG.
     * @param currentJpgPath Path to the just-captured JPG.
     * @param baseName Unique ID for this capture.
     * @param isFastPath Whether this is a fast preview.
     * @param metadata Capture-time metadata (profile, dateStamp).
     * @return Path to the final stitched image if complete, null otherwise.
     */
    fun handleCapture(
        currentJpgPath: String,
        baseName: String,
        isFastPath: Boolean,
        metadata: Metadata? = null,
        digitalGain: Float = 1.0f
    ): String? {
        // If no metadata, it is strictly not a half-frame capture
        if (metadata == null) return currentJpgPath
        val activeProfile = metadata.profile
        if (activeProfile == HalfFrameSessionStore.PROFILE_NORMAL) return currentJpgPath

        val sessionBefore = sessionStore.readSession(profile = activeProfile)
        val isFrame2 = when {
            metadata.frame1BaseName != null -> true
            metadata.groupId != null -> false
            else -> sessionBefore.baseName != null && baseName != sessionBefore.baseName
        }

        if (!isFrame2) {
            val resolvedGroupId = metadata.groupId ?: baseName
            if (metadata.groupId != null && HalfFrameStagingCoordinator.isCancelled(activeProfile, metadata.groupId)) {
                Log.d(TAG, "Frame 1 cancelled before staging: ${metadata.groupId} in $activeProfile")
                return null
            }

            // This is Frame 1 (either Fast Path or HQ update)
            if (sessionBefore.baseName == null) {
                sessionStore.setBaseName(resolvedGroupId, activeProfile)
                Log.d(TAG, "Frame 1 Start: $resolvedGroupId in $activeProfile")
            } else {
                Log.d(TAG, "Frame 1 Update (HQ): $resolvedGroupId in $activeProfile")
            }

            // Save to deterministic per-group temp file (falls back to legacy profile path)
            val tempFile = metadata.frame1TempPath?.let(::File)
                ?: metadata.groupId?.let { sessionStore.tempFileForGroup(activeProfile, it) }
                ?: sessionStore.tempFileForProfile(activeProfile)
            File(currentJpgPath).copyTo(tempFile, overwrite = true)
            val activeSession = sessionStore.readSession(profile = activeProfile)
            if (activeSession.baseName == null || activeSession.baseName == resolvedGroupId) {
                sessionStore.setTempPath(tempFile.absolutePath, activeProfile)
            }

            // Store capture time and digital gain. Only update step on fast path to avoid race with frame 2
            if (isFastPath && (activeSession.baseName == null || activeSession.baseName == resolvedGroupId)) {
                sessionStore.markStep(1, metadata.captureTimeMillis, activeProfile, digitalGain = metadata.digitalGain)
            }

            return null
        } else {
            // This is Frame 2
            val session = sessionStore.readSession(profile = activeProfile)
            val partnerBaseName = metadata.frame1BaseName ?: session.baseName

            // Prioritize deterministic per-group / metadata-provided partner info; only fall back to
            // SessionStore when no newer pair has superseded partnerBaseName.
            val sameSession = session.baseName == null || session.baseName == partnerBaseName
            val firstPath = metadata.frame1TempPath?.takeIf { File(it).exists() }
                ?: partnerBaseName?.let { sessionStore.tempFileForGroup(activeProfile, it).takeIf(File::exists)?.absolutePath }
                ?: if (sameSession) session.tempPath else null
            val time1 = if (metadata.frame1CaptureTime > 0)
                metadata.frame1CaptureTime else session.captureTimeMillis
            val time2 = metadata.captureTimeMillis

            val dateStampEnabled = metadata.dateStamp
            val activeLayout = if (activeProfile == HalfFrameSessionStore.PROFILE_HALF_TOP)
                PreferenceKeys.HALF_FRAME_LAYOUT_TB else PreferenceKeys.HALF_FRAME_LAYOUT_SBS

            if (isFastPath) {
                // Perform fast stitching for immediate thumbnail feedback
                if (firstPath == null || !File(firstPath).exists()) {
                    Log.e(TAG, "First frame missing for fast stitch in $activeProfile (baseName: $baseName, partner: $partnerBaseName)")
                    return null
                }

                Log.d(TAG, "Frame 2 Fast: Stitching $partnerBaseName and $baseName in $activeProfile")
                val stitchedBitmap = HalfFrameUtils.stitchImages(firstPath, currentJpgPath, activeLayout, downsample)
                if (stitchedBitmap == null) return null

                val finalBitmap = HalfFrameUtils.addEffects(
                    stitchedBitmap, dateStampEnabled, lightLeak, activeLayout, time1, time2,
                    flareType = metadata.flareType
                )
                val stitchedFile = File(context.cacheDir, "stitched_hf_fast.jpg")
                FileOutputStream(stitchedFile).use { out ->
                    finalBitmap.compress(Bitmap.CompressFormat.JPEG, 70, out)
                }
                if (finalBitmap != stitchedBitmap) stitchedBitmap.recycle()
                finalBitmap.recycle()
                return stitchedFile.absolutePath
            } else {
                // HQ Path: Stitch!
                if (firstPath == null || !File(firstPath).exists()) {
                    Log.e(TAG, "First frame missing in $activeProfile for HQ (baseName: $baseName, partner: $partnerBaseName), keeping active session untouched")
                    if (session.baseName == null || session.baseName == partnerBaseName) {
                        sessionStore.setBaseName(baseName, activeProfile)
                        val tempFile = sessionStore.tempFileForGroup(activeProfile, baseName)
                        File(currentJpgPath).copyTo(tempFile, overwrite = true)
                        sessionStore.setTempPath(tempFile.absolutePath, activeProfile)
                        sessionStore.markStep(1, time2, activeProfile)
                    }
                    return null
                }

                Log.d(TAG, "Frame 2 HQ: Stitching $partnerBaseName and $baseName in $activeProfile")
                val stitchedBitmap = HalfFrameUtils.stitchImages(firstPath, currentJpgPath, activeLayout, downsample)
                if (stitchedBitmap == null) {
                    Log.e(TAG, "Stitching failed in $activeProfile")
                    return null
                }

                val finalBitmap = HalfFrameUtils.addEffects(
                    stitchedBitmap, dateStampEnabled, lightLeak, activeLayout, time1, time2,
                    flareType = metadata.flareType
                )
                val stitchedFile = File(context.cacheDir, "${partnerBaseName}_stitched.jpg")
                FileOutputStream(stitchedFile).use { out ->
                    finalBitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
                }

                if (finalBitmap != stitchedBitmap) stitchedBitmap.recycle()
                finalBitmap.recycle()

                // Cleanup staged Frame 1 file; only clear SessionStore if no newer pair has started
                File(firstPath).delete()
                val activeAfterStitch = sessionStore.readSession(profile = activeProfile)
                if (activeAfterStitch.baseName == null || activeAfterStitch.baseName == partnerBaseName) {
                    sessionStore.clearProfile(activeProfile)
                }
                return stitchedFile.absolutePath
            }
        }
    }

    /**
     * Gets a DocumentsProvider URI for the intermediate frame.
     */
    /**
     * Gets a DocumentsProvider URI for the intermediate frame.
     */
    fun getIntermediateUri(): Uri? {
        val path = tempPath ?: return null
        val file = File(path)
        if (!file.exists()) return null
        return DocumentsContract.buildDocumentUri(
            DarkbagDocumentsProvider.AUTHORITY,
            "${DarkbagDocumentsProvider.ROOT_ID_INTERMEDIATES}:${file.name}"
        )
    }

    companion object {
        private const val TAG = "HalfFrameManager"
    }
}

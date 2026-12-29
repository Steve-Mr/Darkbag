package top.maary.darkbag.fragments.settings

import top.maary.darkbag.models.ColorLook
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.core.graphics.ColorUtils
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.shape.ShapeAppearanceModel
import top.maary.darkbag.R
import top.maary.darkbag.databinding.FragmentSettingsBinding
import top.maary.darkbag.models.toColorLook
import top.maary.darkbag.modes.CaptureMode
import top.maary.darkbag.motionphoto.RawMotionQuality
import top.maary.darkbag.preset.BuiltInScenePresets
import top.maary.darkbag.repository.DarkbagPreferences
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.repository.ScenePresetRepository
import top.maary.darkbag.ui.CameraBentoDeckView
import top.maary.darkbag.ui.bento.BentoContainerRole
import top.maary.darkbag.utils.CameraRepository
import top.maary.darkbag.utils.DualLensPairPreference
import top.maary.darkbag.utils.LutManager
import top.maary.darkbag.utils.MultiCameraCountPreference
import top.maary.darkbag.utils.MultiCameraHelper
import top.maary.darkbag.viewmodel.CameraUiTier
import kotlin.math.roundToInt

/**
 * Delegate responsible for rendering DarkbagPreferences into Bento Matrix tiles,
 * switch controls, and expressive Material 3 card styling.
 */
class SettingsBentoDelegate(
    private val context: Context,
    private val cameraRepository: CameraRepository
) {
    var isRendering: Boolean = false
        private set

    fun renderPreferences(binding: FragmentSettingsBinding, state: DarkbagPreferences) {
        isRendering = true
        try {
            renderTelemetryTiles(binding, state)
            renderSwitchesAndCheckboxes(binding, state)
            renderStylingAndVisibility(binding, state)
        } finally {
            isRendering = false
        }
    }

    private fun renderTelemetryTiles(binding: FragmentSettingsBinding, state: DarkbagPreferences) {
        // 1. Default Lens
        val lenses = cameraRepository.getAllFocalLengthPresets()
        val currentLens = lenses.find { it.sensorId == state.defaultLensId }
            ?: lenses.find { it.multiplier in 0.95f..1.05f && !it.isZoomPreset }
            ?: lenses.firstOrNull()
        val currentLensIndex = lenses.indexOfFirst { it == currentLens }.coerceAtLeast(0)
        binding.btnMenuDefaultLens.bindValue(
            title = context.getString(R.string.pref_default_lens_label),
            value = currentLens?.name ?: "Wide (1.0x)",
            index = currentLensIndex,
            size = lenses.size,
            emphasized = true
        )

        // 2. Default Focal 1.0x
        val mainWide = cameraRepository.getMainWideLens()
        val presets1x = if (mainWide != null) cameraRepository.get1xPresets(mainWide) else emptyList()
        val baseFocalName = presets1x.firstOrNull()?.name ?: "24mm"
        val focalValue = state.defaultFocal1xName ?: baseFocalName
        val focalIndex = presets1x.indexOfFirst { it.name == focalValue }.coerceAtLeast(0)
        binding.btnMenuDefaultFocal1x.bindValue(
            title = context.getString(R.string.pref_default_focal_1x_label),
            value = focalValue,
            index = focalIndex,
            size = presets1x.size,
            emphasized = false
        )

        // 3. Color Look (unified with CameraFragment)
        val look = state.toColorLook()
        val lookValue = if (look is ColorLook.Standard) {
            ColorLook.Standard.engineDisplayName(look.engineMode)
        } else {
            look.toBentoBadge(context).compactValue
        }
        val (_, lutFileName) = look.toLegacyLogAndLut()
        val hasLut = look is ColorLook.LogLut && !lutFileName.isNullOrBlank() && !lutFileName.equals("None", ignoreCase = true)
        binding.btnMenuColorLook.showTrailingChevron = true
        binding.btnMenuColorLook.bindSwatch(look, category = context.getString(R.string.color_look_label), hasLut = hasLut)
        binding.btnMenuColorLook.text = lookValue
        binding.btnMenuColorLook.contentDescription = "${context.getString(R.string.color_look_label)}, $lookValue"
        binding.tvSettingsFormatJpgSub.text = lookValue

        // 4. LUT & Log Library Management
        val importedLutCount = LutManager(context).getLuts().size
        binding.btnManageLuts.bindValue(
            title = context.getString(R.string.pref_manage_luts_label),
            value = String.format(java.util.Locale.US, "%02d", importedLutCount),
            index = importedLutCount.coerceAtMost(4),
            size = 5,
            emphasized = importedLutCount > 0
        )
        binding.btnManageLuts.contentDescription = "${context.getString(R.string.pref_manage_luts_label)}, ${context.getString(R.string.pref_manage_luts_summary_format, importedLutCount)}"

        // 4a. Scene Presets Management Entry
        val presetRepo = ScenePresetRepository.getInstance(context)
        val activePreset = presetRepo.getActivePreset()
        val customPresetCount = presetRepo.getCustomPresets().size
        val presetSummary = activePreset?.resolveName(context)
            ?: String.format(java.util.Locale.US, "%02d", BuiltInScenePresets.ALL.size + customPresetCount)
        binding.btnManageScenePresets.bindValue(
            title = context.getString(R.string.pref_manage_presets_label),
            value = presetSummary,
            index = if (activePreset != null) 1 else 0,
            size = 2,
            emphasized = activePreset != null
        )

        // 4b. White Balance Strategy
        val wbDisplay = if (state.wbStrategy == PreferenceKeys.WB_STRATEGY_NEUTRAL) {
            context.getString(R.string.pref_wb_strategy_neutral)
        } else {
            context.getString(R.string.pref_wb_strategy_ambience)
        }
        binding.btnMenuWbStrategy.text = CameraBentoDeckView.formatProTelemetry(
            label = context.getString(R.string.pref_wb_strategy_label),
            value = wbDisplay,
            isTabActive = false,
            isValueManual = state.wbStrategy != PreferenceKeys.WB_STRATEGY_AMBIENCE,
            context = context,
            maxChars = 0
        )

        // 5. HDR+ Fusion Mode
        val fusionDisplay = when (state.hdrFusionMode) {
            PreferenceKeys.HDR_FUSION_SABRE -> context.getString(R.string.pref_fusion_sabre)
            PreferenceKeys.HDR_FUSION_SPATIAL_RCD -> context.getString(R.string.pref_fusion_spatial)
            PreferenceKeys.HDR_FUSION_CLASSIC -> context.getString(R.string.pref_fusion_classic)
            PreferenceKeys.HDR_FUSION_AUTO -> context.getString(R.string.pref_fusion_auto)
            else -> state.hdrFusionMode
        }
        binding.btnMenuHdrFusionMode.text = CameraBentoDeckView.formatProTelemetry(
            label = context.getString(R.string.pref_hdr_fusion_label),
            value = fusionDisplay,
            isTabActive = true,
            isValueManual = true,
            context = context
        )

        // 6. HDR+ Burst Frames
        val burstIndex = PreferenceKeys.BURST_SIZES.indexOf(state.hdrBurstCount.toString()).coerceAtLeast(0)
        binding.btnMenuHdrBurstMode.bindValue(
            title = context.getString(R.string.pref_burst_frames_label),
            value = context.getString(R.string.pref_burst_frames_count_format, state.hdrBurstCount.toString()),
            index = burstIndex,
            size = PreferenceKeys.BURST_SIZES.size,
            emphasized = false
        )

        // 7. HDR+ Underexposure
        val savedUe = state.hdrUnderexposureMode
        val displayUe = when {
            savedUe.endsWith("EV") -> savedUe
            savedUe == "Off" || savedUe.startsWith("Off") -> context.getString(R.string.pref_option_off)
            savedUe.startsWith("Dynamic") -> context.getString(R.string.pref_option_dynamic)
            else -> "$savedUe EV"
        }
        binding.btnMenuUnderexposureMode.text = CameraBentoDeckView.formatProTelemetry(
            label = context.getString(R.string.pref_underexposure_label),
            value = displayUe,
            isTabActive = false,
            isValueManual = savedUe != "Off",
            context = context
        )

        // 9. Antibanding Mode
        val abDisplay = when (state.antibandingMode) {
            "Auto" -> context.getString(R.string.pref_option_auto)
            "Off" -> context.getString(R.string.pref_option_off)
            else -> state.antibandingMode
        }
        binding.btnMenuAntibanding.text = CameraBentoDeckView.formatProTelemetry(
            label = context.getString(R.string.pref_antibanding_label),
            value = abDisplay,
            isTabActive = false,
            isValueManual = state.antibandingMode != "Off",
            context = context
        )

        // 10. Burst Strategy
        val bsDisplay = if (state.burstProcessingStrategy == PreferenceKeys.BURST_STRATEGY_BALANCED) {
            context.getString(R.string.pref_burst_strategy_balanced)
        } else {
            context.getString(R.string.pref_burst_strategy_rapid)
        }
        binding.btnMenuBurstProcessingStrategy.text = CameraBentoDeckView.formatProTelemetry(
            label = context.getString(R.string.pref_burst_strategy_label),
            value = bsDisplay,
            isTabActive = false,
            isValueManual = true,
            context = context
        )

        // 11. Shutter Long-Press
        val slpDisplay = when (state.shutterLongPressAction) {
            PreferenceKeys.SHUTTER_LONG_PRESS_MP4 -> context.getString(R.string.pref_shutter_action_mp4)
            PreferenceKeys.SHUTTER_LONG_PRESS_RAW_VIDEO -> context.getString(R.string.pref_shutter_action_raw_video)
            else -> context.getString(R.string.pref_option_disabled)
        }
        binding.btnMenuShutterLongPress.text = CameraBentoDeckView.formatProTelemetry(
            label = context.getString(R.string.pref_shutter_hold_label),
            value = slpDisplay,
            isTabActive = false,
            isValueManual = state.shutterLongPressAction != PreferenceKeys.SHUTTER_LONG_PRESS_DISABLED,
            context = context
        )

        // 11b. Volume Key Action
        val volDisplay = when (state.volumeKeyAction) {
            PreferenceKeys.VOLUME_KEY_ACTION_ZOOM -> context.getString(R.string.pref_volume_key_zoom)
            PreferenceKeys.VOLUME_KEY_ACTION_EV -> context.getString(R.string.pref_volume_key_ev)
            PreferenceKeys.VOLUME_KEY_ACTION_VOLUME -> context.getString(R.string.pref_volume_key_system)
            else -> context.getString(R.string.pref_volume_key_shutter)
        }
        binding.btnMenuVolumeKeyAction.text = CameraBentoDeckView.formatProTelemetry(
            label = context.getString(R.string.pref_volume_key_label),
            value = volDisplay,
            isTabActive = false,
            isValueManual = state.volumeKeyAction != PreferenceKeys.VOLUME_KEY_ACTION_VOLUME,
            context = context,
            maxChars = 0
        )

        val isVolumeZoom = state.volumeKeyAction == PreferenceKeys.VOLUME_KEY_ACTION_ZOOM
        binding.btnMenuVolumeKeyZoomStops.visibility = if (isVolumeZoom) View.VISIBLE else View.GONE
        if (isVolumeZoom) {
            val candidates = cameraRepository.getVolumeKeyZoomCandidates()
            val activeStops = top.maary.darkbag.utils.CameraRepository.resolveActiveVolumeKeyZoomStops(
                candidates = candidates,
                selectedSensorIds = state.volumeKeyZoomStops
            )
            val stopsDisplay = when {
                candidates.isEmpty() -> context.getString(R.string.pref_volume_key_zoom_stops_all_fallback)
                state.volumeKeyZoomStops.isEmpty() || activeStops.size == candidates.size ->
                    context.getString(R.string.pref_volume_key_zoom_stops_all, candidates.size)
                activeStops.size <= 4 -> activeStops.joinToString(" · ") { it.name }
                else -> context.getString(
                    R.string.pref_volume_key_zoom_stops_custom,
                    activeStops.size,
                    candidates.size
                )
            }
            binding.btnMenuVolumeKeyZoomStops.text = CameraBentoDeckView.formatProTelemetry(
                label = context.getString(R.string.pref_volume_key_zoom_stops_label),
                value = stopsDisplay,
                isTabActive = false,
                isValueManual = state.volumeKeyZoomStops.isNotEmpty() && activeStops.size < candidates.size,
                context = context,
                maxChars = 0
            )
        }

        // 12. RAW Video
        val shortRes = when {
            state.rawVideoResolution.contains("4K") -> "4K UHD"
            state.rawVideoResolution.contains("2K") -> "2K Open Gate"
            state.rawVideoResolution.contains("1080p") -> "1080p"
            else -> "Max Native"
        }
        binding.btnMenuRawVideo.text = CameraBentoDeckView.formatProTelemetry(
            label = context.getString(R.string.pref_raw_video_label),
            value = "${state.rawVideoFps} FPS · $shortRes",
            isTabActive = false,
            isValueManual = true,
            context = context
        )

        // 13. External Viewer
        val defaultEvName = context.getString(R.string.pref_external_viewer_default)
        val evName = state.externalViewerName ?: defaultEvName
        binding.btnMenuExternalViewer.text = CameraBentoDeckView.formatProTelemetry(
            label = context.getString(R.string.pref_external_viewer_label),
            value = evName,
            isTabActive = false,
            isValueManual = evName != defaultEvName,
            context = context,
            maxChars = 0
        )
        binding.btnMenuExternalViewer.visibility = if (state.useInternalViewer) View.GONE else View.VISIBLE

        // 14. DNG Compression & Format
        val compName = if (state.dngCompressionMode == 0) {
            context.getString(R.string.pref_dng_compress_lossless)
        } else {
            context.getString(R.string.pref_dng_compress_uncompressed)
        }
        binding.tvSettingsFormatRawSub.text = compName
        binding.btnMenuDngCompression.text = CameraBentoDeckView.formatProTelemetry(
            label = context.getString(R.string.pref_dng_compression_label),
            value = compName,
            isTabActive = true,
            isValueManual = true,
            context = context
        )

        val fmtName = if (state.rawOutputFormatIndex == 0) {
            context.getString(R.string.pref_cfa_bayer)
        } else {
            context.getString(R.string.pref_cfa_linear)
        }
        binding.btnMenuDngFormat.text = CameraBentoDeckView.formatProTelemetry(
            label = context.getString(R.string.pref_dng_format_label),
            value = fmtName,
            isTabActive = false,
            isValueManual = true,
            context = context
        )

        // 15. Multi-Camera Count & Dual Pair
        val countPref = MultiCameraCountPreference.fromKey(state.multiCameraCountPref)
        binding.btnMenuMultiCameraCount.text = CameraBentoDeckView.formatProTelemetry(
            label = context.getString(R.string.pref_multi_camera_count_label),
            value = countPref.getDisplayName(context),
            isTabActive = false,
            isValueManual = true,
            context = context
        )

        val pairPref = DualLensPairPreference.fromKey(state.multiCameraDualPair)
        binding.btnMenuMultiCameraDualPair.text = CameraBentoDeckView.formatProTelemetry(
            label = context.getString(R.string.pref_multi_camera_dual_pair_label),
            value = pairPref.getDisplayName(context),
            isTabActive = false,
            isValueManual = true,
            context = context
        )

        // 16. RAW Motion Photo Quality
        val quality = RawMotionQuality.fromMode(state.expRawMotionPhotoQuality)
        binding.btnMenuRawMotionQuality.text = CameraBentoDeckView.formatProTelemetry(
            label = context.getString(R.string.settings_exp_raw_motion_quality_title),
            value = quality.getTitle(context),
            isTabActive = false,
            isValueManual = true,
            context = context,
            maxChars = 0
        )
    }

    private fun renderSwitchesAndCheckboxes(binding: FragmentSettingsBinding, state: DarkbagPreferences) {
        binding.switchLivePreview.isChecked = state.enableLutPreview
        binding.cbSaveJpg.isChecked = state.saveJpg
        binding.cbSaveRaw.isChecked = state.saveRaw
        binding.switchMotionPhoto.setCompactTile(state.motionPhotoEnabled)
        binding.switchMotionPhoto.isChecked = state.motionPhotoEnabled
        binding.switchMotionPhotoAudio.isChecked = state.motionPhotoAudioEnabled
        binding.switchMotionPhotoAudio.visibility = if (state.motionPhotoEnabled) View.VISIBLE else View.GONE
        binding.switchMirrorFront.isChecked = state.mirrorFrontCamera
        binding.switchHdrPlusOis.isChecked = state.hdrPlusOis
        binding.switchUseInternalViewer.isChecked = state.useInternalViewer
        binding.switchForce60fps.isChecked = state.force60Fps
        binding.switchExpMulticamColorHarmonization.isChecked = state.expMultiCamColorHarmonization
        binding.switchExpRawMotionPhoto.isChecked = state.expRawMotionPhoto
        binding.switchExpSabreTuning.isChecked = state.expSabreTuningEnabled
        binding.switchZsl.isChecked = state.zslEnabled
        binding.switchZslAdaptive.isChecked = state.zslAdaptive
        binding.switchZslLazyRing.isChecked = state.zslLazyRing

        // Half Frame
        binding.switchHalfFrameMode.isChecked = state.halfFrameMode
        binding.layoutHalfFrameOptions.visibility = if (state.halfFrameMode) View.VISIBLE else View.GONE
        binding.switchHalfFrameDownsample.isChecked = state.halfFrameDownsample
        binding.switchHalfFrameDateStamp.isChecked = state.halfFrameDateStamp
        binding.switchHalfFrameLightLeak.isChecked = state.halfFrameLightLeak
        binding.cbHfSaveRaw.isChecked = state.halfFrameSaveRaw
        styleHalfFrameRawTile(binding, state.halfFrameSaveRaw)

        // Multi Camera
        binding.switchMultiCameraForceEnable.isChecked = state.multiCameraForceEnable
        binding.switchMultiCameraMode.isChecked = state.multiCameraModeEnabled
        binding.cbMultiCameraSaveRaw.isChecked = state.multiCameraSaveRaw
    }

    private fun renderStylingAndVisibility(binding: FragmentSettingsBinding, state: DarkbagPreferences) {
        // Multi-Camera visibility
        val mcEnabled = state.multiCameraModeEnabled
        val nativeSupported = MultiCameraHelper.isMultiCameraSupported(context, forceEnable = false)
        binding.switchMultiCameraForceEnable.visibility = if (nativeSupported) View.GONE else View.VISIBLE
        if (mcEnabled) {
            binding.layoutMultiCameraOptions.visibility = View.VISIBLE
            binding.btnMenuMultiCameraCount.visibility = View.VISIBLE
            binding.btnMenuMultiCameraDualPair.visibility = if (state.multiCameraCountPref == MultiCameraCountPreference.DUAL.key) View.VISIBLE else View.GONE
            binding.tileMultiCameraSaveRaw.visibility = View.VISIBLE
        } else {
            binding.layoutMultiCameraOptions.visibility = View.GONE
        }
        updateMultiCameraCardStyling(binding, mcEnabled, animated = false)

        // Storage visibility & paths
        binding.layoutExpRawMotionOptions.visibility = if (state.expRawMotionPhoto) View.VISIBLE else View.GONE
        bindSabreTuningSection(binding, state.toSabreTuningConfig())
        binding.layoutJpgStorage.visibility = if (state.saveJpg) View.VISIBLE else View.GONE
        binding.layoutRawStorage.visibility = if (state.saveRaw) View.VISIBLE else View.GONE
        binding.rowDngEncoding.visibility = if (state.saveRaw) View.VISIBLE else View.GONE
        binding.btnMenuDngCompression.visibility = if (state.saveRaw) View.VISIBLE else View.GONE
        binding.btnMenuDngFormat.visibility = if (state.saveRaw) View.VISIBLE else View.GONE
        val defaultPath = context.getString(R.string.pref_storage_default_path)
        binding.tvJpgPath.text = state.jpgStorageUriName ?: defaultPath
        binding.tvRawPath.text = state.rawStorageUriName ?: defaultPath

        // Format card constraints & styling
        val requiresJpg = state.toColorLook().requiresJpgOutput
        if (requiresJpg) {
            binding.cbSaveJpg.isEnabled = false
            binding.cbSaveRaw.isEnabled = true
        } else {
            val count = (if (state.saveJpg) 1 else 0) + (if (state.saveRaw) 1 else 0)
            binding.cbSaveJpg.isEnabled = !(state.saveJpg && count == 1)
            binding.cbSaveRaw.isEnabled = !(state.saveRaw && count == 1)
        }
        updateSaveFormatCardStyling(binding, state.saveJpg, state.saveRaw)

        // Half frame card styling
        updateHalfFrameCardStyling(binding, state.halfFrameMode, animated = false)

        // Startup Cards styling
        updateStartupCards(binding, state.defaultStartupPage, state.enableCamera, state.enablePlayground)

        // UI Tier buttons
        syncTierSelection(binding, state.uiTier)

        // Debug section
        binding.sectionDebug.visibility = if (state.debugEnabled) View.VISIBLE else View.GONE
        val zslSubVisibility = if (state.zslEnabled) View.VISIBLE else View.GONE
        binding.switchZslAdaptive.visibility = zslSubVisibility
        binding.switchZslLazyRing.visibility = zslSubVisibility
        binding.cardZslDebug.visibility = zslSubVisibility

        val isArmed = renderZslBadgeAndContainer(binding, state)

        binding.tvZslStatus.text = CameraBentoDeckView.formatProTelemetry(
            label = context.getString(R.string.zsl_status_label),
            value = zslStatusValue(state),
            isTabActive = false,
            isValueManual = isArmed,
            context = context,
            maxChars = 0
        )
    }

    private fun renderZslBadgeAndContainer(binding: FragmentSettingsBinding, state: DarkbagPreferences): Boolean {
        val colorSecondary = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorSecondary, Color.GRAY)
        val colorTertiary = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorTertiary, Color.WHITE)
        val colorError = MaterialColors.getColor(binding.root, androidx.appcompat.R.attr.colorError, Color.RED)
        val colorOnSurfaceVariant = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY)
        val colorOnTertiaryContainer = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnTertiaryContainer, Color.WHITE)
        val density = context.resources.displayMetrics.density
        val stroke1_5dp = (1.5f * density).roundToInt()

        if (!state.zslEnabled) {
            binding.badgeZslStatus.text = context.getString(R.string.badge_zsl_off)
            binding.badgeZslStatus.setBackgroundResource(R.drawable.bg_bento_badge_secondary)
            binding.badgeZslStatus.setTextColor(colorSecondary)
            binding.cardTrayExpZsl.setContainerRole(BentoContainerRole.SURFACE_CONTAINER_HIGH, animated = false)
            binding.cardTrayExpZsl.strokeWidth = 0
            binding.txtTitleExpZsl.setTextColor(colorOnSurfaceVariant)
            binding.switchZslAdaptive.isEnabled = true
            binding.switchZslLazyRing.isEnabled = true
            return false
        }

        val activeMode = CaptureMode.fromKey(state.activeCaptureMode)
        val is60FpsConflict = state.force60Fps
        val isHdrUnsupported = !is60FpsConflict && state.hdrPlusEnabled && state.zslReason == "hdr_unsupported"
        val isArmed = !is60FpsConflict && !isHdrUnsupported && (state.zslRoute == "raw_ring")
        val isUnavailable = !is60FpsConflict && !isHdrUnsupported && (state.zslRoute != "raw_ring")

        when {
            is60FpsConflict -> {
                binding.badgeZslStatus.text = context.getString(R.string.badge_zsl_conflict)
                binding.badgeZslStatus.setBackgroundResource(R.drawable.bg_bento_badge_error)
                binding.badgeZslStatus.setTextColor(colorError)
                binding.cardTrayExpZsl.setContainerRole(BentoContainerRole.SURFACE_CONTAINER_HIGH, animated = false)
                binding.cardTrayExpZsl.strokeColor = colorError
                binding.cardTrayExpZsl.strokeWidth = stroke1_5dp
                binding.txtTitleExpZsl.setTextColor(colorError)
                binding.switchZslAdaptive.isEnabled = false
                binding.switchZslLazyRing.isEnabled = false
            }

            isHdrUnsupported -> {
                binding.badgeZslStatus.text = context.getString(R.string.badge_zsl_hdr_incompat)
                binding.badgeZslStatus.setBackgroundResource(R.drawable.bg_bento_badge_error)
                binding.badgeZslStatus.setTextColor(colorError)
                binding.cardTrayExpZsl.setContainerRole(BentoContainerRole.SURFACE_CONTAINER_HIGH, animated = false)
                binding.cardTrayExpZsl.strokeColor = colorError
                binding.cardTrayExpZsl.strokeWidth = stroke1_5dp
                binding.txtTitleExpZsl.setTextColor(colorError)
                binding.switchZslAdaptive.isEnabled = false
                binding.switchZslLazyRing.isEnabled = false
            }

            isUnavailable -> {
                binding.badgeZslStatus.text = context.getString(R.string.badge_zsl_unavailable)
                binding.badgeZslStatus.setBackgroundResource(R.drawable.bg_bento_badge_secondary)
                binding.badgeZslStatus.setTextColor(colorSecondary)
                binding.cardTrayExpZsl.setContainerRole(BentoContainerRole.SURFACE_CONTAINER_HIGH, animated = false)
                binding.cardTrayExpZsl.strokeWidth = 0
                binding.txtTitleExpZsl.setTextColor(colorOnSurfaceVariant)
                binding.switchZslAdaptive.isEnabled = false
                binding.switchZslLazyRing.isEnabled = false
            }

            isArmed -> {
                val colorOnTertiary = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnTertiary, Color.WHITE)
                binding.badgeZslStatus.text = context.getString(R.string.badge_zsl_armed)
                binding.badgeZslStatus.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 999f * density
                    setColor(colorTertiary)
                }
                binding.badgeZslStatus.setTextColor(colorOnTertiary)
                binding.cardTrayExpZsl.setContainerRole(BentoContainerRole.TERTIARY_CONTAINER, animated = false)
                binding.cardTrayExpZsl.strokeWidth = 0
                binding.txtTitleExpZsl.setTextColor(colorOnTertiaryContainer)
                binding.switchZslAdaptive.isEnabled = true
                binding.switchZslLazyRing.isEnabled = true
            }
        }
        return isArmed
    }

    private fun zslStatusValue(state: DarkbagPreferences): String {
        if (!state.zslEnabled) return context.getString(R.string.zsl_status_off)
        if (state.force60Fps) {
            return context.getString(R.string.zsl_status_inactive_60fps)
        }
        val activeMode = CaptureMode.fromKey(state.activeCaptureMode)
        val isMultiCam = state.multiCameraModeEnabled && (activeMode == CaptureMode.MULTI_CAMERA)
        return when (state.zslRoute) {
            "raw_ring" -> when {
                state.hdrPlusEnabled && state.zslReason == "hdr_unsupported" ->
                    context.getString(R.string.zsl_status_inactive_hdr)

                isMultiCam -> {
                    if (state.hdrPlusEnabled) {
                        context.getString(R.string.zsl_status_multicam_limited)
                    } else {
                        context.getString(R.string.zsl_status_multicam_single)
                    }
                }

                state.hdrPlusEnabled -> {
                    val preRoll = minOf(state.hdrBurstCount, 8)
                    val baseHdr = context.getString(
                        R.string.zsl_status_hdr_format,
                        preRoll,
                        state.hdrBurstCount
                    )
                    val evIndicator = formatUnderexposureEv(state.hdrUnderexposureMode)
                    if (evIndicator.isNotEmpty()) {
                        "$baseHdr · $evIndicator"
                    } else {
                        baseHdr
                    }
                }

                else -> context.getString(R.string.zsl_status_single_format, 3)
            }

            "reprocess_raw" -> context.getString(R.string.zsl_status_reprocess)
            else -> context.getString(R.string.zsl_status_unavailable)
        }
    }

    private fun bindSabreTuningSection(
        binding: FragmentSettingsBinding,
        config: top.maary.darkbag.models.SabreTuningConfig
    ) {
        val enabled = config.enabled
        binding.layoutExpSabreOptions.visibility = if (enabled) View.VISIBLE else View.GONE
        binding.cardTrayExpSabre.setContainerRole(
            if (enabled) BentoContainerRole.TERTIARY_CONTAINER else BentoContainerRole.SURFACE_CONTAINER_HIGH,
            animated = false
        )
        val colorOnTertiaryContainer = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnTertiaryContainer, Color.BLACK)
        val colorOnSurfaceVariant = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY)
        binding.txtTitleExpSabre.setTextColor(if (enabled) colorOnTertiaryContainer else colorOnSurfaceVariant)
        if (!enabled) return

        val colorSurface = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorSurface, Color.WHITE)
        val colorOnSurface = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
        val colorPrimary = MaterialColors.getColor(binding.root, android.R.attr.colorPrimary, Color.BLACK)
        val colorOnPrimary = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnPrimary, Color.WHITE)
        val stroke1_5dp = (1.5f * context.resources.displayMetrics.density).toInt()
        val presetMatches = { preset: top.maary.darkbag.models.SabreTuningConfig ->
            kotlin.math.abs(config.sharpenStrength - preset.sharpenStrength) < 0.001f &&
                kotlin.math.abs(config.coringThreshold - preset.coringThreshold) < 0.001f &&
                kotlin.math.abs(config.kernelScale - preset.kernelScale) < 0.001f &&
                kotlin.math.abs(config.motionStrictness - preset.motionStrictness) < 0.001f &&
                kotlin.math.abs(config.dynamicUnderexposureMaxEv - preset.dynamicUnderexposureMaxEv) < 0.001f
        }
        fun stylePreset(btn: com.google.android.material.button.MaterialButton, selected: Boolean) {
            btn.isSelected = selected
            btn.backgroundTintList = ColorStateList.valueOf(if (selected) colorPrimary else colorSurface)
            btn.setTextColor(if (selected) colorOnPrimary else colorOnSurface)
            btn.strokeWidth = 0
        }
        stylePreset(binding.btnSabrePresetNatural, presetMatches(top.maary.darkbag.models.SabreTuningConfig.PRESET_NATURAL_RAW))
        stylePreset(binding.btnSabrePresetBalanced, presetMatches(top.maary.darkbag.models.SabreTuningConfig.PRESET_BALANCED))
        stylePreset(binding.btnSabrePresetDetail, presetMatches(top.maary.darkbag.models.SabreTuningConfig.PRESET_DETAIL))

        val sharpenOptions = top.maary.darkbag.models.SabreTuningConfig.SHARPEN_OPTIONS
        val sharpenIdx = sharpenOptions.indices.minByOrNull { kotlin.math.abs(sharpenOptions[it] - config.sharpenStrength) } ?: 0
        val sharpenValue = if (config.sharpenStrength <= 0.001f) {
            context.getString(R.string.pref_option_off)
        } else {
            String.format(java.util.Locale.US, "%.2f", config.sharpenStrength)
        }
        binding.btnMenuSabreSharpen.bindValue(
            title = context.getString(R.string.pref_sabre_sharpen_label),
            value = sharpenValue,
            index = sharpenIdx,
            size = sharpenOptions.size,
            emphasized = kotlin.math.abs(config.sharpenStrength - top.maary.darkbag.models.SabreTuningConfig.DEFAULT_SHARPEN_STRENGTH) > 0.001f
        )

        val coringOptions = top.maary.darkbag.models.SabreTuningConfig.CORING_OPTIONS
        val coringIdx = coringOptions.indices.minByOrNull { kotlin.math.abs(coringOptions[it] - config.coringThreshold) } ?: 0
        binding.btnMenuSabreCoring.bindValue(
            title = context.getString(R.string.pref_sabre_coring_label),
            value = String.format(java.util.Locale.US, "%.1fσ", config.coringThreshold),
            index = coringIdx,
            size = coringOptions.size,
            emphasized = kotlin.math.abs(config.coringThreshold - top.maary.darkbag.models.SabreTuningConfig.DEFAULT_CORING_THRESHOLD) > 0.001f
        )

        val kernelOptions = top.maary.darkbag.models.SabreTuningConfig.KERNEL_SCALE_OPTIONS
        val kernelIdx = kernelOptions.indices.minByOrNull { kotlin.math.abs(kernelOptions[it] - config.kernelScale) } ?: 0
        binding.btnMenuSabreKernel.bindValue(
            title = context.getString(R.string.pref_sabre_kernel_label),
            value = String.format(java.util.Locale.US, "%.2f×", config.kernelScale),
            index = kernelIdx,
            size = kernelOptions.size,
            emphasized = kotlin.math.abs(config.kernelScale - top.maary.darkbag.models.SabreTuningConfig.DEFAULT_KERNEL_SCALE) > 0.001f
        )

        val motionOptions = top.maary.darkbag.models.SabreTuningConfig.MOTION_STRICTNESS_OPTIONS
        val motionIdx = motionOptions.indices.minByOrNull { kotlin.math.abs(motionOptions[it] - config.motionStrictness) } ?: 0
        binding.btnMenuSabreMotion.bindValue(
            title = context.getString(R.string.pref_sabre_motion_label),
            value = String.format(java.util.Locale.US, "%.2f×", config.motionStrictness),
            index = motionIdx,
            size = motionOptions.size,
            emphasized = kotlin.math.abs(config.motionStrictness - top.maary.darkbag.models.SabreTuningConfig.DEFAULT_MOTION_STRICTNESS) > 0.001f
        )

        val ueCapOptions = top.maary.darkbag.models.SabreTuningConfig.DYNAMIC_UE_CAP_OPTIONS
        val ueCapIdx = ueCapOptions.indices.minByOrNull { kotlin.math.abs(ueCapOptions[it] - config.dynamicUnderexposureMaxEv) } ?: 0
        val ueCapValue = if (config.dynamicUnderexposureMaxEv >= 0f) {
            context.getString(R.string.pref_option_auto)
        } else {
            String.format(java.util.Locale.US, "%.1f EV", config.dynamicUnderexposureMaxEv)
        }
        binding.btnMenuSabreUeCap.bindValue(
            title = context.getString(R.string.pref_sabre_ue_cap_label),
            value = ueCapValue,
            index = ueCapIdx,
            size = ueCapOptions.size,
            emphasized = config.dynamicUnderexposureMaxEv < 0f
        )
    }

    private fun formatUnderexposureEv(mode: String): String {
        return when {
            mode.startsWith("Dynamic") -> "-1.0 EV"
            mode.startsWith("-1") -> "-1.0 EV"
            mode.startsWith("-2") -> "-2.0 EV"
            mode.startsWith("Off") -> "0.0 EV"
            mode.contains("EV") -> mode.trim()
            else -> ""
        }
    }

    private fun styleHalfFrameRawTile(binding: FragmentSettingsBinding, checked: Boolean) {
        val density = context.resources.displayMetrics.density
        val colorSurface = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorSurface, Color.WHITE)
        val colorOnSurface = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
        val colorTertiaryContainer = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorTertiaryContainer, colorSurface)
        val colorOnTertiaryContainer = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnTertiaryContainer, colorOnSurface)
        val bg = if (checked) colorSurface else ColorUtils.blendARGB(colorTertiaryContainer, colorSurface, 0.55f)
        val fg = if (checked) colorOnSurface else colorOnTertiaryContainer
        binding.tileHfSaveRaw.strokeWidth = 0
        binding.tileHfSaveRaw.setCardBackgroundColor(ColorStateList.valueOf(bg))
        binding.txtHfSaveRawTitle.setTextColor(fg)
        binding.tileHfSaveRaw.radius = (if (checked) 20f else 14f) * density
    }

    fun updateSaveFormatCardStyling(binding: FragmentSettingsBinding, isJpg: Boolean, isRaw: Boolean) {
        val colorPrimary = MaterialColors.getColor(binding.root, android.R.attr.colorPrimary, Color.WHITE)
        val colorOnPrimary = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnPrimary, Color.WHITE)
        val colorSecondary = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorSecondary, colorPrimary)
        val colorOnSecondary = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSecondary, colorOnPrimary)
        val colorSurface = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorSurface, Color.WHITE)
        val colorOnSurface = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
        val colorOnSurfaceVariant = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSurfaceVariant, colorOnSurface)
        val density = context.resources.displayMetrics.density

        binding.tileFormatJpg.isSelected = isJpg
        binding.tileFormatJpg.setCardBackgroundColor(ColorStateList.valueOf(if (isJpg) colorSecondary else colorSurface))
        binding.tileFormatJpg.strokeColor = Color.TRANSPARENT
        binding.tileFormatJpg.strokeWidth = 0
        binding.tvSettingsFormatJpgBadge.setTextColor(if (isJpg) colorOnSecondary else colorSecondary)
        binding.tvSettingsFormatJpgTitle.setTextColor(if (isJpg) colorOnSecondary else colorOnSurface)
        binding.tvSettingsFormatJpgSub.setTextColor(if (isJpg) ColorUtils.setAlphaComponent(colorOnSecondary, 210) else colorOnSurfaceVariant)
        val jpgTint = if (isJpg) {
            if (binding.cbSaveJpg.isEnabled) colorOnSecondary else ColorUtils.setAlphaComponent(colorOnSecondary, 153)
        } else {
            colorOnSurfaceVariant
        }
        binding.cbSaveJpg.buttonTintList = ColorStateList.valueOf(jpgTint)
        top.maary.darkbag.ui.bento.M3ExpressiveMotion.animateCardRadius(binding.tileFormatJpg, (if (isJpg) 20f else 14f) * density)

        binding.tileFormatRaw.isSelected = isRaw
        binding.tileFormatRaw.setCardBackgroundColor(ColorStateList.valueOf(if (isRaw) colorPrimary else colorSurface))
        binding.tileFormatRaw.strokeColor = Color.TRANSPARENT
        binding.tileFormatRaw.strokeWidth = 0
        binding.tvSettingsFormatRawBadge.setTextColor(if (isRaw) colorOnPrimary else colorPrimary)
        binding.tvSettingsFormatRawTitle.setTextColor(if (isRaw) colorOnPrimary else colorOnSurface)
        binding.tvSettingsFormatRawSub.setTextColor(if (isRaw) ColorUtils.setAlphaComponent(colorOnPrimary, 210) else colorOnSurfaceVariant)
        val rawTint = if (isRaw) {
            if (binding.cbSaveRaw.isEnabled) colorOnPrimary else ColorUtils.setAlphaComponent(colorOnPrimary, 153)
        } else {
            colorOnSurfaceVariant
        }
        binding.cbSaveRaw.buttonTintList = ColorStateList.valueOf(rawTint)
        top.maary.darkbag.ui.bento.M3ExpressiveMotion.animateCardRadius(binding.tileFormatRaw, (if (isRaw) 20f else 14f) * density)
    }

    fun updateHalfFrameCardStyling(binding: FragmentSettingsBinding, enabled: Boolean, animated: Boolean = true) {
        val density = context.resources.displayMetrics.density
        val colorOnTertiaryContainer = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnTertiaryContainer, Color.WHITE)
        val colorTertiary = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorTertiary, Color.WHITE)
        val colorOnTertiary = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnTertiary, Color.WHITE)

        if (enabled) {
            binding.cardTrayHalfFrame.setContainerRole(BentoContainerRole.TERTIARY_CONTAINER, animated)
            binding.txtTitleHalfFrame.setTextColor(colorOnTertiaryContainer)
            binding.badgeHalfFrameFilm.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f * density
                setColor(colorTertiary)
            }
            binding.badgeHalfFrameFilm.setTextColor(colorOnTertiary)
        } else {
            binding.cardTrayHalfFrame.setContainerRole(BentoContainerRole.SURFACE_CONTAINER_LOW, animated)
            binding.txtTitleHalfFrame.setTextColor(colorTertiary)
            binding.badgeHalfFrameFilm.setBackgroundResource(R.drawable.bg_bento_badge_tertiary)
            binding.badgeHalfFrameFilm.setTextColor(colorOnTertiaryContainer)
        }
        binding.cardTrayHalfFrame.strokeWidth = 0
    }

    fun updateMultiCameraCardStyling(binding: FragmentSettingsBinding, enabled: Boolean, animated: Boolean = true) {
        val colorOnSecondaryContainer = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSecondaryContainer, Color.BLACK)
        val colorOnSurfaceVariant = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY)

        if (enabled) {
            binding.cardTrayExpMulticam.setContainerRole(BentoContainerRole.SECONDARY_CONTAINER, animated)
            binding.txtTitleExpMulticam.setTextColor(colorOnSecondaryContainer)
            binding.tvMultiCameraStatus.setTextColor(colorOnSecondaryContainer)
        } else {
            binding.cardTrayExpMulticam.setContainerRole(BentoContainerRole.SURFACE_CONTAINER_HIGH, animated)
            binding.txtTitleExpMulticam.setTextColor(colorOnSurfaceVariant)
            binding.tvMultiCameraStatus.setTextColor(colorOnSurfaceVariant)
        }
        binding.cardTrayExpMulticam.strokeWidth = 0
    }

    fun updateStartupCards(binding: FragmentSettingsBinding, defaultStartup: String, enableCamera: Boolean, enablePlayground: Boolean) {
        val colorPrimary = MaterialColors.getColor(binding.root, android.R.attr.colorPrimary, Color.WHITE)
        val colorOnPrimary = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnPrimary, Color.WHITE)
        val colorTertiary = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorTertiary, colorPrimary)
        val colorOnTertiary = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnTertiary, colorOnPrimary)
        val colorSurface = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorSurface, Color.WHITE)
        val colorOnSurface = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
        val colorOnSurfaceVariant = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY)
        val density = context.resources.displayMetrics.density

        val isCameraActive = defaultStartup == PreferenceKeys.STARTUP_CAMERA

        binding.cardStartupCamera.isSelected = isCameraActive
        top.maary.darkbag.ui.bento.M3ExpressiveMotion.animateCardRadius(binding.cardStartupCamera, (if (isCameraActive) 20f else 14f) * density)
        binding.cardStartupCamera.setCardBackgroundColor(ColorStateList.valueOf(if (isCameraActive) colorPrimary else colorSurface))
        binding.cardStartupCamera.strokeColor = Color.TRANSPARENT
        binding.cardStartupCamera.strokeWidth = 0
        binding.txtStartupCameraTitle.setTextColor(if (isCameraActive) colorOnPrimary else colorOnSurface)
        binding.txtStartupCameraDesc.setTextColor(if (isCameraActive) ColorUtils.setAlphaComponent(colorOnPrimary, 210) else colorOnSurfaceVariant)

        binding.cardStartupPlayground.isSelected = !isCameraActive
        top.maary.darkbag.ui.bento.M3ExpressiveMotion.animateCardRadius(binding.cardStartupPlayground, (if (!isCameraActive) 20f else 14f) * density)
        binding.cardStartupPlayground.setCardBackgroundColor(ColorStateList.valueOf(if (!isCameraActive) colorTertiary else colorSurface))
        binding.cardStartupPlayground.strokeColor = Color.TRANSPARENT
        binding.cardStartupPlayground.strokeWidth = 0
        binding.txtStartupPlaygroundTitle.setTextColor(if (!isCameraActive) colorOnTertiary else colorOnSurface)
        binding.txtStartupPlaygroundDesc.setTextColor(if (!isCameraActive) ColorUtils.setAlphaComponent(colorOnTertiary, 210) else colorOnSurfaceVariant)

        binding.switchEnableCamera.isChecked = enableCamera
        binding.switchEnablePlayground.isChecked = enablePlayground

        if (enableCamera && !enablePlayground) {
            binding.switchEnableCamera.isEnabled = false
            binding.switchEnablePlayground.isEnabled = true
        } else if (!enableCamera && enablePlayground) {
            binding.switchEnableCamera.isEnabled = true
            binding.switchEnablePlayground.isEnabled = false
        } else {
            binding.switchEnableCamera.isEnabled = true
            binding.switchEnablePlayground.isEnabled = true
        }
    }

    fun styleTierButton(btn: MaterialButton, title: String, subtitle: String, isActive: Boolean) {
        if (btn is top.maary.darkbag.ui.bento.MiniDeckTierButton) {
            val hPad = (4f * context.resources.displayMetrics.density).roundToInt()
            btn.setPadding(hPad, btn.schematicTopPaddingPx, hPad, btn.schematicBottomPaddingPx)
        } else {
            btn.setPadding(0, 0, 0, 0)
        }
        btn.insetTop = 0
        btn.insetBottom = 0
        btn.iconPadding = 0
        btn.minWidth = 0
        btn.minimumWidth = 0
        btn.isSingleLine = false
        btn.maxLines = 2
        btn.text = CameraBentoDeckView.formatCompactTierLabel(
            context = context,
            title = title,
            subtitle = subtitle,
            isActive = isActive
        )
        val density = context.resources.displayMetrics.density
        val stroke1_5dp = (1.5f * density).roundToInt()
        val colorPrimary = MaterialColors.getColor(btn, android.R.attr.colorPrimary, Color.WHITE)
        val colorPrimaryContainer = MaterialColors.getColor(btn, com.google.android.material.R.attr.colorPrimaryContainer, Color.DKGRAY)
        val colorOnPrimaryContainer = MaterialColors.getColor(btn, com.google.android.material.R.attr.colorOnPrimaryContainer, Color.BLACK)
        val colorSurface = MaterialColors.getColor(btn, com.google.android.material.R.attr.colorSurface, Color.WHITE)
        val colorOnSurface = MaterialColors.getColor(btn, com.google.android.material.R.attr.colorOnSurface, Color.BLACK)

        btn.isSelected = isActive
        top.maary.darkbag.ui.bento.M3ExpressiveMotion.applyBentoButtonShape(btn, isActive = isActive)
        if (isActive) {
            btn.backgroundTintList = ColorStateList.valueOf(colorPrimaryContainer)
            btn.setTextColor(colorOnPrimaryContainer)
            btn.strokeColor = ColorStateList.valueOf(colorPrimary)
            btn.strokeWidth = stroke1_5dp
        } else {
            btn.backgroundTintList = ColorStateList.valueOf(colorSurface)
            btn.setTextColor(colorOnSurface)
            btn.strokeColor = ColorStateList.valueOf(Color.TRANSPARENT)
            btn.strokeWidth = 0
        }
    }

    fun updateUiTierButtons(binding: FragmentSettingsBinding, checkedId: Int) {
        binding.btnTierPs.schematic = top.maary.darkbag.ui.bento.MiniDeckTierButton.TierSchematic.PS
        binding.btnTierFilm.schematic = top.maary.darkbag.ui.bento.MiniDeckTierButton.TierSchematic.FILM
        binding.btnTierPro.schematic = top.maary.darkbag.ui.bento.MiniDeckTierButton.TierSchematic.PRO
        binding.btnTierCustom.schematic = top.maary.darkbag.ui.bento.MiniDeckTierButton.TierSchematic.CUSTOM
        styleTierButton(binding.btnTierPs, context.getString(R.string.settings_tier_ps_tag), context.getString(R.string.settings_tier_ps_sub), checkedId == R.id.btn_tier_ps)
        styleTierButton(binding.btnTierFilm, context.getString(R.string.settings_tier_film_tag), context.getString(R.string.settings_tier_film_sub), checkedId == R.id.btn_tier_film)
        styleTierButton(binding.btnTierPro, context.getString(R.string.settings_tier_pro_tag), context.getString(R.string.settings_tier_pro_sub), checkedId == R.id.btn_tier_pro)
        styleTierButton(binding.btnTierCustom, context.getString(R.string.settings_tier_custom_tag), context.getString(R.string.settings_tier_custom_sub), checkedId == R.id.btn_tier_custom)
    }

    fun syncTierSelection(binding: FragmentSettingsBinding, tierKey: String) {
        val tier = CameraUiTier.fromKey(tierKey)
        val checkId = when (tier) {
            CameraUiTier.POINT_AND_SHOOT -> R.id.btn_tier_ps
            CameraUiTier.FILM -> R.id.btn_tier_film
            CameraUiTier.PRO -> R.id.btn_tier_pro
            CameraUiTier.CUSTOM -> R.id.btn_tier_custom
        }
        if (binding.toggleUiTiers.checkedButtonId != checkId) {
            binding.toggleUiTiers.check(checkId)
        }
        updateUiTierButtons(binding, checkId)
        binding.toggleUiTiers.enforceConcentricShapes()
    }
}

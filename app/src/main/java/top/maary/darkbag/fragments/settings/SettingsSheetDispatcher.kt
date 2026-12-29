package top.maary.darkbag.fragments.settings

import top.maary.darkbag.ui.ColorRecipeBottomSheet
import top.maary.darkbag.models.toColorLook
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.fragment.app.FragmentManager
import top.maary.darkbag.R
import top.maary.darkbag.motionphoto.RawMotionQuality
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.ui.BentoMultiSelectionBottomSheet
import top.maary.darkbag.ui.BentoSelectionBottomSheet
import top.maary.darkbag.ui.RawVideoSettingsBottomSheet
import top.maary.darkbag.utils.CameraRepository
import top.maary.darkbag.utils.DualLensPairPreference
import top.maary.darkbag.utils.LutManager
import top.maary.darkbag.utils.MultiCameraCountPreference
import top.maary.darkbag.viewmodel.SettingsViewModel

/**
 * Dispatcher responsible for launching selection sheets and bottom dialogs from the settings interface,
 * updating SettingsViewModel upon user selections.
 */
class SettingsSheetDispatcher(
    private val fragmentManager: FragmentManager,
    private val context: Context,
    private val cameraRepository: CameraRepository,
    private val viewModel: SettingsViewModel
) {

    fun showDefaultLensSheet() {
        val lenses = cameraRepository.getAllFocalLengthPresets()
        val names = lenses.map { it.name }
        val savedLensId = viewModel.preferences.value.defaultLensId
        val selectedIndex = lenses.indexOfFirst { it.sensorId == savedLensId }.coerceAtLeast(0)
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.pref_default_lens),
            options = names,
            selectedIndex = selectedIndex,
            badge = "LENS"
        ) { which ->
            viewModel.updateDefaultLensId(lenses[which].sensorId)
        }
    }

    fun showDefaultFocal1xSheet() {
        val mainWide = cameraRepository.getMainWideLens()
        val presets1x = if (mainWide != null) cameraRepository.get1xPresets(mainWide) else emptyList()
        val names1x = presets1x.map { it.name }
        if (names1x.isNotEmpty()) {
            val savedFocal = viewModel.preferences.value.defaultFocal1xName ?: names1x.first()
            val selectedIndex = names1x.indexOf(savedFocal).coerceAtLeast(0)
            BentoSelectionBottomSheet.show(
                fragmentManager = fragmentManager,
                title = context.getString(R.string.pref_default_focal_1x),
                options = names1x,
                selectedIndex = selectedIndex,
                badge = "1.0X"
            ) { which ->
                viewModel.updateDefaultFocal1x(names1x[which])
            }
        }
    }

    fun showHdrFusionSheet() {
        val savedFusion = viewModel.preferences.value.hdrFusionMode
        val selectedIndex = PreferenceKeys.HDR_FUSION_MODES.indexOf(savedFusion).coerceAtLeast(0)
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.pref_hdr_fusion_mode_title),
            options = listOf(
                context.getString(R.string.pref_fusion_auto),
                context.getString(R.string.pref_fusion_spatial),
                context.getString(R.string.pref_fusion_sabre),
                context.getString(R.string.pref_fusion_classic)
            ),
            selectedIndex = selectedIndex,
            badge = "COMPUTE",
            descriptions = listOf(
                context.getString(R.string.pref_fusion_auto_desc),
                context.getString(R.string.pref_fusion_spatial_desc),
                context.getString(R.string.pref_fusion_sabre_desc),
                context.getString(R.string.pref_fusion_classic_desc)
            )
        ) { which ->
            viewModel.updateHdrFusionMode(PreferenceKeys.HDR_FUSION_MODES[which])
        }
    }

    fun showHdrBurstSheet() {
        val savedBurst = viewModel.preferences.value.hdrBurstCount.toString()
        val selectedIndex = PreferenceKeys.BURST_SIZES.indexOf(savedBurst).coerceAtLeast(0)
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.pref_burst_frames),
            options = PreferenceKeys.BURST_SIZES.map { context.getString(R.string.pref_burst_frames_count_format, it) },
            selectedIndex = selectedIndex,
            badge = "BURST"
        ) { which ->
            viewModel.updateHdrBurstCount(PreferenceKeys.BURST_SIZES[which].toIntOrNull() ?: 5)
        }
    }

    fun showUnderexposureSheet() {
        val saved = viewModel.preferences.value.hdrUnderexposureMode
        val selectedIndex = PreferenceKeys.HDR_UNDEREXPOSURE_MODES.indexOf(saved).coerceAtLeast(0)
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.pref_hdr_underexposure),
            options = PreferenceKeys.HDR_UNDEREXPOSURE_MODES.map { mode ->
                when {
                    mode == "Off" -> context.getString(R.string.pref_option_off)
                    mode.startsWith("Dynamic") -> context.getString(R.string.pref_option_dynamic)
                    else -> mode
                }
            },
            selectedIndex = selectedIndex,
            badge = "EXPOSURE"
        ) { which ->
            viewModel.updateHdrUnderexposureMode(PreferenceKeys.HDR_UNDEREXPOSURE_MODES[which])
        }
    }

    fun showColorLookSheet() {
        ColorRecipeBottomSheet.show(
            context = context,
            lutManager = LutManager(context),
            initialLook = viewModel.preferences.value.toColorLook(),
            persistToPrefs = true,
            onLookSelected = {}
        )
    }

    fun showWbStrategySheet() {
        val currentStrategy = viewModel.preferences.value.wbStrategy
        val selectedIndex = if (currentStrategy == PreferenceKeys.WB_STRATEGY_NEUTRAL) 0 else 1
        val options = listOf(
            context.getString(R.string.pref_wb_strategy_neutral),
            context.getString(R.string.pref_wb_strategy_ambience)
        )
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.pref_wb_strategy_title),
            options = options,
            selectedIndex = selectedIndex,
            badge = "COLOR"
        ) { which ->
            val strategy = if (which == 0) PreferenceKeys.WB_STRATEGY_NEUTRAL else PreferenceKeys.WB_STRATEGY_AMBIENCE
            viewModel.updateWbStrategy(strategy)
        }
    }

    fun showAntibandingSheet() {
        val saved = viewModel.preferences.value.antibandingMode
        val selectedIndex = PreferenceKeys.ANTIBANDING_MODES.indexOf(saved).coerceAtLeast(0)
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.pref_antibanding),
            options = PreferenceKeys.ANTIBANDING_MODES.map { mode ->
                when (mode) {
                    "Auto" -> context.getString(R.string.pref_option_auto)
                    "Off" -> context.getString(R.string.pref_option_off)
                    else -> mode
                }
            },
            selectedIndex = selectedIndex,
            badge = "FLICKER"
        ) { which ->
            viewModel.updateAntibandingMode(PreferenceKeys.ANTIBANDING_MODES[which])
        }
    }

    fun showBurstStrategySheet() {
        val saved = viewModel.preferences.value.burstProcessingStrategy
        val selectedIndex = PreferenceKeys.BURST_PROCESSING_STRATEGIES.indexOf(saved).coerceAtLeast(0)
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.pref_burst_processing_strategy),
            options = listOf(
                context.getString(R.string.pref_burst_strategy_balanced),
                context.getString(R.string.pref_burst_strategy_rapid)
            ),
            selectedIndex = selectedIndex,
            badge = "QUEUE"
        ) { which ->
            viewModel.updateBurstProcessingStrategy(PreferenceKeys.BURST_PROCESSING_STRATEGIES[which])
        }
    }

    fun showShutterLongPressSheet(onAudioPermissionNeeded: () -> Unit) {
        val saved = viewModel.preferences.value.shutterLongPressAction
        val selectedIndex = PreferenceKeys.SHUTTER_LONG_PRESS_OPTIONS.indexOf(saved).coerceAtLeast(0)
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.pref_shutter_long_press_action),
            options = listOf(
                context.getString(R.string.pref_shutter_action_mp4),
                context.getString(R.string.pref_shutter_action_raw_video),
                context.getString(R.string.pref_option_disabled)
            ),
            selectedIndex = selectedIndex,
            badge = "SHUTTER"
        ) { which ->
            val selectedAction = PreferenceKeys.SHUTTER_LONG_PRESS_OPTIONS[which]
            viewModel.updateShutterLongPressAction(selectedAction)
            if (selectedAction == PreferenceKeys.SHUTTER_LONG_PRESS_MP4 || selectedAction == PreferenceKeys.SHUTTER_LONG_PRESS_RAW_VIDEO) {
                onAudioPermissionNeeded()
            }
        }
    }

    fun showVolumeKeyActionSheet() {
        val saved = viewModel.preferences.value.volumeKeyAction
        val selectedIndex = PreferenceKeys.VOLUME_KEY_ACTIONS.indexOf(saved).coerceAtLeast(0)
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.pref_volume_key_title),
            options = listOf(
                context.getString(R.string.pref_volume_key_shutter),
                context.getString(R.string.pref_volume_key_zoom),
                context.getString(R.string.pref_volume_key_ev),
                context.getString(R.string.pref_volume_key_system)
            ),
            descriptions = listOf(
                context.getString(R.string.pref_volume_key_shutter_desc),
                context.getString(R.string.pref_volume_key_zoom_desc),
                context.getString(R.string.pref_volume_key_ev_desc),
                context.getString(R.string.pref_volume_key_system_desc)
            ),
            selectedIndex = selectedIndex,
            badge = context.getString(R.string.pref_volume_key_badge)
        ) { which ->
            viewModel.updateVolumeKeyAction(PreferenceKeys.VOLUME_KEY_ACTIONS[which])
        }
    }

    fun showVolumeKeyZoomStopsSheet() {
        val candidates = cameraRepository.getVolumeKeyZoomCandidates()
        if (candidates.size < 2) return
        val activeIds = CameraRepository.resolveActiveVolumeKeyZoomStops(
            candidates = candidates,
            selectedSensorIds = viewModel.preferences.value.volumeKeyZoomStops
        ).map { it.sensorId }.toSet()
        val initialIndices = candidates.mapIndexedNotNull { idx, lens ->
            if (lens.sensorId in activeIds) idx else null
        }.toSet()
        val options = candidates.map { it.name }
        val descriptions = candidates.map { lens ->
            val eqMm = CameraRepository.effectiveEquivalentFocalMm(lens)
            context.getString(
                if (lens.isZoomPreset) R.string.pref_zoom_stop_digital_desc else R.string.pref_zoom_stop_optical_desc,
                eqMm
            )
        }
        BentoMultiSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.pref_volume_key_zoom_stops_title),
            options = options,
            selectedIndices = initialIndices,
            minSelected = 2,
            badge = context.getString(R.string.pref_volume_key_zoom_stops_badge),
            descriptions = descriptions,
            minHint = context.getString(R.string.pref_volume_key_zoom_stops_min_hint)
        ) { chosen ->
            if (chosen.size >= candidates.size) {
                viewModel.updateVolumeKeyZoomStops(emptySet())
            } else {
                viewModel.updateVolumeKeyZoomStops(chosen.map { candidates[it].sensorId }.toSet())
            }
        }
    }

    fun showRawVideoSettingsSheet() {
        RawVideoSettingsBottomSheet.show(fragmentManager) {}
    }

    fun showExternalViewerSheet() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse("content://dummy/image.jpg"), "image/*")
        }
        val resolveInfos = context.packageManager.queryIntentActivities(intent, 0)
        val defaultName = context.getString(R.string.pref_external_viewer_default)
        val appNames = mutableListOf(defaultName)
        val packageNames = mutableListOf("")

        for (resolveInfo in resolveInfos) {
            appNames.add(resolveInfo.loadLabel(context.packageManager).toString())
            packageNames.add(resolveInfo.activityInfo.packageName)
        }

        val savedName = viewModel.preferences.value.externalViewerName ?: defaultName
        val selectedIndex = appNames.indexOf(savedName).coerceAtLeast(0)
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.settings_ui_external_viewer),
            options = appNames,
            selectedIndex = selectedIndex,
            badge = "VIEWER"
        ) { which ->
            viewModel.updateExternalViewer(appNames[which], packageNames[which])
        }
    }

    fun showDngCompressionSheet() {
        val savedIndex = viewModel.preferences.value.dngCompressionMode.coerceIn(0, PreferenceKeys.DNG_COMPRESSION_MODES.size - 1)
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.pref_dng_compression),
            options = listOf(
                context.getString(R.string.pref_dng_compress_lossless),
                context.getString(R.string.pref_dng_compress_uncompressed)
            ),
            selectedIndex = savedIndex,
            badge = "CODEC"
        ) { which ->
            viewModel.updateDngCompressionMode(which)
        }
    }

    fun showDngFormatSheet() {
        val rawOutputOptions = listOf(
            context.getString(R.string.raw_output_type_bayer),
            context.getString(R.string.raw_output_type_linear)
        )
        val savedFormatIndex = viewModel.preferences.value.rawOutputFormatIndex.coerceIn(0, rawOutputOptions.size - 1)
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.setting_raw_format_hint),
            options = rawOutputOptions,
            selectedIndex = savedFormatIndex,
            badge = "CFA"
        ) { which ->
            viewModel.updateRawOutputFormatIndex(which)
        }
    }

    fun showMultiCameraCountSheet() {
        val countOptions = listOf(
            MultiCameraCountPreference.AUTO_MAX.getDisplayName(context),
            MultiCameraCountPreference.DUAL.getDisplayName(context),
            MultiCameraCountPreference.TRIPLE.getDisplayName(context)
        )
        val countKeys = listOf(
            MultiCameraCountPreference.AUTO_MAX.key,
            MultiCameraCountPreference.DUAL.key,
            MultiCameraCountPreference.TRIPLE.key
        )
        val savedCountKey = viewModel.preferences.value.multiCameraCountPref
        val currentCountIndex = countKeys.indexOf(savedCountKey).coerceAtLeast(0)
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.pref_multi_camera_count),
            options = countOptions,
            selectedIndex = currentCountIndex,
            badge = "MULTI-CAM"
        ) { which ->
            viewModel.updateMultiCameraCountPref(countKeys[which])
        }
    }

    fun showMultiCameraDualPairSheet() {
        val pairOptions = listOf(
            DualLensPairPreference.WIDE_ULTRAWIDE.getDisplayName(context),
            DualLensPairPreference.WIDE_TELE.getDisplayName(context),
            DualLensPairPreference.ULTRAWIDE_TELE.getDisplayName(context)
        )
        val pairKeys = listOf(
            DualLensPairPreference.WIDE_ULTRAWIDE.key,
            DualLensPairPreference.WIDE_TELE.key,
            DualLensPairPreference.ULTRAWIDE_TELE.key
        )
        val savedPairKey = viewModel.preferences.value.multiCameraDualPair
        val currentPairIndex = pairKeys.indexOf(savedPairKey).coerceAtLeast(0)
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.pref_multi_camera_dual_pair),
            options = pairOptions,
            selectedIndex = currentPairIndex,
            badge = "DUAL"
        ) { which ->
            viewModel.updateMultiCameraDualPair(pairKeys[which])
        }
    }

    fun showExpRawMotionQualitySheet() {
        val items = RawMotionQuality.entries
        val currentMode = viewModel.preferences.value.expRawMotionPhotoQuality
        val selectedIndex = items.indexOfFirst { it.mode == currentMode }.coerceAtLeast(0)
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(top.maary.darkbag.R.string.settings_exp_raw_motion_quality_title),
            options = items.map { it.getTitle(context) },
            descriptions = items.map { it.getDescription(context) },
            selectedIndex = selectedIndex,
            badge = "RAW"
        ) { which ->
            viewModel.updateExpRawMotionPhotoQuality(items[which].mode)
        }
    }

    fun showSabreSharpenSheet() {
        val values = top.maary.darkbag.models.SabreTuningConfig.SHARPEN_OPTIONS
        val current = viewModel.preferences.value.toSabreTuningConfig().sharpenStrength
        val selectedIndex = values.indices.minByOrNull { kotlin.math.abs(values[it] - current) } ?: 0
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.pref_sabre_sharpen_label),
            options = values.map { v ->
                if (v <= 0.001f) context.getString(R.string.pref_option_off)
                else String.format(java.util.Locale.US, "%.2f", v)
            },
            selectedIndex = selectedIndex,
            badge = "SABRE"
        ) { which ->
            viewModel.updateExpSabreSharpenStrength(values[which])
        }
    }

    fun showSabreCoringSheet() {
        val values = top.maary.darkbag.models.SabreTuningConfig.CORING_OPTIONS
        val current = viewModel.preferences.value.toSabreTuningConfig().coringThreshold
        val selectedIndex = values.indices.minByOrNull { kotlin.math.abs(values[it] - current) } ?: 0
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.pref_sabre_coring_label),
            options = values.map { v -> String.format(java.util.Locale.US, "%.1fσ", v) },
            selectedIndex = selectedIndex,
            badge = "SABRE"
        ) { which ->
            viewModel.updateExpSabreCoringThreshold(values[which])
        }
    }

    fun showSabreKernelSheet() {
        val values = top.maary.darkbag.models.SabreTuningConfig.KERNEL_SCALE_OPTIONS
        val current = viewModel.preferences.value.toSabreTuningConfig().kernelScale
        val selectedIndex = values.indices.minByOrNull { kotlin.math.abs(values[it] - current) } ?: 0
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.pref_sabre_kernel_label),
            options = values.map { v -> String.format(java.util.Locale.US, "%.2f×", v) },
            selectedIndex = selectedIndex,
            badge = "SABRE"
        ) { which ->
            viewModel.updateExpSabreKernelScale(values[which])
        }
    }

    fun showSabreMotionSheet() {
        val values = top.maary.darkbag.models.SabreTuningConfig.MOTION_STRICTNESS_OPTIONS
        val current = viewModel.preferences.value.toSabreTuningConfig().motionStrictness
        val selectedIndex = values.indices.minByOrNull { kotlin.math.abs(values[it] - current) } ?: 0
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.pref_sabre_motion_label),
            options = values.map { v -> String.format(java.util.Locale.US, "%.2f×", v) },
            selectedIndex = selectedIndex,
            badge = "SABRE"
        ) { which ->
            viewModel.updateExpSabreMotionStrictness(values[which])
        }
    }

    fun showSabreUeCapSheet() {
        val values = top.maary.darkbag.models.SabreTuningConfig.DYNAMIC_UE_CAP_OPTIONS
        val current = viewModel.preferences.value.toSabreTuningConfig().dynamicUnderexposureMaxEv
        val selectedIndex = values.indices.minByOrNull { kotlin.math.abs(values[it] - current) } ?: 0
        BentoSelectionBottomSheet.show(
            fragmentManager = fragmentManager,
            title = context.getString(R.string.pref_sabre_ue_cap_label),
            options = values.map { v ->
                if (v >= 0f) context.getString(R.string.pref_option_auto)
                else String.format(java.util.Locale.US, "%.1f EV", v)
            },
            selectedIndex = selectedIndex,
            badge = "EXPOSURE"
        ) { which ->
            viewModel.updateExpDynamicUeMaxEv(values[which])
        }
    }
}

package top.maary.darkbag.fragments

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.os.BundleCompat
import androidx.fragment.app.setFragmentResult
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.color.MaterialColors
import top.maary.darkbag.R
import top.maary.darkbag.databinding.LayoutRawVideoExportSheetBinding
import top.maary.darkbag.models.ColorLook
import top.maary.darkbag.models.ColorLookCapabilities
import top.maary.darkbag.models.ImageGroup
import top.maary.darkbag.models.toColorLook
import top.maary.darkbag.ui.CameraBentoDeckView
import top.maary.darkbag.ui.ColorRecipeBottomSheet
import top.maary.darkbag.ui.applyDarkbagEdgeToEdge
import top.maary.darkbag.utils.LutManager
import java.util.Locale

class RawVideoExportSheet : BottomSheetDialogFragment() {

    private var _binding: LayoutRawVideoExportSheetBinding? = null
    private val binding get() = _binding!!

    private var selectedLook: ColorLook = ColorLook.Everyday
    private var selectedResolution: Int = 1080

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = LayoutRawVideoExportSheetBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        applyDarkbagEdgeToEdge(scrollContainer = binding.rawVideoExportScrollView, expandByDefault = false)

        val group: ImageGroup? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arguments?.getParcelable(ARG_GROUP, ImageGroup::class.java)
        } else {
            @Suppress("DEPRECATION")
            arguments?.getParcelable(ARG_GROUP)
        }
        val initialLookArg = arguments?.let {
            BundleCompat.getParcelable(it, ARG_COLOR_LOOK, ColorLook::class.java)
        }
        val initialLog = arguments?.getString(ARG_LOG)?.takeIf { it.isNotBlank() } ?: "None"
        val initialLut = arguments?.getString(ARG_LUT)?.takeIf { it.isNotBlank() } ?: "None"
        selectedLook = initialLookArg ?: resolveLook(group, initialLog, initialLut)
        val frameIndex = arguments?.getInt(ARG_FRAME_INDEX, 0) ?: 0

        val context = requireContext()
        val lutManager = LutManager(context)

        // 1. Setup Header Title & Subtitle
        binding.tvTitle.text = getString(R.string.export_hub_title)
        if (group != null) {
            binding.tvSubtitle.text = when {
                group.rawVideoFrameCount > 0 && group.rawVideoDurationMs > 0 -> {
                    getString(
                        R.string.export_hub_subtitle_rawvid,
                        group.baseName,
                        group.rawVideoFrameCount,
                        String.format(Locale.US, "%.1fs", group.rawVideoDurationMs / 1000f)
                    )
                }
                group.cinemaDngFrameUris.isNotEmpty() -> {
                    getString(R.string.export_hub_subtitle_cdng, group.baseName, group.cinemaDngFrameUris.size)
                }
                group.cinemaDngFrameCount > 0 -> {
                    getString(R.string.export_hub_subtitle_cdng, group.baseName, group.cinemaDngFrameCount)
                }
                else -> group.baseName
            }
        } else {
            binding.tvSubtitle.text = getString(R.string.export_hub_subtitle_default)
        }

        // 2. Unified Color Look Bento Selector
        fun bindColorLookSelector() {
            binding.btnExportMp4.isEnabled = selectedLook !is ColorLook.ModernFilm
            binding.btnExportMp4.alpha = if (binding.btnExportMp4.isEnabled) 1.0f else 0.48f
            binding.btnExportMp4.setText(if (binding.btnExportMp4.isEnabled) R.string.export_hub_mp4_action else R.string.look_film_mp4_unavailable)
            val badge = selectedLook.toBentoBadge(context)
            val density = resources.displayMetrics.density
            val btn = binding.btnSelectColorLook
            btn.text = CameraBentoDeckView.formatProTelemetry(
                label = badge.compactHeader,
                value = badge.compactValue,
                isTabActive = badge.isActive,
                isValueManual = badge.isActive,
                context = context
            )
            btn.isSelected = badge.isActive
            top.maary.darkbag.ui.bento.M3ExpressiveMotion.applyBentoButtonShape(btn, isActive = badge.isActive)
            if (badge.isActive) {
                val colorContainer = MaterialColors.getColor(
                    context,
                    com.google.android.material.R.attr.colorTertiaryContainer,
                    Color.DKGRAY
                )
                val colorOnContainer = MaterialColors.getColor(
                    context,
                    com.google.android.material.R.attr.colorOnTertiaryContainer,
                    Color.WHITE
                )
                val colorStroke = MaterialColors.getColor(
                    context,
                    com.google.android.material.R.attr.colorTertiary,
                    Color.WHITE
                )
                btn.backgroundTintList = ColorStateList.valueOf(colorContainer)
                btn.setTextColor(colorOnContainer)
                btn.iconTint = ColorStateList.valueOf(colorOnContainer)
                btn.strokeColor = ColorStateList.valueOf(colorStroke)
                btn.strokeWidth = (1.5f * density).toInt()
            } else {
                val colorSurface = MaterialColors.getColor(
                    context,
                    com.google.android.material.R.attr.colorSurface,
                    Color.WHITE
                )
                val colorOnSurface = MaterialColors.getColor(
                    context,
                    com.google.android.material.R.attr.colorOnSurface,
                    Color.BLACK
                )
                btn.backgroundTintList = ColorStateList.valueOf(colorSurface)
                btn.setTextColor(colorOnSurface)
                btn.iconTint = ColorStateList.valueOf(colorOnSurface)
                btn.strokeWidth = 0
            }
        }

        bindColorLookSelector()
        binding.btnSelectColorLook.setOnClickListener {
            ColorRecipeBottomSheet.show(
                context = context,
                lutManager = lutManager,
                initialLook = selectedLook,
                persistToPrefs = false,
                capabilities = ColorLookCapabilities.VIDEO_EXPORT
            ) { look ->
                selectedLook = look
                bindColorLookSelector()
            }
        }

        // 4. Resolution Chips for Video
        binding.chipGroupResolution.setOnCheckedStateChangeListener { _, checkedIds ->
            selectedResolution = if (checkedIds.contains(binding.chipRes4k.id)) 2160 else 1080
        }

        // 5. Visibility for sections and actions
        val hasRawVid = group?.isRawVideo == true || group?.rawVideoUri != null
        val isCinemaDngGroup = group?.isCinemaDng == true || group?.cinemaDngFolderUri != null || group?.cinemaDngFirstFrameUri != null || group?.cinemaDngFrameUris?.isNotEmpty() == true
        val showVideoSection = hasRawVid || isCinemaDngGroup || group == null

        binding.cardVideoExport.visibility = if (showVideoSection) View.VISIBLE else View.GONE
        binding.btnExportMp4.visibility = if (showVideoSection) View.VISIBLE else View.GONE
        binding.btnExportCinemadng.visibility = if (hasRawVid) View.VISIBLE else View.GONE
        binding.tvResolutionLabel.visibility = if (showVideoSection) View.VISIBLE else View.GONE
        binding.chipGroupResolution.visibility = if (showVideoSection) View.VISIBLE else View.GONE

        val showFrameSection = isCinemaDngGroup || hasRawVid
        binding.sectionFrameExport.visibility = if (showFrameSection) View.VISIBLE else View.GONE
        binding.tvFrameSectionTitle.text = getString(R.string.export_hub_frame_section_title, frameIndex + 1)

        // 6. Action Dispatcher
        fun dispatchAction(action: String) {
            val exportMode = when (action) {
                ACTION_EXPORT_MP4 -> MODE_VIDEO
                ACTION_FRAME_JPG -> MODE_SINGLE_FRAME_JPG
                ACTION_FRAME_PAIR -> MODE_SINGLE_FRAME_PAIR
                else -> MODE_VIDEO
            }
            val (legacyLog, legacyLut) = selectedLook.toLegacyLogAndLut()
            setFragmentResult(
                REQUEST_KEY,
                Bundle().apply {
                    putString(RESULT_ACTION, action)
                    putParcelable(RESULT_COLOR_LOOK, selectedLook)
                    putString(RESULT_LOG, legacyLog)
                    putString(RESULT_LUT, legacyLut ?: "None")
                    putInt(RESULT_RESOLUTION, selectedResolution)
                    putInt(RESULT_FRAME_INDEX, frameIndex)
                    putInt(RESULT_EXPORT_MODE, exportMode)
                }
            )
            dismiss()
        }

        binding.btnExportMp4.setOnClickListener { dispatchAction(ACTION_EXPORT_MP4) }
        binding.btnExportCinemadng.setOnClickListener { dispatchAction(ACTION_EXPORT_CINEMADNG) }
        binding.btnFrameJpg.setOnClickListener { dispatchAction(ACTION_FRAME_JPG) }
        binding.btnFrameDng.setOnClickListener { dispatchAction(ACTION_FRAME_DNG) }
        binding.btnFramePair.setOnClickListener { dispatchAction(ACTION_FRAME_PAIR) }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "RawVideoExportSheet"
        const val REQUEST_KEY = "request_raw_video_export"
        const val ARG_GROUP = "arg_group"
        const val ARG_COLOR_LOOK = "arg_color_look"
        const val ARG_LOG = "arg_log"
        const val ARG_LUT = "arg_lut"
        const val ARG_FRAME_INDEX = "arg_frame_index"
        const val ARG_EXPORT_MODE = "arg_export_mode"

        const val RESULT_ACTION = "result_action"
        const val RESULT_COLOR_LOOK = "result_color_look"
        const val RESULT_LOG = "result_log"
        const val RESULT_LUT = "result_lut"
        const val RESULT_RESOLUTION = "result_resolution"
        const val RESULT_FRAME_INDEX = "result_frame_index"
        const val RESULT_EXPORT_MODE = "result_export_mode"

        const val ACTION_EXPORT_MP4 = "action_export_mp4"
        const val ACTION_EXPORT_CINEMADNG = "action_export_cinemadng"
        const val ACTION_FRAME_JPG = "action_frame_jpg"
        const val ACTION_FRAME_DNG = "action_frame_dng"
        const val ACTION_FRAME_PAIR = "action_frame_pair"

        const val MODE_VIDEO = 0
        const val MODE_SINGLE_FRAME_JPG = 1
        const val MODE_SINGLE_FRAME_PAIR = 2

        internal fun resolveLook(group: ImageGroup?, log: String?, lut: String?): ColorLook {
            val legacy = ColorLook.fromLegacy(log, lut, standardEngineMode = ColorLook.Everyday.ID)
            return if (legacy is ColorLook.LogLut) legacy else group?.editConfig?.toColorLook() ?: legacy
        }

        fun newInstance(
            group: ImageGroup,
            initialLook: ColorLook,
            frameIndex: Int = 0
        ): RawVideoExportSheet {
            val (legacyLog, legacyLut) = initialLook.toLegacyLogAndLut()
            return RawVideoExportSheet().apply {
                arguments = Bundle().apply {
                    putParcelable(ARG_GROUP, group)
                    putParcelable(ARG_COLOR_LOOK, initialLook)
                    putString(ARG_LOG, legacyLog)
                    putString(ARG_LUT, legacyLut ?: "None")
                    putInt(ARG_FRAME_INDEX, frameIndex)
                }
            }
        }

        fun newInstance(
            group: ImageGroup,
            currentLog: String? = null,
            currentLut: String? = null,
            frameIndex: Int = 0
        ): RawVideoExportSheet {
            return newInstance(
                group = group,
                initialLook = resolveLook(group, currentLog, currentLut),
                frameIndex = frameIndex
            )
        }

        fun newInstance(
            currentLog: String?,
            currentLut: String?,
            exportMode: Int = MODE_VIDEO,
            frameIndex: Int = 0
        ): RawVideoExportSheet {
            return RawVideoExportSheet().apply {
                arguments = Bundle().apply {
                    putString(ARG_LOG, currentLog ?: "None")
                    putString(ARG_LUT, currentLut ?: "None")
                    putInt(ARG_EXPORT_MODE, exportMode)
                    putInt(ARG_FRAME_INDEX, frameIndex)
                }
            }
        }
    }
}

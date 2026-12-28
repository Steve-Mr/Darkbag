package top.maary.darkbag.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.FragmentManager
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import top.maary.darkbag.R
import top.maary.darkbag.databinding.BottomSheetRawVideoSettingsBinding
import top.maary.darkbag.databinding.ItemBentoSelectionOptionBinding
import top.maary.darkbag.repository.CameraHardwareCapabilities
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.repository.SettingsRepository

/**
 * RawVideoSettingsBottomSheet provides a unified Bento bottom sheet for selecting
 * both RAW video frame rate (FPS) and resolution / sensor gate in a single cohesive view,
 * eliminating the nested dialog anti-pattern.
 */
class RawVideoSettingsBottomSheet : BottomSheetDialogFragment() {

    private var _binding: BottomSheetRawVideoSettingsBinding? = null
    private val binding get() = _binding!!

    private var onSettingsChangedListener: (() -> Unit)? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetRawVideoSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        applyDarkbagEdgeToEdge(contentContainer = view)
        setupFpsButtons()
        setupResolutionCards()
    }

    private fun setupFpsButtons() {
        val settingsRepository = SettingsRepository.getInstance(requireContext())
        val cameraManager = requireContext().getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        val backCameraChars = try {
            val backId = cameraManager?.cameraIdList?.firstOrNull { id ->
                val c = top.maary.darkbag.utils.CameraRepository.getCharacteristics(cameraManager, id)
                c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: cameraManager?.cameraIdList?.firstOrNull()
            backId?.let { id -> cameraManager?.let { top.maary.darkbag.utils.CameraRepository.getCharacteristics(it, id) } }
        } catch (_: Exception) {
            null
        }

        val maxHardwareFps = CameraHardwareCapabilities.getMaxSupportedFps(backCameraChars)
        val savedFps = settingsRepository.current().rawVideoFps

        fun updateFpsStyles(currentFps: String) {
            val fpsList = listOf(
                Triple(binding.btnFps24, "24", getString(R.string.raw_video_fps_cinema)),
                Triple(binding.btnFps30, "30", getString(R.string.raw_video_fps_standard)),
                Triple(binding.btnFps60, "60", getString(R.string.raw_video_fps_high_speed))
            )

            val colorPrimary = MaterialColors.getColor(binding.root, android.R.attr.colorPrimary, Color.WHITE)
            val colorPrimaryContainer = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorPrimaryContainer, Color.DKGRAY)
            val colorOnPrimaryContainer = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnPrimaryContainer, colorPrimary)
            val colorSurface = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorSurface, Color.WHITE)
            val colorOnSurface = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSurface, Color.BLACK)

            val density = resources.displayMetrics.density
            val stroke1_5dp = (1.5f * density).toInt()

            for ((btn, fpsStr, label) in fpsList) {
                val isSelected = (fpsStr == currentFps)
                val fpsVal = fpsStr.toIntOrNull() ?: 24
                val isSupported = fpsVal <= maxHardwareFps

                val subLabel = if (isSupported) label else getString(R.string.raw_video_fps_unsupported)
                btn.text = "$fpsStr FPS\n$subLabel"
                btn.isSelected = isSelected
                top.maary.darkbag.ui.bento.M3ExpressiveMotion.applyBentoButtonShape(btn, isActive = isSelected)

                if (isSelected) {
                    btn.backgroundTintList = ColorStateList.valueOf(colorPrimaryContainer)
                    btn.strokeColor = ColorStateList.valueOf(colorPrimary)
                    btn.strokeWidth = stroke1_5dp
                    btn.setTextColor(colorOnPrimaryContainer)
                } else {
                    btn.backgroundTintList = ColorStateList.valueOf(colorSurface)
                    btn.strokeColor = ColorStateList.valueOf(Color.TRANSPARENT)
                    btn.strokeWidth = 0
                    btn.setTextColor(colorOnSurface)
                }

                btn.alpha = if (isSupported) 1.0f else 0.5f

                btn.setOnClickListener {
                    if (!isSupported) {
                        DarkbagFeedback.showSnackbar(
                            dialog?.window?.findViewById(android.R.id.content) ?: view,
                            getString(R.string.raw_video_option_unsupported_suffix, "$fpsStr FPS")
                        )
                    }
                    settingsRepository.setRawVideoFps(fpsStr)
                    updateFpsStyles(fpsStr)
                    onSettingsChangedListener?.invoke()
                }
            }
        }

        updateFpsStyles(savedFps)
    }

    private fun setupResolutionCards() {
        val settingsRepository = SettingsRepository.getInstance(requireContext())
        val cameraManager = requireContext().getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        val backCameraChars = try {
            val backId = cameraManager?.cameraIdList?.firstOrNull { id ->
                val c = top.maary.darkbag.utils.CameraRepository.getCharacteristics(cameraManager, id)
                c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: cameraManager?.cameraIdList?.firstOrNull()
            backId?.let { id -> cameraManager?.let { top.maary.darkbag.utils.CameraRepository.getCharacteristics(it, id) } }
        } catch (_: Exception) {
            null
        }

        val is4kSupported = CameraHardwareCapabilities.is4kCropSupported(backCameraChars)
        val savedRes = settingsRepository.current().rawVideoResolution

        val container = binding.containerResolutionOptions
        container.removeAllViews()

        val ctx = requireContext()
        val inflater = LayoutInflater.from(ctx)
        val density = resources.displayMetrics.density

        val colorPrimary = MaterialColors.getColor(binding.root, android.R.attr.colorPrimary, Color.WHITE)
        val colorPrimaryContainer = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorPrimaryContainer, Color.DKGRAY)
        val colorOnPrimaryContainer = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnPrimaryContainer, colorPrimary)
        val colorSurface = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorSurface, Color.WHITE)
        val colorOnSurface = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
        val colorOnSurfaceVariant = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY)

        val stroke1_5dp = (1.5f * density).toInt()
        val radius10dp = 10f * density
        val radius14dp = 14f * density

        val descriptions = mapOf(
            "Max Native (4:3)" to getString(R.string.raw_video_res_max_native_desc),
            "2K Open Gate (4:3)" to getString(R.string.raw_video_res_2k_open_gate_desc),
            "4K UHD (16:9)" to getString(R.string.raw_video_res_4k_uhd_desc),
            "1080p (16:9)" to getString(R.string.raw_video_res_1080p_desc)
        )

        fun renderCards(currentRes: String) {
            container.removeAllViews()
            PreferenceKeys.RAW_VIDEO_RESOLUTION_OPTIONS.forEachIndexed { index, resOption ->
                val itemBinding = ItemBentoSelectionOptionBinding.inflate(inflater, container, false)
                val isSelected = (resOption == currentRes)
                val isSupported = !resOption.contains("4K") || is4kSupported

                if (index == PreferenceKeys.RAW_VIDEO_RESOLUTION_OPTIONS.lastIndex) {
                    (itemBinding.root.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin = 0
                }

                itemBinding.tvOptionTitle.text = resOption
                itemBinding.tvOptionDesc.text = descriptions[resOption] ?: ""
                itemBinding.tvOptionDesc.visibility = View.VISIBLE
                itemBinding.cardOption.isSelected = isSelected

                if (isSelected) {
                    itemBinding.cardOption.radius = radius10dp
                    itemBinding.cardOption.setCardBackgroundColor(ColorStateList.valueOf(colorPrimaryContainer))
                    itemBinding.cardOption.strokeColor = colorPrimary
                    itemBinding.cardOption.strokeWidth = stroke1_5dp
                    itemBinding.tvOptionTitle.setTextColor(colorOnPrimaryContainer)
                    itemBinding.tvOptionDesc.setTextColor(colorOnPrimaryContainer)
                    itemBinding.ivOptionCheck.visibility = View.VISIBLE
                    itemBinding.ivOptionCheck.imageTintList = ColorStateList.valueOf(colorOnPrimaryContainer)
                    itemBinding.tvOptionBadge.text = ctx.getString(R.string.recipe_choice_active)
                    itemBinding.tvOptionBadge.setTextColor(colorOnPrimaryContainer)
                    itemBinding.tvOptionBadge.visibility = View.VISIBLE
                } else {
                    itemBinding.cardOption.radius = radius14dp
                    itemBinding.cardOption.setCardBackgroundColor(ColorStateList.valueOf(colorSurface))
                    itemBinding.cardOption.strokeColor = Color.TRANSPARENT
                    itemBinding.cardOption.strokeWidth = 0
                    itemBinding.tvOptionTitle.setTextColor(colorOnSurface)
                    itemBinding.tvOptionDesc.setTextColor(colorOnSurfaceVariant)
                    itemBinding.ivOptionCheck.visibility = View.INVISIBLE
                    itemBinding.tvOptionBadge.visibility = View.GONE
                }

                itemBinding.cardOption.alpha = if (isSupported) 1.0f else 0.5f

                itemBinding.cardOption.setOnClickListener {
                    if (!isSupported) {
                        DarkbagFeedback.showSnackbar(
                            dialog?.window?.findViewById(android.R.id.content) ?: view,
                            getString(R.string.raw_video_option_unsupported_suffix, resOption)
                        )
                    }
                    settingsRepository.setRawVideoResolution(resOption)
                    renderCards(resOption)
                    onSettingsChangedListener?.invoke()
                }

                container.addView(itemBinding.root)
            }
        }

        renderCards(savedRes)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val TAG = "RawVideoSettingsSheet"

        fun show(
            fragmentManager: FragmentManager,
            onChanged: () -> Unit
        ): RawVideoSettingsBottomSheet {
            val sheet = RawVideoSettingsBottomSheet().apply {
                this.onSettingsChangedListener = onChanged
            }
            sheet.show(fragmentManager, TAG)
            return sheet
        }
    }
}

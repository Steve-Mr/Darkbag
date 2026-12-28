package top.maary.darkbag.fragments

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.chip.Chip
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.maary.darkbag.R
import top.maary.darkbag.databinding.LayoutMultiCameraCollageSheetBinding
import top.maary.darkbag.ui.DarkbagFeedback
import top.maary.darkbag.ui.applyDarkbagEdgeToEdge
import top.maary.darkbag.models.ImageGroup
import top.maary.darkbag.models.MultiCameraLensItem
import top.maary.darkbag.repository.ImageRepository
import top.maary.darkbag.utils.DarkbagIdentity
import top.maary.darkbag.utils.ImageSaver
import top.maary.darkbag.utils.MultiCameraCollageHelper
import top.maary.darkbag.utils.MultiCameraCollageHelper.CollageLayout
import top.maary.darkbag.utils.MultiCameraCollageHelper.FramingStrategy

class MultiCameraCollageSheet : BottomSheetDialogFragment() {

    private var _binding: LayoutMultiCameraCollageSheetBinding? = null
    private val binding get() = _binding!!

    private var group: ImageGroup? = null
    private val allLenses = mutableListOf<MultiCameraLensItem>()
    private val selectedLenses = mutableListOf<MultiCameraLensItem>()
    private var currentLayout: CollageLayout = CollageLayout.SIDE_BY_SIDE
    private var currentFraming: FramingStrategy = FramingStrategy.AUTO_BALANCE
    private var currentShowExif: Boolean = false
    private var currentBgColor: Int = Color.WHITE
    private var currentBorderDp: Float = 16f
    private var currentDividerDp: Float = 8f
    private var currentCornerDp: Float = 4f

    private var previewJob: Job? = null
    private var saveJob: Job? = null
    private var isSaving = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = LayoutMultiCameraCollageSheetBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        applyDarkbagEdgeToEdge(scrollContainer = binding.multiCamCollageScrollView, expandByDefault = false)

        group = arguments?.let { androidx.core.os.BundleCompat.getParcelable(it, ARG_GROUP, ImageGroup::class.java) }
        val imageGroup = group ?: run {
            dismiss()
            return
        }

        allLenses.clear()
        if (imageGroup.multiCameraLenses.isNotEmpty()) {
            allLenses.addAll(imageGroup.multiCameraLenses)
        } else {
            val uris = if (imageGroup.multiJpgUris.isNotEmpty()) imageGroup.multiJpgUris else imageGroup.multiDngUris
            uris.forEachIndexed { index, uri ->
                allLenses.add(MultiCameraLensItem(lensTag = "Lens ${index + 1}", multiplier = 1.0f, jpgUri = uri))
            }
        }

        selectedLenses.clear()
        selectedLenses.addAll(allLenses)

        setupQuickActions()
        setupLensChips()
        setupFramingChips()
        setupStyleChips()
        updateLayoutChips()

        binding.btnSave.setOnClickListener {
            saveCollage(shareAfterSave = false)
        }

        binding.btnShare.setOnClickListener {
            saveCollage(shareAfterSave = true)
        }

        renderPreview()
    }

    private fun setupQuickActions() {
        binding.btnSwapOrder.setOnClickListener {
            if (selectedLenses.size > 1) {
                val last = selectedLenses.removeAt(selectedLenses.size - 1)
                selectedLenses.add(0, last)
                renderPreview()
            }
        }

        updateExifButtonState(currentShowExif)
        binding.btnToggleExif.setOnClickListener {
            currentShowExif = !currentShowExif
            updateExifButtonState(currentShowExif)
            renderPreview()
        }
    }

    private fun createBentoChoiceChip(label: String, checked: Boolean): Chip {
        return Chip(requireContext()).apply {
            setChipDrawable(
                com.google.android.material.chip.ChipDrawable.createFromAttributes(
                    requireContext(),
                    null,
                    0,
                    R.style.Widget_Darkbag_Bento_ChoiceChip
                )
            )
            text = label
            isCheckable = true
            isChecked = checked
        }
    }

    private fun updateExifButtonState(isChecked: Boolean) {
        binding.btnToggleExif.isChecked = isChecked
        binding.btnToggleExif.isSelected = isChecked
        val density = resources.displayMetrics.density
        val primary = MaterialColors.getColor(binding.btnToggleExif, android.R.attr.colorPrimary)
        val primaryContainer = MaterialColors.getColor(binding.btnToggleExif, com.google.android.material.R.attr.colorPrimaryContainer)
        val onPrimaryContainer = MaterialColors.getColor(binding.btnToggleExif, com.google.android.material.R.attr.colorOnPrimaryContainer)
        val surfaceColor = MaterialColors.getColor(binding.btnToggleExif, com.google.android.material.R.attr.colorSurface)
        val onSurfaceColor = MaterialColors.getColor(binding.btnToggleExif, com.google.android.material.R.attr.colorOnSurface)

        top.maary.darkbag.ui.bento.M3ExpressiveMotion.applyBentoButtonShape(binding.btnToggleExif, isActive = isChecked)
        if (isChecked) {
            binding.btnToggleExif.backgroundTintList = ColorStateList.valueOf(primaryContainer)
            binding.btnToggleExif.setTextColor(onPrimaryContainer)
            binding.btnToggleExif.iconTint = ColorStateList.valueOf(onPrimaryContainer)
            binding.btnToggleExif.strokeColor = ColorStateList.valueOf(primary)
            binding.btnToggleExif.strokeWidth = (1.5f * density).toInt()
        } else {
            binding.btnToggleExif.backgroundTintList = ColorStateList.valueOf(surfaceColor)
            binding.btnToggleExif.setTextColor(onSurfaceColor)
            binding.btnToggleExif.iconTint = ColorStateList.valueOf(onSurfaceColor)
            binding.btnToggleExif.strokeWidth = 0
        }
    }

    private fun setupLensChips() {
        binding.chipGroupLenses.removeAllViews()
        for (lens in allLenses) {
            val chip = createBentoChoiceChip(lens.lensTag, selectedLenses.contains(lens)).apply {
                setOnCheckedChangeListener { _, isChecked ->
                    if (isChecked) {
                        if (!selectedLenses.contains(lens)) {
                            selectedLenses.add(lens)
                        }
                    } else {
                        if (selectedLenses.size <= 2) {
                            this.isChecked = true
                            DarkbagFeedback.showSnackbar(
                                dialog?.window?.findViewById(android.R.id.content) ?: view,
                                R.string.collage_min_lenses_warning
                            )
                            return@setOnCheckedChangeListener
                        }
                        selectedLenses.remove(lens)
                    }
                    updateLayoutChips()
                    renderPreview()
                }
            }
            binding.chipGroupLenses.addView(chip)
        }
    }

    private fun updateLayoutChips() {
        val count = selectedLenses.size
        binding.chipGroupLayouts.removeAllViews()

        val availableLayouts = when (count) {
            2 -> listOf(
                CollageLayout.SIDE_BY_SIDE to getString(R.string.collage_layout_sbs),
                CollageLayout.TOP_BOTTOM to getString(R.string.collage_layout_tb)
            )
            3 -> listOf(
                CollageLayout.TRIPTYCH_ROW to getString(R.string.collage_layout_triptych_row),
                CollageLayout.TRIPTYCH_COLUMN to getString(R.string.collage_layout_triptych_col),
                CollageLayout.FEATURED_TOP to getString(R.string.collage_layout_featured_top),
                CollageLayout.FEATURED_LEFT to getString(R.string.collage_layout_featured_left)
            )
            else -> listOf(
                CollageLayout.SIDE_BY_SIDE to getString(R.string.collage_layout_sbs),
                CollageLayout.TOP_BOTTOM to getString(R.string.collage_layout_tb)
            )
        }

        if (availableLayouts.none { it.first == currentLayout }) {
            currentLayout = availableLayouts.first().first
        }

        for ((layout, title) in availableLayouts) {
            val chip = createBentoChoiceChip(title, layout == currentLayout).apply {
                setOnClickListener {
                    if (currentLayout != layout) {
                        currentLayout = layout
                        renderPreview()
                    }
                }
            }
            binding.chipGroupLayouts.addView(chip)
        }
    }

    private fun setupFramingChips() {
        binding.chipGroupFraming.removeAllViews()

        val framings = listOf(
            FramingStrategy.AUTO_BALANCE to getString(R.string.collage_framing_auto),
            FramingStrategy.CROP_FILL to getString(R.string.collage_framing_crop),
            FramingStrategy.DIRECT_STITCH to getString(R.string.collage_framing_direct)
        )

        for ((strategy, title) in framings) {
            val chip = createBentoChoiceChip(title, strategy == currentFraming).apply {
                setOnClickListener {
                    if (currentFraming != strategy) {
                        currentFraming = strategy
                        renderPreview()
                    }
                }
            }
            binding.chipGroupFraming.addView(chip)
        }
    }

    private fun setupStyleChips() {
        binding.chipGroupStyles.removeAllViews()

        val styles = listOf(
            Triple(getString(R.string.collage_style_white), Color.WHITE, 16f to 8f),
            Triple(getString(R.string.collage_style_black), Color.parseColor("#141414"), 16f to 8f),
            Triple(getString(R.string.collage_border_none), Color.TRANSPARENT, 0f to 4f)
        )

        for ((title, bgColor, borders) in styles) {
            val chip = createBentoChoiceChip(title, bgColor == currentBgColor && borders.first == currentBorderDp).apply {
                setOnClickListener {
                    currentBgColor = bgColor
                    currentBorderDp = borders.first
                    currentDividerDp = borders.second
                    currentCornerDp = if (borders.first > 0) 4f else 0f
                    renderPreview()
                }
            }
            binding.chipGroupStyles.addView(chip)
        }
    }

    private fun getSelectedUris(): List<Uri> {
        return selectedLenses.mapNotNull { it.jpgUri ?: it.dngUri }
    }

    private fun renderPreview() {
        val uris = getSelectedUris()
        if (uris.size < 2) return

        previewJob?.cancel()
        binding.progressPreview.visibility = View.VISIBLE

        val layout = currentLayout
        val framing = currentFraming
        val showExif = currentShowExif
        val bgColor = currentBgColor
        val borderDp = currentBorderDp
        val dividerDp = currentDividerDp
        val cornerDp = currentCornerDp

        val appContext = requireContext().applicationContext
        previewJob = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val previewBitmap = MultiCameraCollageHelper.createCollage(
                context = appContext,
                imageUris = uris,
                layout = layout,
                framingStrategy = framing,
                showExif = showExif,
                borderWidthDp = borderDp,
                dividerWidthDp = dividerDp,
                backgroundColor = bgColor,
                cornerRadiusDp = cornerDp,
                maxDimension = 1080
            )

            withContext(Dispatchers.Main) {
                val currentBinding = _binding ?: return@withContext
                currentBinding.progressPreview.visibility = View.GONE
                if (previewBitmap != null) {
                    currentBinding.ivCollagePreview.setImageBitmap(previewBitmap)
                }
            }
        }
    }

    private fun saveCollage(shareAfterSave: Boolean) {
        if (isSaving) return
        val currentGroup = group ?: return
        val uris = getSelectedUris()
        if (uris.size < 2) {
            top.maary.darkbag.ui.DarkbagFeedback.showSnackbar(
                dialog?.window?.findViewById(android.R.id.content) ?: view,
                R.string.collage_min_lenses_warning
            )
            return
        }

        isSaving = true
        binding.btnSave.isEnabled = false
        binding.btnShare.isEnabled = false
        binding.progressPreview.visibility = View.VISIBLE

        val layout = currentLayout
        val framing = currentFraming
        val showExif = currentShowExif
        val bgColor = currentBgColor
        val borderDp = currentBorderDp
        val dividerDp = currentDividerDp
        val cornerDp = currentCornerDp

        val appContext = requireContext().applicationContext
        saveJob?.cancel()
        saveJob = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val highResBitmap = MultiCameraCollageHelper.createCollage(
                context = appContext,
                imageUris = uris,
                layout = layout,
                framingStrategy = framing,
                showExif = showExif,
                borderWidthDp = borderDp,
                dividerWidthDp = dividerDp,
                backgroundColor = bgColor,
                cornerRadiusDp = cornerDp,
                maxDimension = 3600
            )

            if (highResBitmap != null) {
                val suffix = System.currentTimeMillis().toString().takeLast(4)
                val baseName = DarkbagIdentity.prefixedBaseName("${currentGroup.baseName}_COLLAGE_$suffix")
                val savedUri = ImageSaver.saveProcessedImage(
                    context = appContext,
                    inputBitmap = highResBitmap,
                    bmpPath = null,
                    rotationDegrees = 0,
                    zoomFactor = 1.0f,
                    baseName = baseName,
                    linearDngPath = null,
                    saveJpg = true,
                    saveRaw = false,
                    jpgFolderUri = null,
                    editConfig = currentGroup.editConfig,
                    captureMetadata = null
                )

                withContext(Dispatchers.Main) {
                    isSaving = false
                    val currentBinding = _binding ?: return@withContext
                    currentBinding.btnSave.isEnabled = true
                    currentBinding.btnShare.isEnabled = true
                    currentBinding.progressPreview.visibility = View.GONE

                    if (savedUri != null) {
                        ImageRepository(appContext).invalidateCache()
                        top.maary.darkbag.ui.DarkbagFeedback.showSnackbar(
                            activity?.findViewById<View>(android.R.id.content),
                            R.string.collage_saved_toast
                        )

                        if (shareAfterSave) {
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "image/jpeg"
                                putExtra(Intent.EXTRA_STREAM, savedUri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            try {
                                startActivity(Intent.createChooser(intent, getString(R.string.create_multi_cam_collage)))
                            } catch (e: Exception) {
                                top.maary.darkbag.ui.DarkbagFeedback.showSnackbar(
                                    activity?.findViewById<View>(android.R.id.content),
                                    R.string.error_no_share_app
                                )
                            }
                        }
                        dismiss()
                    } else {
                        top.maary.darkbag.ui.DarkbagFeedback.showSnackbar(
                            dialog?.window?.findViewById(android.R.id.content) ?: view,
                            R.string.collage_save_failed,
                            isError = true
                        )
                    }
                }
            } else {
                withContext(Dispatchers.Main) {
                    isSaving = false
                    val currentBinding = _binding ?: return@withContext
                    currentBinding.btnSave.isEnabled = true
                    currentBinding.btnShare.isEnabled = true
                    currentBinding.progressPreview.visibility = View.GONE
                    top.maary.darkbag.ui.DarkbagFeedback.showSnackbar(
                        dialog?.window?.findViewById(android.R.id.content) ?: view,
                        R.string.collage_render_failed,
                        isError = true
                    )
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        previewJob?.cancel()
        saveJob?.cancel()
        _binding = null
    }

    companion object {
        const val TAG = "MultiCameraCollageSheet"
        private const val ARG_GROUP = "group"

        fun newInstance(group: ImageGroup): MultiCameraCollageSheet {
            return MultiCameraCollageSheet().apply {
                arguments = Bundle().apply {
                    putParcelable(ARG_GROUP, group)
                }
            }
        }
    }
}

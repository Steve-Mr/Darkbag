package top.maary.darkbag.fragments

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.Navigation
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import kotlinx.coroutines.launch
import top.maary.darkbag.R
import top.maary.darkbag.databinding.FragmentScenePresetEditorBinding
import top.maary.darkbag.pipeline.model.DigitalEmulsionCatalog
import top.maary.darkbag.pipeline.model.DigitalPrintCatalog
import top.maary.darkbag.preset.ScenePresetDraft
import top.maary.darkbag.preset.ScenePresetResolver
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.ui.BentoSelectionBottomSheet
import top.maary.darkbag.ui.CameraBentoDeckView
import top.maary.darkbag.ui.DarkbagFeedback
import top.maary.darkbag.utils.LensType
import top.maary.darkbag.utils.LutManager
import top.maary.darkbag.utils.PredictiveBackTransitions
import top.maary.darkbag.viewmodel.ScenePresetEditorUiState
import top.maary.darkbag.viewmodel.ScenePresetEditorViewModel
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

class ScenePresetEditorFragment : Fragment() {

    private var _binding: FragmentScenePresetEditorBinding? = null
    private val binding get() = _binding!!
    private val viewModel: ScenePresetEditorViewModel by viewModels()

    private var isBindingState: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PredictiveBackTransitions.apply(this)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentScenePresetEditorBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val presetId = arguments?.getString("preset_id")
        viewModel.load(presetId)

        applyEdgeToEdgeInsets()
        setupBackHandling()
        setupInputListeners()
        setupCaptureListeners()
        setupToneListeners()
        setupColorListeners()

        binding.btnSave.setOnClickListener {
            viewModel.save()
            DarkbagFeedback.showSnackbar(binding.root, R.string.preset_saved_toast)
            navigateUp()
        }

        binding.btnDeletePreset.setOnClickListener {
            val name = viewModel.uiState.value.draft.name
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.preset_delete_confirm_title)
                .setMessage(getString(R.string.preset_delete_confirm_msg, name))
                .setPositiveButton(R.string.btn_delete) { _, _ ->
                    if (viewModel.delete()) {
                        DarkbagFeedback.showSnackbar(binding.root, R.string.preset_deleted_toast)
                        navigateUp()
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    renderState(state)
                }
            }
        }
    }

    private fun applyEdgeToEdgeInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.cardEditorHeader) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val lp = v.layoutParams as? ViewGroup.MarginLayoutParams
            val defaultMarginTop = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 8f, resources.displayMetrics
            ).toInt()
            lp?.topMargin = defaultMarginTop + systemBars.top
            v.layoutParams = lp
            insets
        }

        val initialBottom = binding.scrollEditor.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.scrollEditor) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, initialBottom + systemBars.bottom)
            insets
        }
    }

    private fun setupBackHandling() {
        val backCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackNavigation()
            }
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)
        binding.btnBack.setOnClickListener {
            handleBackNavigation()
        }
    }

    private fun handleBackNavigation() {
        if (viewModel.uiState.value.hasUnsavedChanges) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.preset_editor_discard_title)
                .setMessage(R.string.preset_editor_discard_msg)
                .setPositiveButton(R.string.preset_editor_discard_confirm) { _, _ ->
                    navigateUp()
                }
                .setNegativeButton(R.string.preset_editor_keep_editing, null)
                .show()
        } else {
            navigateUp()
        }
    }

    private fun navigateUp() {
        Navigation.findNavController(requireActivity(), R.id.fragment_container).navigateUp()
    }

    private fun setupInputListeners() {
        binding.etPresetName.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!isBindingState) {
                    viewModel.updateName(s?.toString().orEmpty())
                }
            }
        })

        binding.etPresetTip.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!isBindingState) {
                    viewModel.updateTip(s?.toString().orEmpty())
                }
            }
        })
    }

    private fun setupCaptureListeners() {
        binding.btnLensUw.setOnClickListener { viewModel.toggleLens(LensType.ULTRA_WIDE) }
        binding.btnLensWide.setOnClickListener { viewModel.toggleLens(LensType.WIDE) }
        binding.btnLensTele.setOnClickListener { viewModel.toggleLens(LensType.TELE) }

        binding.sliderEv.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !isBindingState) {
                val rounded = (value * 10f).roundToInt() / 10f
                viewModel.updateEvStops(rounded)
            }
        }
        binding.btnResetEv.setOnClickListener { viewModel.updateEvStops(0f) }
        binding.tvEvValue.setOnClickListener { viewModel.updateEvStops(0f) }

        binding.btnMenuRaw.setOnClickListener { showRawSheet() }
        binding.btnMenuHdrBurst.setOnClickListener { showHdrBurstSheet() }
        binding.btnMenuHdrUe.setOnClickListener { showHdrUnderexposureSheet() }
    }

    private fun setupToneListeners() {
        binding.btnResetTone.setOnClickListener { viewModel.resetToneAdjustments() }

        bindToneSlider(binding.sliderExposure, binding.tvExposureValue, { viewModel.updateExposure(it) }, 0.05f)
        bindToneSlider(binding.sliderContrast, binding.tvContrastValue, { viewModel.updateContrast(it) }, 0.01f)
        bindToneSlider(binding.sliderHighlights, binding.tvHighlightsValue, { viewModel.updateHighlights(it) }, 0.01f)
        bindToneSlider(binding.sliderShadows, binding.tvShadowsValue, { viewModel.updateShadows(it) }, 0.01f)
        bindToneSlider(binding.sliderWhites, binding.tvWhitesValue, { viewModel.updateWhites(it) }, 0.01f)
        bindToneSlider(binding.sliderBlacks, binding.tvBlacksValue, { viewModel.updateBlacks(it) }, 0.01f)
        bindToneSlider(binding.sliderSaturation, binding.tvSaturationValue, { viewModel.updateSaturation(it) }, 0.01f)
    }

    private fun bindToneSlider(
        slider: Slider,
        valueView: TextView,
        onChanged: (Float) -> Unit,
        stepRound: Float
    ) {
        slider.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !isBindingState) {
                val rounded = (value / stepRound).roundToInt() * stepRound
                onChanged(rounded)
            }
        }
        valueView.setOnClickListener { onChanged(0f) }
    }

    private fun setupColorListeners() {
        binding.btnWbNeutral.setOnClickListener { viewModel.updateWbMode(0) }
        binding.btnWbAmbience.setOnClickListener { viewModel.updateWbMode(1) }
        binding.btnWbManual.setOnClickListener { viewModel.updateWbMode(2) }

        binding.sliderWbTemp.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !isBindingState) {
                viewModel.updateWbTempOffset(value.roundToInt().toFloat())
            }
        }
        binding.tvWbTempValue.setOnClickListener { viewModel.updateWbTempOffset(0f) }

        binding.sliderWbTint.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !isBindingState) {
                viewModel.updateWbTintOffset(value.roundToInt().toFloat())
            }
        }
        binding.tvWbTintValue.setOnClickListener { viewModel.updateWbTintOffset(0f) }

        binding.sliderWbKelvin.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !isBindingState) {
                val rounded = ((value / 100f).roundToInt() * 100).toFloat()
                viewModel.updateWbManualTempK(rounded)
            }
        }
        binding.tvWbKelvinValue.setOnClickListener { viewModel.updateWbManualTempK(5500f) }

        binding.btnMenuDigitalFilm.setOnClickListener { showDigitalFilmSheet() }
        binding.btnMenuDigitalFilmPrint.setOnClickListener { showDigitalFilmPrintSheet() }
        binding.btnMenuTargetLog.setOnClickListener { showTargetLogSheet() }
        binding.btnMenuLut.setOnClickListener { showLutSheet() }
    }

    private fun renderState(state: ScenePresetEditorUiState) {
        if (!state.isLoaded) return
        val draft = state.draft
        isBindingState = true
        try {
            binding.tvHeaderTitle.setText(
                when {
                    state.isCloningBuiltIn -> R.string.preset_editor_title_clone
                    state.isEditingExisting -> R.string.preset_editor_title_edit
                    else -> R.string.preset_editor_title_new
                }
            )
            binding.cardBuiltinNotice.visibility = if (state.isCloningBuiltIn) View.VISIBLE else View.GONE
            binding.cardTrayDanger.visibility = if (state.isEditingExisting) View.VISIBLE else View.GONE

            if (binding.etPresetName.text?.toString() != draft.name) {
                binding.etPresetName.setText(draft.name)
            }
            if (binding.etPresetTip.text?.toString() != draft.tip) {
                binding.etPresetTip.setText(draft.tip)
            }

            renderSummaryBadges(draft)
            renderLensButtons(draft.preferredLensTypes)

            setSliderSafely(binding.sliderEv, draft.evStops)
            binding.tvEvValue.text = "${ScenePresetResolver.formatEvStops(draft.evStops)} EV"

            renderCaptureMenuTiles(draft)
            renderToneSliders(draft)
            renderColorSection(draft)
        } finally {
            isBindingState = false
        }
    }

    private fun renderSummaryBadges(draft: ScenePresetDraft) {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        val colorPrimaryContainer = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorPrimaryContainer)
        val colorOnPrimaryContainer = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnPrimaryContainer)
        val colorSurface = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorSurface)
        val colorOnSurface = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSurface)

        val container = binding.layoutSummaryBadges
        container.removeAllViews()

        fun addBadge(text: String, accent: Boolean = false) {
            val tv = TextView(ctx).apply {
                this.text = text
                textSize = 11f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(if (accent) colorOnPrimaryContainer else colorOnSurface)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 8f * density
                    setColor(if (accent) colorPrimaryContainer else colorSurface)
                }
                setPadding(
                    (8 * density).roundToInt(),
                    (4 * density).roundToInt(),
                    (8 * density).roundToInt(),
                    (4 * density).roundToInt()
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = (6 * density).roundToInt()
                }
            }
            container.addView(tv)
        }

        draft.preferredLensTypes.forEach { lens ->
            val label = when (lens) {
                LensType.ULTRA_WIDE -> "0.5x"
                LensType.WIDE -> "1x"
                LensType.TELE -> "3x"
                LensType.UNKNOWN -> "1x"
            }
            addBadge(label, accent = false)
        }
        addBadge("${ScenePresetResolver.formatEvStops(draft.evStops)} EV", accent = false)
        val rawLabel = when (draft.saveRaw) {
            true -> getString(R.string.preset_raw_required)
            false -> getString(R.string.preset_editor_raw_force_off)
            null -> getString(R.string.preset_raw_optional)
        }
        addBadge(rawLabel, accent = false)
        draft.lut?.let { lut ->
            addBadge(lut.removeSuffix(".cube").removeSuffix(".CUBE"), accent = false)
        }
    }

    private fun styleSquircleToggle(btn: MaterialButton, selected: Boolean) {
        val density = resources.displayMetrics.density
        val colorPrimaryContainer = MaterialColors.getColor(btn, com.google.android.material.R.attr.colorPrimaryContainer)
        val colorOnPrimaryContainer = MaterialColors.getColor(btn, com.google.android.material.R.attr.colorOnPrimaryContainer)
        val colorPrimary = MaterialColors.getColor(btn, android.R.attr.colorPrimary)
        val colorSurfaceContainerHigh = MaterialColors.getColor(btn, com.google.android.material.R.attr.colorSurfaceContainerHigh)
        val colorOnSurfaceVariant = MaterialColors.getColor(btn, com.google.android.material.R.attr.colorOnSurfaceVariant)

        if (selected) {
            btn.backgroundTintList = ColorStateList.valueOf(colorPrimaryContainer)
            btn.setTextColor(colorOnPrimaryContainer)
            btn.strokeColor = ColorStateList.valueOf(colorPrimary)
            btn.strokeWidth = (1.5f * density).roundToInt()
            btn.cornerRadius = (10f * density).roundToInt()
        } else {
            btn.backgroundTintList = ColorStateList.valueOf(colorSurfaceContainerHigh)
            btn.setTextColor(colorOnSurfaceVariant)
            btn.strokeWidth = 0
            btn.cornerRadius = (14f * density).roundToInt()
        }
    }

    private fun renderLensButtons(lenses: List<LensType>) {
        styleSquircleToggle(binding.btnLensUw, LensType.ULTRA_WIDE in lenses)
        styleSquircleToggle(binding.btnLensWide, LensType.WIDE in lenses)
        styleSquircleToggle(binding.btnLensTele, LensType.TELE in lenses)
    }

    private fun renderCaptureMenuTiles(draft: ScenePresetDraft) {
        val ctx = requireContext()
        val rawValue = when (draft.saveRaw) {
            true -> getString(R.string.preset_editor_raw_force_on)
            false -> getString(R.string.preset_editor_raw_force_off)
            null -> getString(R.string.preset_editor_follow_global)
        }
        binding.btnMenuRaw.text = CameraBentoDeckView.formatProTelemetry(
            label = getString(R.string.preset_editor_raw_label),
            value = rawValue,
            isTabActive = false,
            isValueManual = draft.saveRaw != null,
            context = ctx
        )

        val burstValue = draft.hdrBurstCount?.let {
            getString(R.string.pref_burst_frames_count_format, it.toString())
        } ?: getString(R.string.preset_editor_follow_global)
        binding.btnMenuHdrBurst.text = CameraBentoDeckView.formatProTelemetry(
            label = getString(R.string.preset_editor_hdr_burst_label),
            value = burstValue,
            isTabActive = false,
            isValueManual = draft.hdrBurstCount != null,
            context = ctx
        )

        val ueValue = when (val ue = draft.hdrUnderexposureMode) {
            null -> getString(R.string.preset_editor_follow_global)
            "Off" -> getString(R.string.pref_option_off)
            else -> if (ue.startsWith("Dynamic")) getString(R.string.pref_option_dynamic) else ue
        }
        binding.btnMenuHdrUe.text = CameraBentoDeckView.formatProTelemetry(
            label = getString(R.string.preset_editor_hdr_ue_label),
            value = ueValue,
            isTabActive = false,
            isValueManual = draft.hdrUnderexposureMode != null,
            context = ctx,
            maxChars = 0
        )
    }

    private fun renderToneSliders(draft: ScenePresetDraft) {
        val adj = draft.renderAdjustments
        setSliderSafely(binding.sliderExposure, adj.exposure)
        binding.tvExposureValue.text = String.format(Locale.US, "%+.2f", adj.exposure)

        setSliderSafely(binding.sliderContrast, adj.contrast)
        binding.tvContrastValue.text = String.format(Locale.US, "%+.2f", adj.contrast)

        setSliderSafely(binding.sliderHighlights, adj.highlights)
        binding.tvHighlightsValue.text = String.format(Locale.US, "%+.2f", adj.highlights)

        setSliderSafely(binding.sliderShadows, adj.shadows)
        binding.tvShadowsValue.text = String.format(Locale.US, "%+.2f", adj.shadows)

        setSliderSafely(binding.sliderWhites, adj.whites)
        binding.tvWhitesValue.text = String.format(Locale.US, "%+.2f", adj.whites)

        setSliderSafely(binding.sliderBlacks, adj.blacks)
        binding.tvBlacksValue.text = String.format(Locale.US, "%+.2f", adj.blacks)

        setSliderSafely(binding.sliderSaturation, adj.saturation)
        binding.tvSaturationValue.text = String.format(Locale.US, "%+.2f", adj.saturation)
    }

    private fun renderColorSection(draft: ScenePresetDraft) {
        val ctx = requireContext()
        val adj = draft.renderAdjustments
        styleSquircleToggle(binding.btnWbNeutral, adj.wbMode == 0)
        styleSquircleToggle(binding.btnWbAmbience, adj.wbMode == 1)
        styleSquircleToggle(binding.btnWbManual, adj.wbMode == 2)

        if (adj.wbMode == 2) {
            binding.layoutWbOffsets.visibility = View.GONE
            binding.layoutWbKelvin.visibility = View.VISIBLE
            setSliderSafely(binding.sliderWbKelvin, adj.wbManualTempK)
            binding.tvWbKelvinValue.text = "${adj.wbManualTempK.roundToInt()}K"
        } else {
            binding.layoutWbOffsets.visibility = View.VISIBLE
            binding.layoutWbKelvin.visibility = View.GONE
            setSliderSafely(binding.sliderWbTemp, adj.wbTempOffset)
            binding.tvWbTempValue.text = String.format(Locale.US, "%+d", adj.wbTempOffset.roundToInt())
            setSliderSafely(binding.sliderWbTint, adj.wbTintOffset)
            binding.tvWbTintValue.text = String.format(Locale.US, "%+d", adj.wbTintOffset.roundToInt())
        }

        val boundRecipe = draft.digitalFilmRecipe
        val filmValue = if (boundRecipe != null) {
            getString(DigitalEmulsionCatalog.findById(boundRecipe.emulsionId).nameResId)
        } else {
            getString(R.string.preset_editor_follow_global)
        }
        binding.btnMenuDigitalFilm.text = CameraBentoDeckView.formatProTelemetry(
            label = getString(R.string.preset_editor_digital_film_label),
            value = filmValue,
            isTabActive = false,
            isValueManual = boundRecipe != null,
            context = ctx
        )
        if (boundRecipe != null) {
            binding.btnMenuDigitalFilmPrint.visibility = View.VISIBLE
            val printValue = getString(DigitalPrintCatalog.findById(boundRecipe.printStyleId).nameResId)
            binding.btnMenuDigitalFilmPrint.text = CameraBentoDeckView.formatProTelemetry(
                label = getString(R.string.preset_editor_digital_film_print_label),
                value = printValue,
                isTabActive = false,
                isValueManual = true,
                context = ctx
            )
        } else {
            binding.btnMenuDigitalFilmPrint.visibility = View.GONE
        }

        val logValue = draft.log ?: getString(R.string.preset_editor_follow_global)
        binding.btnMenuTargetLog.text = CameraBentoDeckView.formatProTelemetry(
            label = getString(R.string.preset_editor_log_label),
            value = logValue,
            isTabActive = false,
            isValueManual = draft.log != null,
            context = ctx
        )

        val lutValue = draft.lut?.removeSuffix(".cube")?.removeSuffix(".CUBE")
            ?: getString(R.string.preset_editor_follow_global)
        binding.btnMenuLut.text = CameraBentoDeckView.formatProTelemetry(
            label = getString(R.string.preset_editor_lut_label),
            value = lutValue,
            isTabActive = false,
            isValueManual = draft.lut != null,
            context = ctx,
            maxChars = 0
        )
    }

    private fun setSliderSafely(slider: Slider, targetValue: Float) {
        val clamped = targetValue.coerceIn(slider.valueFrom, slider.valueTo)
        if (abs(slider.value - clamped) > 0.004f) {
            slider.value = clamped
        }
    }

    private fun showRawSheet() {
        val options = listOf(
            getString(R.string.preset_editor_follow_global),
            getString(R.string.preset_editor_raw_force_on),
            getString(R.string.preset_editor_raw_force_off)
        )
        val current = when (viewModel.uiState.value.draft.saveRaw) {
            null -> 0
            true -> 1
            false -> 2
        }
        BentoSelectionBottomSheet.show(
            fragmentManager = childFragmentManager,
            title = getString(R.string.preset_editor_raw_label),
            options = options,
            selectedIndex = current,
            badge = "RAW"
        ) { which ->
            viewModel.updateSaveRaw(
                when (which) {
                    1 -> true
                    2 -> false
                    else -> null
                }
            )
        }
    }

    private fun showHdrBurstSheet() {
        val options = mutableListOf(getString(R.string.preset_editor_follow_global))
        options.addAll(PreferenceKeys.BURST_SIZES.map {
            getString(R.string.pref_burst_frames_count_format, it)
        })
        val currentBurst = viewModel.uiState.value.draft.hdrBurstCount?.toString()
        val selectedIndex = if (currentBurst == null) {
            0
        } else {
            (PreferenceKeys.BURST_SIZES.indexOf(currentBurst) + 1).coerceAtLeast(0)
        }
        BentoSelectionBottomSheet.show(
            fragmentManager = childFragmentManager,
            title = getString(R.string.preset_editor_hdr_burst_label),
            options = options,
            selectedIndex = selectedIndex,
            badge = "BURST"
        ) { which ->
            val count = if (which == 0) null else PreferenceKeys.BURST_SIZES[which - 1].toIntOrNull()
            viewModel.updateHdrBurstCount(count)
        }
    }

    private fun showHdrUnderexposureSheet() {
        val options = mutableListOf(getString(R.string.preset_editor_follow_global))
        options.addAll(PreferenceKeys.HDR_UNDEREXPOSURE_MODES.map { mode ->
            when {
                mode == "Off" -> getString(R.string.pref_option_off)
                mode.startsWith("Dynamic") -> getString(R.string.pref_option_dynamic)
                else -> mode
            }
        })
        val currentMode = viewModel.uiState.value.draft.hdrUnderexposureMode
        val selectedIndex = if (currentMode == null) {
            0
        } else {
            (PreferenceKeys.HDR_UNDEREXPOSURE_MODES.indexOf(currentMode) + 1).coerceAtLeast(0)
        }
        BentoSelectionBottomSheet.show(
            fragmentManager = childFragmentManager,
            title = getString(R.string.preset_editor_hdr_ue_label),
            options = options,
            selectedIndex = selectedIndex,
            badge = "EXPOSURE"
        ) { which ->
            val mode = if (which == 0) null else PreferenceKeys.HDR_UNDEREXPOSURE_MODES[which - 1]
            viewModel.updateHdrUnderexposureMode(mode)
        }
    }

    private fun showDigitalFilmSheet() {
        val emulsions = DigitalEmulsionCatalog.builtInEmulsions()
        val options = listOf(getString(R.string.preset_editor_follow_global)) +
            emulsions.map { getString(it.nameResId) }
        val currentId = viewModel.uiState.value.draft.digitalFilmRecipe?.emulsionId
        val selectedIndex = if (currentId == null) {
            0
        } else {
            val idx = emulsions.indexOfFirst { it.id == currentId }
            if (idx >= 0) idx + 1 else 0
        }
        BentoSelectionBottomSheet.show(
            fragmentManager = childFragmentManager,
            title = getString(R.string.preset_editor_digital_film_label),
            options = options,
            selectedIndex = selectedIndex,
            badge = "FILM"
        ) { which ->
            val selectedId = if (which == 0) null else emulsions[which - 1].id
            viewModel.updateDigitalFilmEmulsion(selectedId)
        }
    }

    private fun showDigitalFilmPrintSheet() {
        val prints = DigitalPrintCatalog.builtInPrintStyles()
        val options = prints.map { getString(it.nameResId) }
        val currentId = viewModel.uiState.value.draft.digitalFilmRecipe?.printStyleId
        val selectedIndex = prints.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        BentoSelectionBottomSheet.show(
            fragmentManager = childFragmentManager,
            title = getString(R.string.preset_editor_digital_film_print_label),
            options = options,
            selectedIndex = selectedIndex,
            badge = "PRINT"
        ) { which ->
            viewModel.updateDigitalFilmPrintStyle(prints[which].id)
        }
    }

    private fun showTargetLogSheet() {
        val curves = PreferenceKeys.LOG_CURVES.filter { it != "None" }
        val options = listOf(getString(R.string.preset_editor_follow_global)) + curves
        val currentLog = viewModel.uiState.value.draft.log
        val selectedIndex = if (currentLog == null) 0 else (curves.indexOf(currentLog) + 1).coerceAtLeast(0)
        BentoSelectionBottomSheet.show(
            fragmentManager = childFragmentManager,
            title = getString(R.string.preset_editor_log_label),
            options = options,
            selectedIndex = selectedIndex,
            badge = "LOG"
        ) { which ->
            val selected = if (which == 0) null else curves[which - 1]
            if (viewModel.updateLog(selected)) {
                DarkbagFeedback.showSnackbar(binding.root, R.string.preset_editor_lut_cleared_msg)
            }
        }
    }

    private fun showLutSheet() {
        val lutManager = LutManager(requireContext())
        val targetLog = viewModel.uiState.value.draft.log ?: "None"
        val items = lutManager.getLutsForLog(targetLog)
        val options = mutableListOf(getString(R.string.preset_editor_follow_global))
        options.addAll(items.map { item ->
            val baseName = item.name.removeSuffix(".cube").removeSuffix(".CUBE")
            when {
                !item.associatedLog.isNullOrEmpty() && item.associatedLog != LutManager.LOG_UNIVERSAL ->
                    "$baseName (${item.associatedLog})"
                else -> baseName
            }
        })
        val currentLut = viewModel.uiState.value.draft.lut
        val selectedIndex = if (currentLut == null) {
            0
        } else {
            val idx = items.indexOfFirst { it.name == currentLut }
            if (idx >= 0) idx + 1 else 0
        }
        BentoSelectionBottomSheet.show(
            fragmentManager = childFragmentManager,
            title = getString(R.string.preset_editor_lut_label),
            options = options,
            selectedIndex = selectedIndex,
            badge = "LUT"
        ) { which ->
            val selected = if (which == 0) null else items[which - 1].name
            viewModel.updateLut(selected)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

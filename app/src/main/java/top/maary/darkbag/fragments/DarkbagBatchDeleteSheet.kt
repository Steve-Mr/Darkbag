package top.maary.darkbag.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.setFragmentResult
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.color.MaterialColors
import top.maary.darkbag.R
import top.maary.darkbag.databinding.LayoutDarkbagBatchDeleteSheetBinding
import top.maary.darkbag.ui.applyDarkbagEdgeToEdge

class DarkbagBatchDeleteSheet : BottomSheetDialogFragment() {

    private var _binding: LayoutDarkbagBatchDeleteSheetBinding? = null
    private val binding get() = _binding!!

    private var selectedMode = MODE_ENTIRE_GROUP // 0: Entire Group, 1: RAW only, 2: Derivatives only, 3: CinemaDNG only
    private var selectedCount = 1
    private var hasRaw = true
    private var hasDerivatives = true
    private var hasCinemaDng = false

    var onDeleteConfirmed: ((Int) -> Unit)? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = LayoutDarkbagBatchDeleteSheetBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        applyDarkbagEdgeToEdge(contentContainer = view)
        selectedCount = arguments?.getInt(ARG_SELECTED_COUNT, 1) ?: 1
        hasRaw = arguments?.getBoolean(ARG_HAS_RAW, true) ?: true
        hasDerivatives = arguments?.getBoolean(ARG_HAS_DERIVATIVES, true) ?: true
        hasCinemaDng = arguments?.getBoolean(ARG_HAS_CINEMADNG, false) ?: false
        val currentVersionName = arguments?.getString(ARG_CURRENT_VERSION_NAME)
        val derivativeCount = arguments?.getInt(ARG_DERIVATIVE_COUNT, 1) ?: 1
        val hasMultipleDerivatives = selectedCount == 1 && derivativeCount >= 2 && !currentVersionName.isNullOrEmpty()

        binding.tvSubtitle.text = getString(R.string.gallery_delete_summary, selectedCount)
        binding.btnConfirmDelete.text = getString(R.string.gallery_delete_confirm_format, selectedCount)

        if (hasMultipleDerivatives) {
            binding.cardOptionCurrentJpg.visibility = View.VISIBLE
            binding.tvCurrentJpgTitle.text = getString(R.string.gallery_delete_option_current_derivative, currentVersionName)
            binding.tvJpgTitle.text = getString(R.string.gallery_delete_option_all_derivatives, derivativeCount)
            binding.tvJpgDesc.text = getString(R.string.gallery_delete_desc_all_derivatives)
            selectedMode = MODE_CURRENT_DERIVATIVE_ONLY
        } else {
            binding.cardOptionCurrentJpg.visibility = View.GONE
            binding.tvJpgTitle.text = getString(R.string.gallery_delete_option_jpg_only)
            binding.tvJpgDesc.text = getString(R.string.gallery_delete_desc_jpg_only)
        }

        // Adjust visibility according to format availability
        if (hasRaw && hasDerivatives) {
            binding.cardOptionGroup.visibility = View.VISIBLE
            binding.cardOptionRaw.visibility = View.VISIBLE
            binding.cardOptionJpg.visibility = View.VISIBLE
            if (!hasMultipleDerivatives) {
                selectedMode = MODE_ENTIRE_GROUP
            }
        } else if (hasRaw && !hasDerivatives) {
            binding.cardOptionGroup.visibility = View.GONE
            binding.cardOptionRaw.visibility = View.VISIBLE
            binding.cardOptionJpg.visibility = View.GONE
            binding.cardOptionCurrentJpg.visibility = View.GONE
            selectedMode = MODE_RAW_ONLY
        } else { // only Derivatives
            binding.cardOptionGroup.visibility = View.GONE
            binding.cardOptionRaw.visibility = View.GONE
            binding.cardOptionJpg.visibility = View.VISIBLE
            if (!hasMultipleDerivatives) {
                selectedMode = MODE_DERIVATIVES_ONLY
            }
        }

        binding.cardOptionCdng.visibility = if (hasCinemaDng) View.VISIBLE else View.GONE

        updateSelectionState(selectedMode)

        binding.cardOptionCurrentJpg.setOnClickListener {
            selectedMode = MODE_CURRENT_DERIVATIVE_ONLY
            updateSelectionState(MODE_CURRENT_DERIVATIVE_ONLY)
        }

        binding.cardOptionGroup.setOnClickListener {
            selectedMode = MODE_ENTIRE_GROUP
            updateSelectionState(MODE_ENTIRE_GROUP)
        }

        binding.cardOptionRaw.setOnClickListener {
            selectedMode = MODE_RAW_ONLY
            updateSelectionState(MODE_RAW_ONLY)
        }

        binding.cardOptionJpg.setOnClickListener {
            selectedMode = MODE_DERIVATIVES_ONLY
            updateSelectionState(MODE_DERIVATIVES_ONLY)
        }

        binding.cardOptionCdng.setOnClickListener {
            selectedMode = MODE_CINEMADNG_ONLY
            updateSelectionState(MODE_CINEMADNG_ONLY)
        }

        binding.btnConfirmDelete.setOnClickListener {
            onDeleteConfirmed?.invoke(selectedMode)
            setFragmentResult(REQUEST_KEY, Bundle().apply {
                putInt(BUNDLE_KEY_DELETE_MODE, selectedMode)
            })
            dismiss()
        }

        binding.btnCancel.setOnClickListener {
            dismiss()
        }
    }

    private fun updateSelectionState(mode: Int) {
        val primaryColor = MaterialColors.getColor(binding.root, android.R.attr.colorPrimary)
        val primaryContainer = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorPrimaryContainer)
        val onPrimaryContainer = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnPrimaryContainer)
        val onSurface = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSurface)
        val onSurfaceVariant = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSurfaceVariant)
        val surfaceColor = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorSurface)

        val density = resources.displayMetrics.density
        val strokeSelected = (1.5f * density).toInt()

        fun bindCard(
            card: com.google.android.material.card.MaterialCardView,
            titleView: android.widget.TextView,
            descView: android.widget.TextView,
            iconView: android.widget.ImageView,
            radioView: android.widget.ImageView,
            selected: Boolean
        ) {
            card.isSelected = selected
            card.strokeColor = if (selected) primaryColor else android.graphics.Color.TRANSPARENT
            card.strokeWidth = if (selected) strokeSelected else 0
            card.setCardBackgroundColor(if (selected) primaryContainer else surfaceColor)
            top.maary.darkbag.ui.bento.M3ExpressiveMotion.animateCardRadius(card, (if (selected) 10f else 14f) * density)
            titleView.setTextColor(if (selected) onPrimaryContainer else onSurface)
            descView.setTextColor(if (selected) onPrimaryContainer else onSurfaceVariant)
            radioView.setImageResource(if (selected) R.drawable.ic_check_circle else R.drawable.ic_radio_button_unchecked)
            radioView.setColorFilter(if (selected) onPrimaryContainer else onSurfaceVariant)
            iconView.setColorFilter(if (selected) onPrimaryContainer else onSurfaceVariant)
        }

        bindCard(
            binding.cardOptionCurrentJpg, binding.tvCurrentJpgTitle, binding.tvCurrentJpgDesc,
            binding.iconCurrentJpg, binding.radioCurrentJpg, mode == MODE_CURRENT_DERIVATIVE_ONLY
        )
        bindCard(
            binding.cardOptionGroup, binding.tvGroupTitle, binding.tvGroupDesc,
            binding.iconGroup, binding.radioGroup, mode == MODE_ENTIRE_GROUP
        )
        bindCard(
            binding.cardOptionRaw, binding.tvRawTitle, binding.tvRawDesc,
            binding.iconRaw, binding.radioRaw, mode == MODE_RAW_ONLY
        )
        bindCard(
            binding.cardOptionJpg, binding.tvJpgTitle, binding.tvJpgDesc,
            binding.iconJpg, binding.radioJpg, mode == MODE_DERIVATIVES_ONLY
        )
        bindCard(
            binding.cardOptionCdng, binding.tvCdngTitle, binding.tvCdngDesc,
            binding.iconCdng, binding.radioCdng, mode == MODE_CINEMADNG_ONLY
        )
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "DarkbagBatchDeleteSheet"
        const val REQUEST_KEY = "darkbagBatchDeleteRequest"
        const val BUNDLE_KEY_DELETE_MODE = "delete_mode"
        const val MODE_ENTIRE_GROUP = 0
        const val MODE_RAW_ONLY = 1
        const val MODE_DERIVATIVES_ONLY = 2
        const val MODE_CINEMADNG_ONLY = 3
        const val MODE_CURRENT_DERIVATIVE_ONLY = 4

        private const val ARG_SELECTED_COUNT = "selected_count"
        private const val ARG_HAS_RAW = "has_raw"
        private const val ARG_HAS_DERIVATIVES = "has_derivatives"
        private const val ARG_HAS_CINEMADNG = "has_cinemadng"
        private const val ARG_CURRENT_VERSION_NAME = "current_version_name"
        private const val ARG_DERIVATIVE_COUNT = "derivative_count"

        fun newInstance(
            selectedCount: Int,
            hasRaw: Boolean = true,
            hasDerivatives: Boolean = true,
            hasCinemaDng: Boolean = false,
            currentVersionName: String? = null,
            derivativeCount: Int = 1
        ): DarkbagBatchDeleteSheet {
            return DarkbagBatchDeleteSheet().apply {
                arguments = Bundle().apply {
                    putInt(ARG_SELECTED_COUNT, selectedCount)
                    putBoolean(ARG_HAS_RAW, hasRaw)
                    putBoolean(ARG_HAS_DERIVATIVES, hasDerivatives)
                    putBoolean(ARG_HAS_CINEMADNG, hasCinemaDng)
                    putString(ARG_CURRENT_VERSION_NAME, currentVersionName)
                    putInt(ARG_DERIVATIVE_COUNT, derivativeCount)
                }
            }
        }
    }
}

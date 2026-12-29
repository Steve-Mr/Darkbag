package top.maary.darkbag.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.FragmentManager
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import top.maary.darkbag.R
import top.maary.darkbag.databinding.BottomSheetBentoSelectionBinding
import top.maary.darkbag.databinding.ItemBentoSelectionOptionBinding
import kotlin.math.roundToInt

/**
 * Material 3 Expressive Bento modal bottom sheet for multi-select options
 * (e.g. customizable optical + digital focal length stops for volume key zoom).
 */
class BentoMultiSelectionBottomSheet : BottomSheetDialogFragment() {

    private var _binding: BottomSheetBentoSelectionBinding? = null
    private val binding get() = _binding!!

    private var title: String = ""
    private var badge: String? = null
    private var options: List<String> = emptyList()
    private var descriptions: List<String>? = null
    private var selectedIndices: MutableSet<Int> = linkedSetOf()
    private var minSelected: Int = 2
    private var minHint: String? = null
    private var onConfirmedListener: ((Set<Int>) -> Unit)? = null

    private var hintView: TextView? = null
    private var doneButton: MaterialButton? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val source = savedInstanceState ?: arguments
        if (source != null) {
            if (source.containsKey(ARG_TITLE)) title = source.getString(ARG_TITLE).orEmpty()
            if (source.containsKey(ARG_BADGE)) badge = source.getString(ARG_BADGE)
            if (source.containsKey(ARG_OPTIONS)) options = source.getStringArrayList(ARG_OPTIONS).orEmpty()
            if (source.containsKey(ARG_DESCRIPTIONS)) descriptions = source.getStringArrayList(ARG_DESCRIPTIONS)
            if (source.containsKey(ARG_SELECTED_INDICES)) {
                selectedIndices = source.getIntegerArrayList(ARG_SELECTED_INDICES)?.toMutableSet() ?: linkedSetOf()
            }
            if (source.containsKey(ARG_MIN_SELECTED)) minSelected = source.getInt(ARG_MIN_SELECTED, 2).coerceAtLeast(1)
            if (source.containsKey(ARG_MIN_HINT)) minHint = source.getString(ARG_MIN_HINT)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(ARG_TITLE, title)
        outState.putString(ARG_BADGE, badge)
        outState.putStringArrayList(ARG_OPTIONS, ArrayList(options))
        descriptions?.let { outState.putStringArrayList(ARG_DESCRIPTIONS, ArrayList(it)) }
        outState.putIntegerArrayList(ARG_SELECTED_INDICES, ArrayList(selectedIndices.sorted()))
        outState.putInt(ARG_MIN_SELECTED, minSelected)
        outState.putString(ARG_MIN_HINT, minHint)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetBentoSelectionBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val initialBottom = view.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, initialBottom + navBottom)
            insets
        }
        ViewCompat.requestApplyInsets(view)

        binding.tvSheetTitle.text = title
        if (!badge.isNullOrBlank()) {
            binding.tvSheetBadge.text = badge
            binding.tvSheetBadge.visibility = View.VISIBLE
        } else {
            binding.tvSheetBadge.visibility = View.GONE
        }

        appendFooter(binding.root as LinearLayout)
        populateOptions()
        updateFooterState()
    }

    private fun appendFooter(root: LinearLayout) {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        val colorOnSurfaceVariant = MaterialColors.getColor(
            root, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY
        )
        val colorError = MaterialColors.getColor(
            root, androidx.appcompat.R.attr.colorError, Color.RED
        )

        val hint = TextView(ctx).apply {
            text = minHint.orEmpty()
            textSize = 12f
            setTextColor(if (minHint.isNullOrBlank()) colorOnSurfaceVariant else colorError)
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (10 * density).roundToInt()
            }
        }
        hintView = hint
        root.addView(hint)

        val actionRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (12 * density).roundToInt()
            }
        }

        val selectAllBtn = MaterialButton(
            ctx, null, com.google.android.material.R.attr.materialButtonTonalStyle
        ).apply {
            text = ctx.getString(R.string.pref_volume_key_zoom_stops_select_all)
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                marginEnd = (4 * density).roundToInt()
            }
            setOnClickListener {
                selectedIndices = options.indices.toMutableSet()
                populateOptions()
                updateFooterState()
            }
        }

        val confirmBtn = MaterialButton(
            ctx, null, com.google.android.material.R.attr.materialButtonStyle
        ).apply {
            text = ctx.getString(R.string.composition_action_done)
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                marginStart = (4 * density).roundToInt()
            }
            setOnClickListener {
                if (selectedIndices.size < minSelected) return@setOnClickListener
                onConfirmedListener?.invoke(selectedIndices.toSet())
                dismiss()
            }
        }
        doneButton = confirmBtn

        actionRow.addView(selectAllBtn)
        actionRow.addView(confirmBtn)
        root.addView(actionRow)
    }

    private fun updateFooterState() {
        val valid = selectedIndices.size >= minSelected
        doneButton?.isEnabled = valid
        hintView?.visibility = if (!valid && !minHint.isNullOrBlank()) View.VISIBLE else View.GONE
    }

    private fun populateOptions() {
        val container = binding.containerBentoOptions
        container.removeAllViews()

        val ctx = requireContext()
        val inflater = LayoutInflater.from(ctx)
        val density = resources.displayMetrics.density

        val colorPrimary = MaterialColors.getColor(binding.root, android.R.attr.colorPrimary, Color.WHITE)
        val colorPrimaryContainer = MaterialColors.getColor(
            binding.root, com.google.android.material.R.attr.colorPrimaryContainer, Color.DKGRAY
        )
        val colorOnPrimaryContainer = MaterialColors.getColor(
            binding.root, com.google.android.material.R.attr.colorOnPrimaryContainer, colorPrimary
        )
        val colorSurface = MaterialColors.getColor(
            binding.root, com.google.android.material.R.attr.colorSurface, Color.WHITE
        )
        val colorOnSurface = MaterialColors.getColor(
            binding.root, com.google.android.material.R.attr.colorOnSurface, Color.BLACK
        )
        val colorOnSurfaceVariant = MaterialColors.getColor(
            binding.root, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY
        )

        val stroke1_5dp = (1.5f * density).toInt()
        val radius10dp = 10f * density
        val radius14dp = 14f * density

        options.forEachIndexed { index, optionText ->
            val itemBinding = ItemBentoSelectionOptionBinding.inflate(inflater, container, false)
            val isSelected = index in selectedIndices

            if (index == options.lastIndex) {
                (itemBinding.root.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin = 0
            }

            itemBinding.tvOptionTitle.text = optionText
            val desc = descriptions?.getOrNull(index)
            if (!desc.isNullOrBlank()) {
                itemBinding.tvOptionDesc.text = desc
                itemBinding.tvOptionDesc.visibility = View.VISIBLE
            } else {
                itemBinding.tvOptionDesc.visibility = View.GONE
            }
            itemBinding.tvOptionBadge.visibility = View.GONE

            if (isSelected) {
                itemBinding.cardOption.setCardBackgroundColor(colorPrimaryContainer)
                itemBinding.cardOption.radius = radius10dp
                itemBinding.cardOption.strokeColor = colorPrimary
                itemBinding.cardOption.strokeWidth = stroke1_5dp
                itemBinding.ivOptionCheck.visibility = View.VISIBLE
                itemBinding.ivOptionCheck.imageTintList = ColorStateList.valueOf(colorOnPrimaryContainer)
                itemBinding.tvOptionTitle.setTextColor(colorOnPrimaryContainer)
                itemBinding.tvOptionDesc.setTextColor(colorOnPrimaryContainer)
            } else {
                itemBinding.cardOption.setCardBackgroundColor(colorSurface)
                itemBinding.cardOption.radius = radius14dp
                itemBinding.cardOption.strokeWidth = 0
                itemBinding.ivOptionCheck.visibility = View.INVISIBLE
                itemBinding.tvOptionTitle.setTextColor(colorOnSurface)
                itemBinding.tvOptionDesc.setTextColor(colorOnSurfaceVariant)
            }

            itemBinding.cardOption.setOnClickListener {
                if (index in selectedIndices) {
                    selectedIndices.remove(index)
                } else {
                    selectedIndices.add(index)
                }
                populateOptions()
                updateFooterState()
            }

            container.addView(itemBinding.root)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        hintView = null
        doneButton = null
        _binding = null
    }

    companion object {
        private const val TAG = "BentoMultiSelectionBottomSheet"
        private const val ARG_TITLE = "arg_title"
        private const val ARG_BADGE = "arg_badge"
        private const val ARG_OPTIONS = "arg_options"
        private const val ARG_DESCRIPTIONS = "arg_descriptions"
        private const val ARG_SELECTED_INDICES = "arg_selected_indices"
        private const val ARG_MIN_SELECTED = "arg_min_selected"
        private const val ARG_MIN_HINT = "arg_min_hint"

        fun show(
            fragmentManager: FragmentManager,
            title: String,
            options: List<String>,
            selectedIndices: Set<Int>,
            minSelected: Int = 2,
            badge: String? = null,
            descriptions: List<String>? = null,
            minHint: String? = null,
            onConfirmed: (Set<Int>) -> Unit
        ): BentoMultiSelectionBottomSheet {
            val sheet = BentoMultiSelectionBottomSheet().apply {
                arguments = Bundle().apply {
                    putString(ARG_TITLE, title)
                    putString(ARG_BADGE, badge)
                    putStringArrayList(ARG_OPTIONS, ArrayList(options))
                    descriptions?.let { putStringArrayList(ARG_DESCRIPTIONS, ArrayList(it)) }
                    putIntegerArrayList(ARG_SELECTED_INDICES, ArrayList(selectedIndices.sorted()))
                    putInt(ARG_MIN_SELECTED, minSelected)
                    putString(ARG_MIN_HINT, minHint)
                }
                this.title = title
                this.badge = badge
                this.options = options
                this.descriptions = descriptions
                this.selectedIndices = selectedIndices.toMutableSet()
                this.minSelected = minSelected
                this.minHint = minHint
                this.onConfirmedListener = onConfirmed
            }
            sheet.show(fragmentManager, TAG)
            return sheet
        }
    }
}

package top.maary.darkbag.fragments

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.navigation.Navigation
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import top.maary.darkbag.R
import top.maary.darkbag.databinding.FragmentScenePresetManagementBinding
import top.maary.darkbag.models.ScenePreset
import top.maary.darkbag.models.ScenePresetCategory
import top.maary.darkbag.preset.ScenePresetResolver
import top.maary.darkbag.repository.ScenePresetRepository
import top.maary.darkbag.utils.LensType
import top.maary.darkbag.utils.PredictiveBackTransitions
import kotlin.math.roundToInt

class ScenePresetManagementFragment : Fragment() {

    private var _binding: FragmentScenePresetManagementBinding? = null
    private val binding get() = _binding!!

    private lateinit var presetRepository: ScenePresetRepository
    private lateinit var adapter: PresetManagementAdapter
    private var selectedCategory: ScenePresetCategory = ScenePresetCategory.ALL

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PredictiveBackTransitions.apply(this)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentScenePresetManagementBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        presetRepository = ScenePresetRepository.getInstance(requireContext())

        applyEdgeToEdgeInsets()
        setupHeaderActions()
        setupCategoryFilters()

        binding.rvPresetManagement.layoutManager = LinearLayoutManager(requireContext())
        adapter = PresetManagementAdapter()
        binding.rvPresetManagement.adapter = adapter

        updateList()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            updateList()
        }
    }

    private fun applyEdgeToEdgeInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.cardPresetHeader) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val lp = v.layoutParams as? ViewGroup.MarginLayoutParams
            val defaultMarginTop = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 8f, resources.displayMetrics
            ).toInt()
            lp?.topMargin = defaultMarginTop + systemBars.top
            v.layoutParams = lp
            insets
        }

        val initialBottom = binding.rvPresetManagement.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.rvPresetManagement) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, initialBottom + systemBars.bottom)
            insets
        }
    }

    private fun setupHeaderActions() {
        binding.btnBack.setOnClickListener {
            Navigation.findNavController(requireActivity(), R.id.fragment_container).navigateUp()
        }
        val openNewEditor = { navigateToEditor(null) }
        binding.btnHeaderAdd.setOnClickListener { openNewEditor() }
        binding.btnEmptyCreate.setOnClickListener { openNewEditor() }
    }

    private fun navigateToEditor(presetId: String?) {
        val navController = Navigation.findNavController(requireActivity(), R.id.fragment_container)
        if (navController.currentDestination?.id == R.id.scene_preset_management_fragment) {
            navController.navigate(
                ScenePresetManagementFragmentDirections.actionPresetManagementToEditor(presetId)
            )
        }
    }

    private fun setupCategoryFilters() {
        val filterOptions = listOf(
            ScenePresetCategory.ALL to R.string.preset_cat_all,
            ScenePresetCategory.NATURAL_LIGHT to R.string.preset_cat_natural,
            ScenePresetCategory.NIGHT_NEON to R.string.preset_cat_night,
            ScenePresetCategory.PORTRAIT_DAILY to R.string.preset_cat_daily,
            ScenePresetCategory.CUSTOM to R.string.preset_cat_custom
        )

        binding.layoutFilterContainer.removeAllViews()
        val density = resources.displayMetrics.density

        filterOptions.forEach { (cat, labelRes) ->
            val btn = MaterialButton(
                requireContext(),
                null,
                com.google.android.material.R.attr.materialButtonTonalStyle
            ).apply {
                val margin = (4 * density).roundToInt()
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (48 * density).roundToInt()
                ).apply {
                    setMargins(margin, 0, margin, 0)
                }
                text = getString(labelRes)
                tag = cat
                isAllCaps = false
                textSize = 12f
                insetTop = 0
                insetBottom = 0
                setPadding((14 * density).roundToInt(), 0, (14 * density).roundToInt(), 0)
                setOnClickListener {
                    selectedCategory = cat
                    updateFilterButtonStates()
                    updateList()
                }
            }
            binding.layoutFilterContainer.addView(btn)
        }
        updateFilterButtonStates()
    }

    private fun updateFilterButtonStates() {
        val density = resources.displayMetrics.density
        val colorPrimary = MaterialColors.getColor(binding.root, android.R.attr.colorPrimary)
        val colorPrimaryContainer = MaterialColors.getColor(
            binding.root, com.google.android.material.R.attr.colorPrimaryContainer
        )
        val colorOnPrimaryContainer = MaterialColors.getColor(
            binding.root, com.google.android.material.R.attr.colorOnPrimaryContainer
        )
        val colorSurfaceContainerHigh = MaterialColors.getColor(
            binding.root, com.google.android.material.R.attr.colorSurfaceContainerHigh
        )
        val colorOnSurface = MaterialColors.getColor(
            binding.root, com.google.android.material.R.attr.colorOnSurface
        )

        for (i in 0 until binding.layoutFilterContainer.childCount) {
            val btn = binding.layoutFilterContainer.getChildAt(i) as? MaterialButton ?: continue
            val cat = btn.tag as? ScenePresetCategory ?: continue
            val isSelected = cat == selectedCategory
            btn.isSelected = isSelected
            top.maary.darkbag.ui.bento.M3ExpressiveMotion.applyBentoButtonShape(btn, isActive = isSelected)
            if (isSelected) {
                btn.backgroundTintList = ColorStateList.valueOf(colorPrimaryContainer)
                btn.setTextColor(colorOnPrimaryContainer)
                btn.strokeColor = ColorStateList.valueOf(colorPrimary)
                btn.strokeWidth = (1.5f * density).roundToInt()
            } else {
                btn.backgroundTintList = ColorStateList.valueOf(colorSurfaceContainerHigh)
                btn.setTextColor(colorOnSurface)
                btn.strokeWidth = 0
            }
        }
    }

    private fun updateList() {
        val allPresets = presetRepository.getAllPresets()
        val activeId = presetRepository.getActivePreset()?.id
        val filtered = if (selectedCategory == ScenePresetCategory.ALL) {
            allPresets
        } else {
            allPresets.filter { it.category == selectedCategory }
        }

        if (filtered.isEmpty()) {
            binding.cardEmptyState.visibility = View.VISIBLE
            binding.rvPresetManagement.visibility = View.GONE
        } else {
            binding.cardEmptyState.visibility = View.GONE
            binding.rvPresetManagement.visibility = View.VISIBLE
        }

        adapter.submitList(filtered, activeId)
    }

    private fun lensShortLabel(type: LensType): String = when (type) {
        LensType.ULTRA_WIDE -> "0.5x"
        LensType.WIDE -> "1x"
        LensType.TELE -> "3x"
        LensType.UNKNOWN -> "1x"
    }

    private fun buildMetaSummary(preset: ScenePreset): String {
        val lenses = preset.captureConfig.preferredLensTypes.joinToString(" · ") { lensShortLabel(it) }
        val ev = "${ScenePresetResolver.formatEvStops(preset.captureConfig.evStops)} EV"
        val raw = when (preset.captureConfig.saveRaw) {
            true -> getString(R.string.preset_raw_required)
            false -> getString(R.string.preset_editor_raw_force_off)
            null -> getString(R.string.preset_raw_optional)
        }
        return "$lenses · $ev · $raw"
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private inner class PresetManagementAdapter : RecyclerView.Adapter<PresetManagementAdapter.ViewHolder>() {
        private var items: List<ScenePreset> = emptyList()
        private var activePresetId: String? = null

        fun submitList(list: List<ScenePreset>, activeId: String?) {
            val oldItems = items
            val oldActive = activePresetId
            items = list
            activePresetId = activeId

            val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize(): Int = oldItems.size
                override fun getNewListSize(): Int = list.size

                override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                    return oldItems[oldItemPosition].id == list[newItemPosition].id
                }

                override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                    val oldItem = oldItems[oldItemPosition]
                    val newItem = list[newItemPosition]
                    val oldIsActive = oldItem.id == oldActive
                    val newIsActive = newItem.id == activeId
                    return oldItem == newItem && oldIsActive == newIsActive
                }
            })
            diff.dispatchUpdatesTo(this)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_scene_preset, parent, false)
            return ViewHolder(view)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val preset = items[position]
            val ctx = holder.itemView.context
            val density = ctx.resources.displayMetrics.density
            val isActive = preset.id == activePresetId

            holder.tvName.text = preset.resolveName(ctx)
            holder.tvMeta.text = buildMetaSummary(preset)
            val tip = preset.resolveTip(ctx)
            if (tip.isBlank()) {
                holder.tvTip.visibility = View.GONE
            } else {
                holder.tvTip.visibility = View.VISIBLE
                holder.tvTip.text = tip
            }

            val colorPrimary = MaterialColors.getColor(holder.itemView, android.R.attr.colorPrimary)
            val colorOnPrimary = MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnPrimary)
            val colorPrimaryContainer = MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorPrimaryContainer)
            val colorOnPrimaryContainer = MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnPrimaryContainer)
            val colorSurface = MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorSurface)
            val colorSurfaceContainer = MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorSurfaceContainer)
            val colorSurfaceContainerHigh = MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorSurfaceContainerHigh)
            val colorOnSurface = MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnSurface)
            val colorOnSurfaceVariant = MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnSurfaceVariant)
            val colorError = MaterialColors.getColor(holder.itemView, androidx.appcompat.R.attr.colorError)

            holder.card.isSelected = isActive
            if (isActive) {
                holder.card.radius = 10f * density
                holder.card.strokeWidth = (1.5f * density).roundToInt()
                holder.card.strokeColor = colorPrimary
                holder.card.setCardBackgroundColor(colorSurfaceContainerHigh)

                holder.tvActiveBadge.visibility = View.VISIBLE
                holder.tvActiveBadge.background = GradientDrawable().apply {
                    cornerRadius = 6f * density
                    setColor(colorPrimary)
                }
                holder.tvActiveBadge.setTextColor(colorOnPrimary)

                holder.iconContainer.background = GradientDrawable().apply {
                    cornerRadius = 10f * density
                    setColor(colorPrimary)
                }
                holder.ivIcon.imageTintList = ColorStateList.valueOf(colorOnPrimary)
            } else {
                holder.card.radius = 14f * density
                holder.card.strokeWidth = 0
                holder.card.strokeColor = Color.TRANSPARENT
                holder.card.setCardBackgroundColor(colorSurfaceContainer)
                holder.tvActiveBadge.visibility = View.GONE

                holder.iconContainer.background = GradientDrawable().apply {
                    cornerRadius = 10f * density
                    setColor(colorSurface)
                }
                holder.ivIcon.imageTintList = ColorStateList.valueOf(colorOnSurfaceVariant)
            }

            holder.tvName.setTextColor(colorOnSurface)
            holder.btnEdit.backgroundTintList = ColorStateList.valueOf(colorSurface)
            holder.btnEdit.iconTint = ColorStateList.valueOf(
                if (isActive) colorOnSurface else colorOnSurfaceVariant
            )

            holder.tvTypeBadge.text = ctx.getString(
                if (preset.isBuiltIn) R.string.preset_badge_builtin else R.string.preset_badge_custom
            )
            holder.tvTypeBadge.background = GradientDrawable().apply {
                cornerRadius = 6f * density
                setColor(if (preset.isBuiltIn) colorSurface else colorPrimaryContainer)
            }
            holder.tvTypeBadge.setTextColor(
                if (preset.isBuiltIn) colorOnSurfaceVariant else colorOnPrimaryContainer
            )

            holder.btnDelete.visibility = if (preset.isBuiltIn) View.GONE else View.VISIBLE
            holder.btnDelete.backgroundTintList = ColorStateList.valueOf(colorSurface)
            holder.btnDelete.iconTint = ColorStateList.valueOf(colorError)

            holder.card.setOnClickListener {
                presetRepository.setActivePresetId(if (isActive) null else preset.id)
                updateList()
            }

            holder.btnEdit.setOnClickListener {
                navigateToEditor(preset.id)
            }

            holder.btnDelete.setOnClickListener {
                val name = preset.resolveName(ctx)
                MaterialAlertDialogBuilder(ctx)
                    .setTitle(R.string.preset_delete_confirm_title)
                    .setMessage(ctx.getString(R.string.preset_delete_confirm_msg, name))
                    .setPositiveButton(R.string.btn_delete) { _, _ ->
                        presetRepository.deleteCustomPreset(preset.id)
                        updateList()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val card: MaterialCardView = view.findViewById(R.id.card_preset_item)
            val iconContainer: FrameLayout = view.findViewById(R.id.layout_preset_icon_container)
            val ivIcon: ImageView = view.findViewById(R.id.iv_preset_icon)
            val tvName: TextView = view.findViewById(R.id.tv_preset_name)
            val tvActiveBadge: TextView = view.findViewById(R.id.tv_active_badge)
            val tvTypeBadge: TextView = view.findViewById(R.id.tv_preset_type_badge)
            val tvMeta: TextView = view.findViewById(R.id.tv_preset_meta)
            val tvTip: TextView = view.findViewById(R.id.tv_preset_tip)
            val btnEdit: MaterialButton = view.findViewById(R.id.btn_edit)
            val btnDelete: MaterialButton = view.findViewById(R.id.btn_delete)
        }
    }
}

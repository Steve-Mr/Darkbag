package top.maary.darkbag.ui.bento

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import top.maary.darkbag.R

/**
 * Standardized porcelain switch tile for Bento decks and settings menus.
 */
class BentoSwitchTile @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = com.google.android.material.R.attr.materialCardViewFilledStyle
) : MaterialCardView(context, attrs, defStyleAttr) {

    enum class BentoBadgeStyle {
        PRIMARY, SECONDARY, TERTIARY
    }

    internal val titleViewInternal: TextView
        get() = titleView
    internal val badgeViewInternal: TextView
        get() = badgeView

    private val titleView = TextView(context)
    private val badgeView = TextView(context)
    val switchView = MaterialSwitch(context)

    private var cardCheckedChangeListener: OnCheckedChangeListener? = null
    private var compoundCheckedChangeListener: CompoundButton.OnCheckedChangeListener? = null
    private var tileCheckedChangeListener: ((view: BentoSwitchTile, isChecked: Boolean) -> Unit)? = null
    private var isDispatching = false
    private var badgeStyle: BentoBadgeStyle = BentoBadgeStyle.SECONDARY
    var isCompactTile: Boolean = false
        private set
    var isOnColoredTray: Boolean = false
        private set

    override fun isChecked(): Boolean {
        return super.isChecked()
    }

    override fun setChecked(checked: Boolean) {
        val wasChecked = super.isChecked()
        if (wasChecked == checked) return
        @Suppress("SENSELESS_COMPARISON")
        if (switchView != null && switchView.isChecked != checked) {
            switchView.isChecked = checked
        }
        super.setChecked(checked)
        if (isCompactTile) updateCompactVisualState(animated = isLaidOut)
        if (wasChecked != super.isChecked()) {
            notifySecondaryListeners(super.isChecked())
        }
    }

    override fun toggle() {
        if (!isCheckable || !isEnabled) return
        val wasChecked = super.isChecked()
        val target = !wasChecked
        @Suppress("SENSELESS_COMPARISON")
        if (switchView != null && switchView.isChecked != target) {
            switchView.isChecked = target
        }
        super.toggle()
        if (isCompactTile) updateCompactVisualState(animated = isLaidOut)
        if (wasChecked != super.isChecked()) {
            notifySecondaryListeners(super.isChecked())
        }
    }

    private fun notifySecondaryListeners(checked: Boolean) {
        if (isDispatching) return
        isDispatching = true
        try {
            compoundCheckedChangeListener?.onCheckedChanged(switchView, checked)
            tileCheckedChangeListener?.invoke(this, checked)
        } finally {
            isDispatching = false
        }
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        @Suppress("SENSELESS_COMPARISON")
        if (switchView != null) {
            switchView.isEnabled = enabled
        }
        alpha = if (enabled) 1.0f else 0.5f
    }

    init {
        isCheckable = true
        isClickable = true
        isFocusable = true
        checkedIcon = null
        setOnClickListener {
            toggle()
        }
        val density = context.resources.displayMetrics.density

        radius = 14f * density
        strokeWidth = 0

        val colorSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurface, Color.WHITE)
        val colorOnSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, Color.BLACK)

        setCardBackgroundColor(ColorStateList.valueOf(colorSurface))
        setCardForegroundColor(ColorStateList.valueOf(Color.TRANSPARENT))
        val rippleColorInt = MaterialColors.getColor(this, android.R.attr.colorControlHighlight, Color.LTGRAY)
        rippleColor = ColorStateList.valueOf(rippleColorInt)

        var initialTitle: String? = null
        var initialBadge: String? = null
        var initialBadgeStyle = BentoBadgeStyle.SECONDARY
        var initialChecked = false
        if (attrs != null) {
            val a = context.obtainStyledAttributes(attrs, R.styleable.BentoSwitchTile, defStyleAttr, 0)
            try {
                initialTitle = a.getString(R.styleable.BentoSwitchTile_bentoSwitchTitle)
                initialBadge = a.getString(R.styleable.BentoSwitchTile_bentoSwitchBadge)
                val badgeStyleIdx = a.getInt(R.styleable.BentoSwitchTile_bentoSwitchBadgeStyle, 1)
                initialBadgeStyle = when (badgeStyleIdx) {
                    0 -> BentoBadgeStyle.PRIMARY
                    2 -> BentoBadgeStyle.TERTIARY
                    else -> BentoBadgeStyle.SECONDARY
                }
                initialChecked = a.getBoolean(R.styleable.BentoSwitchTile_bentoSwitchChecked, false)
                isCompactTile = a.getBoolean(R.styleable.BentoSwitchTile_bentoSwitchCompactTile, false)
                isOnColoredTray = a.getBoolean(R.styleable.BentoSwitchTile_bentoSwitchOnColoredTray, false)
            } finally {
                a.recycle()
            }
        }
        badgeStyle = initialBadgeStyle

        titleView.apply {
            textSize = 13f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(colorOnSurface)
        }
        badgeView.apply {
            textSize = 9.5f
            setTypeface(typeface, Typeface.BOLD)
            setPaddingRelative((6 * density).toInt(), (1 * density).toInt(), (6 * density).toInt(), (1 * density).toInt())
            visibility = View.GONE
        }
        switchView.apply {
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        rebuildLayout(isCompactTile)

        if (initialTitle != null) setTitle(initialTitle)
        if (initialBadge != null) setBadge(initialBadge, initialBadgeStyle)
        isChecked = initialChecked
        updateVisualState(animated = false)
    }

    fun setCompactTile(compact: Boolean) {
        if (isCompactTile == compact) return
        isCompactTile = compact
        rebuildLayout(compact)
        updateVisualState(animated = false)
    }

    private fun detachFromParent(view: View) {
        (view.parent as? ViewGroup)?.removeView(view)
    }

    private fun rebuildLayout(compact: Boolean) {
        val density = context.resources.displayMetrics.density
        detachFromParent(titleView)
        detachFromParent(badgeView)
        detachFromParent(switchView)
        removeAllViews()

        if (compact) {
            minimumHeight = (74f * density).toInt()
            val pad = (10 * density).toInt()
            val rootLayout = LinearLayout(context).apply {
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
                orientation = LinearLayout.VERTICAL
                setPaddingRelative(pad, pad, pad, pad)
            }
            // Title ALWAYS sits on top; badge + switch sit cleanly in the bottom row.
            titleView.layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            val bottomRow = LinearLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = (6 * density).toInt()
                }
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            badgeView.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            switchView.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            bottomRow.addView(badgeView)
            bottomRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1.0f))
            bottomRow.addView(switchView)

            rootLayout.addView(titleView)
            rootLayout.addView(bottomRow)
            addView(rootLayout)
        } else {
            minimumHeight = (48f * density).toInt()
            val rootLayout = LinearLayout(context).apply {
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPaddingRelative((10 * density).toInt(), 0, (10 * density).toInt(), 0)
            }
            titleView.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f)
            badgeView.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = (6 * density).toInt()
            }
            switchView.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            rootLayout.addView(titleView)
            rootLayout.addView(badgeView)
            rootLayout.addView(switchView)
            addView(rootLayout)
        }
    }

    private fun updateVisualState(animated: Boolean) {
        val density = context.resources.displayMetrics.density
        if (!isCompactTile) {
            val bg = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurface, Color.WHITE)
            val fg = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
            setCardBackgroundColor(ColorStateList.valueOf(bg))
            titleView.setTextColor(fg)
            radius = 14f * density
            return
        }
        updateCompactVisualState(animated)
    }

    private fun updateCompactVisualState(animated: Boolean) {
        val density = context.resources.displayMetrics.density
        val checked = isChecked
        val colorSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurface, Color.WHITE)
        val colorOnSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, Color.BLACK)

        val (bg, fg) = if (isOnColoredTray) {
            val colorTertiaryContainer = MaterialColors.getColor(this, com.google.android.material.R.attr.colorTertiaryContainer, colorSurface)
            val colorOnTertiaryContainer = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnTertiaryContainer, colorOnSurface)
            if (checked) {
                colorSurface to colorOnSurface
            } else {
                ColorUtils.blendARGB(colorTertiaryContainer, colorSurface, 0.55f) to colorOnTertiaryContainer
            }
        } else if (checked) {
            val (bgAttr, fgAttr) = when (badgeStyle) {
                BentoBadgeStyle.PRIMARY -> com.google.android.material.R.attr.colorPrimaryContainer to com.google.android.material.R.attr.colorOnPrimaryContainer
                BentoBadgeStyle.SECONDARY -> com.google.android.material.R.attr.colorSecondaryContainer to com.google.android.material.R.attr.colorOnSecondaryContainer
                BentoBadgeStyle.TERTIARY -> com.google.android.material.R.attr.colorTertiaryContainer to com.google.android.material.R.attr.colorOnTertiaryContainer
            }
            MaterialColors.getColor(this, bgAttr, Color.WHITE) to MaterialColors.getColor(this, fgAttr, Color.BLACK)
        } else {
            colorSurface to colorOnSurface
        }
        setCardBackgroundColor(ColorStateList.valueOf(bg))
        titleView.setTextColor(fg)
        val targetRadius = (if (checked) 20f else 14f) * density
        if (animated) {
            M3ExpressiveMotion.animateCardRadius(this, targetRadius)
        } else {
            radius = targetRadius
        }
    }

    fun setTitle(text: CharSequence) {
        titleView.text = text
    }

    val title: CharSequence?
        get() = titleView.text

    val badgeText: CharSequence?
        get() = badgeView.text

    fun setBadge(badgeText: CharSequence?, style: BentoBadgeStyle = BentoBadgeStyle.SECONDARY) {
        badgeStyle = style
        if (badgeText.isNullOrEmpty()) {
            badgeView.visibility = View.GONE
            return
        }
        badgeView.text = badgeText
        badgeView.visibility = View.VISIBLE

        when (style) {
            BentoBadgeStyle.PRIMARY -> {
                badgeView.setBackgroundResource(R.drawable.bg_bento_badge_primary)
                badgeView.setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimaryContainer, Color.WHITE))
            }
            BentoBadgeStyle.SECONDARY -> {
                badgeView.setBackgroundResource(R.drawable.bg_bento_badge_secondary)
                badgeView.setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSecondaryContainer, Color.CYAN))
            }
            BentoBadgeStyle.TERTIARY -> {
                badgeView.setBackgroundResource(R.drawable.bg_bento_badge_tertiary)
                badgeView.setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnTertiaryContainer, Color.MAGENTA))
            }
        }
    }

    override fun setCheckedIcon(checkedIcon: Drawable?) {
        super.setCheckedIcon(null)
    }

    override fun setCheckedIconResource(id: Int) {
        super.setCheckedIcon(null)
    }

    override fun setOnCheckedChangeListener(listener: OnCheckedChangeListener?) {
        super.setOnCheckedChangeListener(listener)
        this.cardCheckedChangeListener = listener
    }

    fun setOnCheckedChangeListener(listener: CompoundButton.OnCheckedChangeListener?) {
        this.compoundCheckedChangeListener = listener
    }

    fun setOnCheckedChangeListener(listener: ((view: BentoSwitchTile, isChecked: Boolean) -> Unit)?) {
        this.tileCheckedChangeListener = listener
    }
}

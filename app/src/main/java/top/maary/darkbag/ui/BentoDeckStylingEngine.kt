package top.maary.darkbag.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.MetricAffectingSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import top.maary.darkbag.R
import top.maary.darkbag.databinding.CameraUiContainerBinding
import top.maary.darkbag.models.ColorLook
import top.maary.darkbag.modes.CaptureMode
import top.maary.darkbag.ui.bento.BentoTrayCard
import top.maary.darkbag.ui.bento.M3ExpressiveMotion
import kotlin.math.roundToInt

/**
 * Material 3 Expressive / Bento Matrix styling and micro-telemetry formatter for
 * Darkbag's camera deck tiles, pills, mode switches, and outer deck container.
 */
object BentoDeckStylingEngine {

    /**
     * Styles the HDR+ Bento tile using Material 3 dynamic colors and squircle morphing.
     */
    @JvmStatic
    fun styleHdrPlusTile(binding: CameraUiContainerBinding, isHdrPlusEnabled: Boolean) {
        val card = binding.hdrPlusPill
        val label = binding.tvHdrStatus
        val density = card.resources.displayMetrics.density

        label.text = if (isHdrPlusEnabled) "HDR+" else "HDR"
        card.isSelected = isHdrPlusEnabled
        card.strokeColor = card.m3Color(android.R.attr.colorPrimary, Color.WHITE)
        card.strokeWidth = if (isHdrPlusEnabled) (1.5f * density).roundToInt() else 0
        if (isHdrPlusEnabled) {
            card.setCardBackgroundColor(card.m3Color(MaterialR.attr.colorPrimaryContainer, Color.DKGRAY))
            label.setTextColor(card.m3Color(MaterialR.attr.colorOnPrimaryContainer, Color.WHITE))
            M3ExpressiveMotion.animateCardRadius(card, 10f * density)
        } else {
            card.setCardBackgroundColor(card.m3Color(MaterialR.attr.colorSurface, Color.GRAY))
            label.setTextColor(card.m3Color(MaterialR.attr.colorOnSurface, Color.LTGRAY))
            M3ExpressiveMotion.animateCardRadius(card, 14f * density)
        }
    }

    /**
     * Styles the unified look swatch card using semantic look colors while preserving
     * crisp separation against colored capture mode trays (Half-Frame / Multi-Camera).
     */
    @JvmStatic
    fun styleLookTileCard(card: MaterialCardView, look: ColorLook, mode: CaptureMode) {
        val density = card.resources.displayMetrics.density
        val stroke15dp = (1.5f * density).roundToInt()
        val surface = card.m3Color(MaterialR.attr.colorSurface, Color.DKGRAY)
        val onSurface = card.m3Color(MaterialR.attr.colorOnSurface, Color.WHITE)
        val onSurfaceVariant = card.m3Color(MaterialR.attr.colorOnSurfaceVariant, Color.LTGRAY)

        val bg: Int
        val nameInk: Int
        val categoryInk: Int
        val strokeColorValue: Int
        val active: Boolean

        when (look) {
            is ColorLook.ModernFilm -> {
                active = true
                val seed = CameraLookSwatch.primarySeedColor(look, hasLut = false)
                strokeColorValue = top.maary.darkbag.ui.bento.ExpressiveColorHarmonizer.harmonizeSeed(card, seed)
                if (mode.isHalfFrame) {
                    bg = surface
                    nameInk = onSurface
                    categoryInk = onSurfaceVariant
                } else {
                    val (harmonizedBg, harmonizedInk) =
                        top.maary.darkbag.ui.bento.ExpressiveColorHarmonizer.harmonizedLookContainer(card, seed)
                    bg = harmonizedBg
                    nameInk = harmonizedInk
                    categoryInk = ColorUtils.setAlphaComponent(harmonizedInk, 200)
                }
            }
            is ColorLook.LogLut -> {
                if (look.requiresJpgOutput) {
                    active = true
                    strokeColorValue = card.m3Color(MaterialR.attr.colorSecondary, onSurface)
                    if (mode == CaptureMode.MULTI_CAMERA) {
                        bg = surface
                        nameInk = onSurface
                        categoryInk = onSurfaceVariant
                    } else {
                        bg = card.m3Color(MaterialR.attr.colorSecondaryContainer, surface)
                        val onSecondaryContainer = card.m3Color(MaterialR.attr.colorOnSecondaryContainer, onSurface)
                        nameInk = onSecondaryContainer
                        categoryInk = ColorUtils.setAlphaComponent(onSecondaryContainer, 200)
                    }
                } else {
                    active = false
                    bg = surface
                    nameInk = onSurface
                    categoryInk = onSurfaceVariant
                    strokeColorValue = Color.TRANSPARENT
                }
            }
            ColorLook.Everyday, is ColorLook.Standard -> {
                active = false
                bg = surface
                nameInk = onSurface
                categoryInk = onSurfaceVariant
                strokeColorValue = Color.TRANSPARENT
            }
        }

        card.isSelected = active
        card.setCardBackgroundColor(bg)
        card.strokeColor = strokeColorValue
        card.strokeWidth = if (active) stroke15dp else 0
        M3ExpressiveMotion.animateCardRadius(card, (if (active) 10f else 14f) * density)
        card.findViewById<TextView>(R.id.camera_look_category)?.setTextColor(categoryInk)
        card.findViewById<TextView>(R.id.camera_look_name)?.setTextColor(nameInk)
    }

    /**
     * Applies Material 3 Expressive Bento styling to a camera lens button.
     */
    @JvmStatic
    fun styleBentoLensButton(button: MaterialButton, isActive: Boolean, isDigitalCrop: Boolean) {
        val density = button.resources.displayMetrics.density
        val stroke15dp = (1.5f * density).roundToInt()
        val inConnectedGroup = button.parent is com.google.android.material.button.MaterialButtonGroup

        button.configureCompactTileButton()

        val colorPrimary = button.m3Color(android.R.attr.colorPrimary, Color.WHITE)
        val colorPrimaryContainer = button.m3Color(MaterialR.attr.colorPrimaryContainer, Color.DKGRAY)
        val colorOnPrimaryContainer = button.m3Color(MaterialR.attr.colorOnPrimaryContainer, colorPrimary)
        val colorSecondaryContainer = button.m3Color(MaterialR.attr.colorSecondaryContainer, Color.DKGRAY)
        val colorTertiary = button.m3Color(MaterialR.attr.colorTertiary, colorPrimary)
        val colorTertiaryContainer = button.m3Color(MaterialR.attr.colorTertiaryContainer, colorSecondaryContainer)
        val colorOnTertiaryContainer = button.m3Color(MaterialR.attr.colorOnTertiaryContainer, colorTertiary)
        val surface = button.m3Color(MaterialR.attr.colorSurface, Color.GRAY)
        val onSurface = button.m3Color(MaterialR.attr.colorOnSurface, Color.LTGRAY)

        button.isSelected = isActive
        button.setTypeface(null, if (isActive) Typeface.BOLD else Typeface.NORMAL)
        if (inConnectedGroup) {
            button.strokeWidth = 0
            when {
                isActive && !isDigitalCrop -> {
                    button.backgroundTintList = ColorStateList.valueOf(colorPrimaryContainer)
                    button.setTextColor(colorOnPrimaryContainer)
                    button.iconTint = ColorStateList.valueOf(colorOnPrimaryContainer)
                    applyLayoutWeight(button, 1.32f)
                }
                isActive && isDigitalCrop -> {
                    button.backgroundTintList = ColorStateList.valueOf(colorTertiaryContainer)
                    button.setTextColor(colorOnTertiaryContainer)
                    button.iconTint = ColorStateList.valueOf(colorOnTertiaryContainer)
                    applyLayoutWeight(button, 1.32f)
                }
                else -> {
                    button.backgroundTintList = ColorStateList.valueOf(surface)
                    button.setTextColor(onSurface)
                    button.iconTint = ColorStateList.valueOf(onSurface)
                    applyLayoutWeight(button, 1.0f)
                }
            }
        } else {
            when {
                isActive && !isDigitalCrop -> {
                    button.applyPillStyle(colorPrimaryContainer, colorOnPrimaryContainer, colorOnPrimaryContainer, colorPrimary, stroke15dp, true)
                    applyLayoutWeight(button, 1.25f)
                }
                isActive && isDigitalCrop -> {
                    button.applyPillStyle(colorTertiaryContainer, colorOnTertiaryContainer, colorOnTertiaryContainer, colorTertiary, stroke15dp, true)
                    applyLayoutWeight(button, 1.25f)
                }
                else -> {
                    button.applyPillStyle(surface, onSurface, onSurface, Color.TRANSPARENT, 0, false)
                    applyLayoutWeight(button, 1.0f)
                }
            }
        }
    }

    /**
     * Applies Material 3 Expressive Bento toggle tile styling.
     */
    @JvmStatic
    @JvmOverloads
    fun styleBentoToggleTile(
        button: MaterialButton,
        isActive: Boolean,
        isTertiaryAccent: Boolean = false
    ) {
        val density = button.resources.displayMetrics.density
        val stroke15dp = (1.5f * density).roundToInt()

        val colorPrimary = button.m3Color(android.R.attr.colorPrimary, Color.WHITE)
        val colorSecondaryContainer = button.m3Color(MaterialR.attr.colorSecondaryContainer, Color.DKGRAY)
        val colorOnSecondaryContainer = button.m3Color(MaterialR.attr.colorOnSecondaryContainer, Color.WHITE)
        val colorTertiary = button.m3Color(MaterialR.attr.colorTertiary, colorPrimary)
        val colorTertiaryContainer = button.m3Color(MaterialR.attr.colorTertiaryContainer, colorSecondaryContainer)
        val colorOnTertiaryContainer = button.m3Color(MaterialR.attr.colorOnTertiaryContainer, colorOnSecondaryContainer)
        val surface = button.m3Color(MaterialR.attr.colorSurface, Color.GRAY)
        val onSurface = button.m3Color(MaterialR.attr.colorOnSurface, Color.LTGRAY)

        button.isSelected = isActive
        when {
            isActive && isTertiaryAccent ->
                button.applyPillStyle(colorTertiaryContainer, colorOnTertiaryContainer, colorOnTertiaryContainer, colorTertiary, stroke15dp, true)
            isActive ->
                button.applyPillStyle(colorSecondaryContainer, colorOnSecondaryContainer, colorOnSecondaryContainer, colorPrimary, stroke15dp, true)
            else ->
                button.applyPillStyle(surface, onSurface, onSurface, Color.TRANSPARENT, 0, false)
        }
    }

    /**
     * Applies Material 3 Expressive Bento Matrix styling to the Focus Peaking quick-toggle badge.
     */
    @JvmStatic
    fun styleFocusPeakingBadge(button: MaterialButton, isActive: Boolean) {
        val density = button.resources.displayMetrics.density
        val radius13dp = (13f * density).roundToInt()
        val radius9dp = (9f * density).roundToInt()
        val stroke1dp = (1f * density).roundToInt()
        val stroke15dp = (1.5f * density).roundToInt()

        val colorTertiaryContainer = button.m3Color(MaterialR.attr.colorTertiaryContainer, Color.parseColor("#2E7D32"))
        val colorOnTertiaryContainer = button.m3Color(MaterialR.attr.colorOnTertiaryContainer, Color.WHITE)
        val colorTertiary = button.m3Color(MaterialR.attr.colorTertiary, Color.parseColor("#00E676"))
        val colorSurface = button.m3Color(MaterialR.attr.colorSurface, Color.WHITE)
        val colorOnSurface = button.m3Color(MaterialR.attr.colorOnSurface, Color.BLACK)
        val colorOutlineVariant = button.m3Color(MaterialR.attr.colorOutlineVariant, Color.LTGRAY)

        button.includeFontPadding = false
        button.insetTop = 0
        button.insetBottom = 0
        button.minWidth = 0
        button.minimumWidth = 0
        button.minHeight = 0
        button.minimumHeight = 0
        button.iconPadding = 0

        if (isActive) {
            button.cornerRadius = radius9dp
            button.backgroundTintList = ColorStateList.valueOf(colorTertiaryContainer)
            button.setTextColor(colorOnTertiaryContainer)
            button.strokeColor = ColorStateList.valueOf(colorTertiary)
            button.strokeWidth = stroke15dp
            button.elevation = 6f * density
        } else {
            button.cornerRadius = radius13dp
            button.backgroundTintList = ColorStateList.valueOf(colorSurface)
            button.setTextColor(colorOnSurface)
            button.strokeColor = ColorStateList.valueOf(colorOutlineVariant)
            button.strokeWidth = stroke1dp
            button.elevation = 4f * density
        }
    }

    /**
     * Applies Material 3 Expressive Bento Matrix styling to the bottom-left Scene Preset badge.
     */
    @JvmStatic
    fun styleScenePresetBadge(button: MaterialButton, isActive: Boolean, isModified: Boolean = false) {
        val density = button.resources.displayMetrics.density
        val radius13dp = (13f * density).roundToInt()
        val radius9dp = (9f * density).roundToInt()
        val stroke1dp = (1f * density).roundToInt()
        val stroke15dp = (1.5f * density).roundToInt()

        val colorPrimary = button.m3Color(android.R.attr.colorPrimary, Color.WHITE)
        val colorPrimaryContainer = button.m3Color(MaterialR.attr.colorPrimaryContainer, Color.DKGRAY)
        val colorOnPrimaryContainer = button.m3Color(MaterialR.attr.colorOnPrimaryContainer, Color.WHITE)
        val colorTertiary = button.m3Color(MaterialR.attr.colorTertiary, colorPrimary)
        val colorSurface = button.m3Color(MaterialR.attr.colorSurface, Color.WHITE)
        val colorOnSurface = button.m3Color(MaterialR.attr.colorOnSurface, Color.BLACK)
        val colorOutlineVariant = button.m3Color(MaterialR.attr.colorOutlineVariant, Color.LTGRAY)

        button.includeFontPadding = false
        button.insetTop = 0
        button.insetBottom = 0
        button.minWidth = 0
        button.minimumWidth = 0
        button.minHeight = 0
        button.minimumHeight = 0
        button.iconPadding = 0

        if (isActive) {
            button.cornerRadius = radius9dp
            button.backgroundTintList = ColorStateList.valueOf(colorPrimaryContainer)
            button.setTextColor(colorOnPrimaryContainer)
            button.strokeColor = ColorStateList.valueOf(if (isModified) colorTertiary else colorPrimary)
            button.strokeWidth = stroke15dp
            button.elevation = 6f * density
        } else {
            button.cornerRadius = radius13dp
            button.backgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(colorSurface, 220))
            button.setTextColor(colorOnSurface)
            button.strokeColor = ColorStateList.valueOf(colorOutlineVariant)
            button.strokeWidth = stroke1dp
            button.elevation = 4f * density
        }
    }

    /**
     * Styles the compact ✕ clear button paired with the active Scene Preset badge.
     */
    @JvmStatic
    fun styleScenePresetClearButton(button: MaterialButton) {
        val density = button.resources.displayMetrics.density
        val radius9dp = (9f * density).roundToInt()
        val stroke15dp = (1.5f * density).roundToInt()

        val colorPrimary = button.m3Color(android.R.attr.colorPrimary, Color.WHITE)
        val colorPrimaryContainer = button.m3Color(MaterialR.attr.colorPrimaryContainer, Color.DKGRAY)
        val colorOnPrimaryContainer = button.m3Color(MaterialR.attr.colorOnPrimaryContainer, Color.WHITE)

        button.includeFontPadding = false
        button.insetTop = 0
        button.insetBottom = 0
        button.minWidth = 0
        button.minimumWidth = 0
        button.minHeight = 0
        button.minimumHeight = 0
        button.iconPadding = 0
        button.setPadding(0, 0, 0, 0)

        button.cornerRadius = radius9dp
        button.backgroundTintList = ColorStateList.valueOf(colorPrimaryContainer)
        button.setTextColor(colorOnPrimaryContainer)
        button.strokeColor = ColorStateList.valueOf(colorPrimary)
        button.strokeWidth = stroke15dp
        button.elevation = 6f * density
    }

    /**
     * Applies Material 3 Expressive styling to capture mode switch button.
     */
    @JvmStatic
    fun styleModeSwitchButton(button: MaterialButton, mode: CaptureMode) {
        val density = button.resources.displayMetrics.density
        val stroke15dp = (1.5f * density).roundToInt()

        val colorPrimary = button.m3Color(android.R.attr.colorPrimary, Color.WHITE)
        val colorSecondary = button.m3Color(MaterialR.attr.colorSecondary, colorPrimary)
        val colorSecondaryContainer = button.m3Color(MaterialR.attr.colorSecondaryContainer, Color.DKGRAY)
        val colorOnSecondaryContainer = button.m3Color(MaterialR.attr.colorOnSecondaryContainer, Color.WHITE)
        val colorTertiary = button.m3Color(MaterialR.attr.colorTertiary, colorPrimary)
        val colorTertiaryContainer = button.m3Color(MaterialR.attr.colorTertiaryContainer, colorSecondaryContainer)
        val colorOnTertiaryContainer = button.m3Color(MaterialR.attr.colorOnTertiaryContainer, colorOnSecondaryContainer)
        val surface = button.m3Color(MaterialR.attr.colorSurface, Color.GRAY)
        val onSurface = button.m3Color(MaterialR.attr.colorOnSurface, Color.LTGRAY)

        val isSpecial = mode != CaptureMode.NORMAL
        button.isSelected = isSpecial
        M3ExpressiveMotion.applyBentoButtonShape(button, isActive = isSpecial)
        when {
            mode.isHalfFrame -> {
                button.backgroundTintList = ColorStateList.valueOf(colorTertiaryContainer)
                button.iconTint = ColorStateList.valueOf(colorOnTertiaryContainer)
                button.strokeColor = ColorStateList.valueOf(colorTertiary)
                button.strokeWidth = stroke15dp
            }
            mode == CaptureMode.MULTI_CAMERA -> {
                button.backgroundTintList = ColorStateList.valueOf(colorSecondaryContainer)
                button.iconTint = ColorStateList.valueOf(colorOnSecondaryContainer)
                button.strokeColor = ColorStateList.valueOf(colorSecondary)
                button.strokeWidth = stroke15dp
            }
            else -> {
                button.backgroundTintList = ColorStateList.valueOf(surface)
                button.iconTint = ColorStateList.valueOf(onSurface)
                button.strokeColor = ColorStateList.valueOf(Color.TRANSPARENT)
                button.strokeWidth = 0
            }
        }
    }

    @JvmStatic
    fun styleModeSwitchButton(button: MaterialButton, isSpecialMode: Boolean) {
        styleModeSwitchButton(button, if (isSpecialMode) CaptureMode.HALF_FRAME_SBS else CaptureMode.NORMAL)
    }

    /**
     * Applies dynamic expressive container styling to the bottom island card.
     */
    @JvmStatic
    fun styleDeckCard(card: View, mode: CaptureMode) {
        val recipeCard = card.findViewById<View>(R.id.lut_switcher_button) as? MaterialCardView
        if (recipeCard != null) {
            val look = (recipeCard.getTag(R.id.tag_camera_look) as? ColorLook) ?: ColorLook.Everyday
            styleLookTileCard(recipeCard, look, mode)
        }
        if (card is BentoTrayCard) {
            card.setCaptureMode(mode)
            return
        }
        val cardView = card as? MaterialCardView ?: return
        val targetColor = when {
            mode.isHalfFrame -> cardView.m3Color(MaterialR.attr.colorTertiaryContainer, Color.DKGRAY)
            mode == CaptureMode.MULTI_CAMERA -> cardView.m3Color(MaterialR.attr.colorSecondaryContainer, Color.DKGRAY)
            else -> cardView.m3Color(MaterialR.attr.colorSurfaceContainer, Color.DKGRAY)
        }
        cardView.setCardBackgroundColor(ColorStateList.valueOf(targetColor))
        cardView.strokeWidth = 0
    }

    /**
     * Applies Material 3 Expressive Bento styling to Row 1 manual Pro telemetry buttons.
     */
    @JvmStatic
    fun styleBentoProPill(button: MaterialButton, isTabActive: Boolean, isValueManual: Boolean) {
        val density = button.resources.displayMetrics.density
        val stroke15dp = (1.5f * density).roundToInt()

        val colorPrimary = button.m3Color(android.R.attr.colorPrimary, Color.WHITE)
        val colorPrimaryContainer = button.m3Color(MaterialR.attr.colorPrimaryContainer, Color.DKGRAY)
        val colorOnPrimaryContainer = button.m3Color(MaterialR.attr.colorOnPrimaryContainer, Color.WHITE)
        val colorSecondaryContainer = button.m3Color(MaterialR.attr.colorSecondaryContainer, Color.DKGRAY)
        val colorOnSecondaryContainer = button.m3Color(MaterialR.attr.colorOnSecondaryContainer, Color.WHITE)
        val colorSurface = button.m3Color(MaterialR.attr.colorSurface, Color.GRAY)
        val colorOnSurface = button.m3Color(MaterialR.attr.colorOnSurface, Color.WHITE)

        button.isSelected = isTabActive
        M3ExpressiveMotion.applyBentoButtonShape(button, isActive = isTabActive || isValueManual)
        applyLayoutWeight(button, if (isTabActive) 1.3f else 1.0f)
        val isLiquidMeter = button is ProTelemetryButton
        when {
            isTabActive -> {
                button.backgroundTintList = ColorStateList.valueOf(if (isLiquidMeter) colorSurface else colorPrimaryContainer)
                button.strokeColor = ColorStateList.valueOf(colorPrimary)
                button.strokeWidth = stroke15dp
                button.setTextColor(if (isLiquidMeter) colorOnSurface else colorOnPrimaryContainer)
            }
            isValueManual -> {
                button.backgroundTintList = ColorStateList.valueOf(if (isLiquidMeter) colorSurface else colorSecondaryContainer)
                button.strokeColor = ColorStateList.valueOf(ColorUtils.setAlphaComponent(colorPrimary, 180))
                button.strokeWidth = stroke15dp
                button.setTextColor(if (isLiquidMeter) colorOnSurface else colorOnSecondaryContainer)
            }
            else -> {
                button.backgroundTintList = ColorStateList.valueOf(colorSurface)
                button.strokeWidth = 0
                button.setTextColor(colorOnSurface)
            }
        }
    }

    /**
     * Applies Bento styling to the Multi-Camera Pro Sync Link button.
     */
    @JvmStatic
    fun styleBentoProLink(button: MaterialButton, isLinked: Boolean) {
        val density = button.resources.displayMetrics.density
        val stroke15dp = (1.5f * density).roundToInt()

        val colorPrimary = button.m3Color(android.R.attr.colorPrimary, Color.WHITE)
        val colorSecondaryContainer = button.m3Color(MaterialR.attr.colorSecondaryContainer, Color.DKGRAY)
        val colorOnSecondaryContainer = button.m3Color(MaterialR.attr.colorOnSecondaryContainer, colorPrimary)
        val colorSurface = button.m3Color(MaterialR.attr.colorSurface, Color.GRAY)
        val colorOnSurfaceVariant = button.m3Color(MaterialR.attr.colorOnSurfaceVariant, Color.LTGRAY)

        button.isSelected = isLinked
        M3ExpressiveMotion.applyBentoButtonShape(button, isActive = isLinked)
        if (isLinked) {
            button.setIconResource(R.drawable.ic_link)
            button.iconTint = ColorStateList.valueOf(colorOnSecondaryContainer)
            button.strokeWidth = stroke15dp
            button.strokeColor = ColorStateList.valueOf(ColorUtils.setAlphaComponent(colorPrimary, 180))
            button.backgroundTintList = ColorStateList.valueOf(colorSecondaryContainer)
        } else {
            button.setIconResource(R.drawable.ic_link_off)
            button.iconTint = ColorStateList.valueOf(colorOnSurfaceVariant)
            button.strokeWidth = 0
            button.backgroundTintList = ColorStateList.valueOf(colorSurface)
        }
    }

    /**
     * Creates an ultra-compact two-line formatted label for 4-tier segmented buttons.
     */
    @JvmStatic
    @JvmOverloads
    fun formatCompactTierLabel(
        context: Context,
        title: String,
        subtitle: String = "",
        isActive: Boolean = false
    ): CharSequence {
        val text = if (subtitle.isNotEmpty()) "$title\n$subtitle" else title
        val builder = SpannableStringBuilder(text)
        val dm = context.resources.displayMetrics
        val titlePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10f, dm).roundToInt()
        val subPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9f, dm).roundToInt()

        val colorOnSurface = MaterialColors.getColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        val colorOnSurfaceVariant = MaterialColors.getColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.DKGRAY)
        val colorOnPrimaryContainer = MaterialColors.getColor(context, MaterialR.attr.colorOnPrimaryContainer, Color.WHITE)

        val (titleColor, subColor) = if (isActive) {
            colorOnPrimaryContainer to ColorUtils.setAlphaComponent(colorOnPrimaryContainer, 220)
        } else {
            colorOnSurface to colorOnSurfaceVariant
        }

        if (title.isNotEmpty()) {
            builder.applyLineStyle(0, title.length, titlePx, titleColor, letterSpacing = 0.04f)
        }
        val subStart = title.length + 1
        if (subStart < text.length) {
            builder.applyLineStyle(subStart, text.length, subPx, subColor)
        }
        return builder
    }

    /**
     * Strips `.cube` extension and returns clean best-effort recipe label.
     */
    @JvmStatic
    @JvmOverloads
    fun formatRecipeLabel(rawName: String?, fallback: String = "None"): String {
        if (rawName.isNullOrBlank()) return fallback
        val trimmed = rawName.trim()
        if (trimmed.equals("None", ignoreCase = true)) return fallback
        val stripped = if (trimmed.endsWith(".cube", ignoreCase = true)) {
            trimmed.substring(0, trimmed.length - 5).trim()
        } else {
            trimmed
        }
        return if (stripped.isNotBlank()) stripped else fallback
    }

    /**
     * Creates a sleek two-line formatted telemetry text using SpannableStringBuilder.
     */
    @JvmStatic
    @JvmOverloads
    fun formatProTelemetry(
        label: String,
        value: String,
        isTabActive: Boolean = false,
        isValueManual: Boolean = false,
        context: Context,
        maxChars: Int = 16
    ): CharSequence {
        val truncatedValue = if (maxChars > 0 && value.length > maxChars && !value.endsWith("…")) {
            value.take(maxChars - 1) + "…"
        } else {
            value
        }
        val text = "$label\n$truncatedValue"
        val builder = SpannableStringBuilder(text)
        val dm = context.resources.displayMetrics
        val labelPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9.5f, dm).roundToInt()
        val valuePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11.5f, dm).roundToInt()

        val manualInk = MaterialColors.getColor(context, MaterialR.attr.colorOnSecondaryContainer, Color.WHITE)
        val colorOnPrimaryContainer = MaterialColors.getColor(context, MaterialR.attr.colorOnPrimaryContainer, Color.WHITE)
        val colorOnSurface = MaterialColors.getColor(context, MaterialR.attr.colorOnSurface, Color.WHITE)
        val colorOnSurfaceVariant = MaterialColors.getColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.LTGRAY)

        val (labelColor, valueColor) = when {
            isTabActive -> ColorUtils.setAlphaComponent(colorOnPrimaryContainer, 215) to colorOnPrimaryContainer
            isValueManual -> ColorUtils.setAlphaComponent(manualInk, 215) to manualInk
            else -> colorOnSurfaceVariant to colorOnSurface
        }

        if (label.isNotEmpty()) {
            builder.applyLineStyle(0, label.length, labelPx, labelColor, letterSpacing = 0.08f)
        }
        val valueStart = label.length + 1
        if (valueStart < text.length) {
            builder.applyLineStyle(valueStart, text.length, valuePx, valueColor)
        }
        return builder
    }

    private fun View.m3Color(attr: Int, fallback: Int): Int =
        MaterialColors.getColor(this, attr, fallback)

    private fun MaterialButton.configureCompactTileButton() {
        gravity = Gravity.CENTER
        textAlignment = View.TEXT_ALIGNMENT_CENTER
        includeFontPadding = false
        insetTop = 0
        insetBottom = 0
        minHeight = 0
        minimumHeight = 0
        minWidth = 0
        minimumWidth = 0
        iconPadding = 0
        setPadding(0, 0, 0, 0)
    }

    private fun MaterialButton.applyPillStyle(
        bgColor: Int,
        textColor: Int,
        iconColor: Int,
        strokeColorValue: Int,
        strokeWidthPx: Int,
        isActive: Boolean
    ) {
        backgroundTintList = ColorStateList.valueOf(bgColor)
        setTextColor(textColor)
        iconTint = ColorStateList.valueOf(iconColor)
        strokeColor = ColorStateList.valueOf(strokeColorValue)
        strokeWidth = strokeWidthPx
        M3ExpressiveMotion.applyBentoButtonShape(this, isActive = isActive)
    }

    private fun SpannableStringBuilder.applyLineStyle(
        start: Int,
        end: Int,
        sizePx: Int,
        color: Int,
        letterSpacing: Float? = null
    ) {
        setSpan(AbsoluteSizeSpan(sizePx, false), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(StyleSpan(Typeface.BOLD), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (letterSpacing != null) {
            setSpan(ProLetterSpacingSpan(letterSpacing), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        setSpan(ForegroundColorSpan(color), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun applyLayoutWeight(button: MaterialButton, targetWeight: Float) {
        val lp = button.layoutParams
        if (lp is LinearLayout.LayoutParams && lp.weight != targetWeight) {
            lp.weight = targetWeight
            button.layoutParams = lp
        }
    }
}

private class ProLetterSpacingSpan(private val letterSpacing: Float) : MetricAffectingSpan() {
    override fun updateDrawState(tp: TextPaint) {
        tp.letterSpacing = letterSpacing
    }

    override fun updateMeasureState(textPaint: TextPaint) {
        textPaint.letterSpacing = letterSpacing
    }
}

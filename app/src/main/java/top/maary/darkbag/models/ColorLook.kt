package top.maary.darkbag.models

import android.content.Context
import android.os.Parcelable
import kotlinx.parcelize.Parcelize
import kotlinx.parcelize.IgnoredOnParcel
import top.maary.darkbag.R
import top.maary.darkbag.processor.ColorProcessor
import top.maary.darkbag.repository.DarkbagPreferences
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.ui.BentoDeckStylingEngine
import top.maary.darkbag.utils.LutManager
import java.io.File

/**
 * 色彩外观能力集 (ColorLookCapabilities).
 * 允许仅支持部分色彩模式的场景（如特定导出通道）声明可用范围。
 */
data class ColorLookCapabilities(
    val allowStandard: Boolean = true,
    val allowFilm: Boolean = true,
    val allowLogLut: Boolean = true
) {
    companion object {
        val ALL = ColorLookCapabilities()
        val VIDEO_EXPORT = ColorLookCapabilities()
    }
}

/**
 * 统一的 Bento 色彩外观遥测标签描述 (ColorLookBentoBadge).
 */
data class ColorLookBentoBadge(
    val primarySlotText: String,
    val secondarySlotText: String,
    val isPrimaryActive: Boolean,
    val isSecondaryActive: Boolean,
    val compactHeader: String,
    val compactValue: String,
    val isActive: Boolean,
    val isTertiaryAccent: Boolean = true
)

/**
 * 原生色彩管线可执行参数 (NativeColorLookParams).
 */
data class NativeColorLookParams(
    val colorEngineMode: Int,
    val targetLogIndex: Int,
    val lutPath: String?,
    val filmParams: FloatArray?
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as NativeColorLookParams
        if (colorEngineMode != other.colorEngineMode) return false
        if (targetLogIndex != other.targetLogIndex) return false
        if (lutPath != other.lutPath) return false
        if (filmParams != null) {
            if (other.filmParams == null) return false
            if (!filmParams.contentEquals(other.filmParams)) return false
        } else if (other.filmParams != null) {
            return false
        }
        return true
    }

    override fun hashCode(): Int {
        var result = colorEngineMode
        result = 31 * result + targetLogIndex
        result = 31 * result + (lutPath?.hashCode() ?: 0)
        result = 31 * result + (filmParams?.contentHashCode() ?: 0)
        return result
    }
}

/**
 * 统一色彩外观密封领域契约 (ColorLook).
 *
 * 彻底消除分散在相机、查看器、导出中心、批量调色、设置与原生管线之间的松散
 * `(targetLog, activeLut, colorEngineMode, filmRecipe)` 组合，确保新增任何色彩模式时
 * 在所有分支中获得编译期穷举校验。
 */
sealed interface ColorLook : Parcelable {

    @Parcelize
    data object Everyday : ColorLook {
        @IgnoredOnParcel const val ID = 5
        @IgnoredOnParcel const val LUT = "builtin://everyday-v1"
        @IgnoredOnParcel const val F_LOG2 = 3
    }

    @Parcelize
    data class Standard(
        val engineMode: Int = 2
    ) : ColorLook {
        companion object {
            fun engineDisplayName(engineMode: Int): String = when (engineMode) {
                0 -> "Khronos Neutral"
                1 -> "Natural Filmic"
                2 -> "Sony Uchimura"
                3 -> "Legacy ACES"
                else -> "Sony Uchimura"
            }
        }
    }

    @Parcelize
    data class LogLut(
        val logCurve: String = "None",
        val lutFileName: String? = null
    ) : ColorLook

    @Parcelize
    data class ModernFilm(
        val recipe: FilmRecipe = FilmRecipe()
    ) : ColorLook

    val requiresJpgOutput: Boolean
        get() = when (this) {
            Everyday, is Standard -> false
            is ModernFilm -> true
            is LogLut -> isLogActive(logCurve) || cleanLutName(lutFileName) != null
        }

    fun toBentoBadge(context: Context): ColorLookBentoBadge = when (this) {
        Everyday -> ColorLookBentoBadge(
            primarySlotText = context.getString(R.string.look_everyday),
            secondarySlotText = context.getString(R.string.color_look_label),
            isPrimaryActive = true,
            isSecondaryActive = false,
            compactHeader = context.getString(R.string.color_look_label),
            compactValue = context.getString(R.string.look_everyday),
            isActive = true,
            isTertiaryAccent = false
        )
        is Standard -> ColorLookBentoBadge(
            primarySlotText = context.getString(R.string.recipe_mode_standard),
            secondarySlotText = Standard.engineDisplayName(engineMode),
            isPrimaryActive = false,
            isSecondaryActive = false,
            compactHeader = context.getString(R.string.color_look_label),
            compactValue = context.getString(R.string.recipe_mode_standard),
            isActive = false
        )
        is ModernFilm -> {
            val filmLabel = context.getString(R.string.recipe_mode_film)
            val stockLabel = context.getString(recipe.stock.labelResId())
            ColorLookBentoBadge(
                primarySlotText = filmLabel,
                secondarySlotText = stockLabel,
                isPrimaryActive = true,
                isSecondaryActive = true,
                compactHeader = filmLabel,
                compactValue = stockLabel,
                isActive = true
            )
        }
        is LogLut -> {
            val logActive = isLogActive(logCurve)
            val cleanLut = cleanLutName(lutFileName)
            val lutActive = cleanLut != null
            val formattedLut = cleanLut?.let {
                BentoDeckStylingEngine.formatRecipeLabel(it, context.getString(R.string.camera_recipe_lut_off))
            }
            ColorLookBentoBadge(
                primarySlotText = if (logActive) logCurve else context.getString(R.string.camera_recipe_log_off),
                secondarySlotText = formattedLut ?: context.getString(R.string.camera_recipe_lut_off),
                isPrimaryActive = logActive,
                isSecondaryActive = lutActive,
                compactHeader = when {
                    lutActive -> context.getString(R.string.color_look_lut_label)
                    logActive -> context.getString(R.string.color_look_log_label)
                    else -> context.getString(R.string.color_look_label)
                },
                compactValue = when {
                    lutActive -> formattedLut!!
                    logActive -> logCurve
                    else -> context.getString(R.string.recipe_mode_standard)
                },
                isActive = logActive || lutActive
            )
        }
    }

    fun toNativeParams(
        context: Context,
        lutManager: LutManager = LutManager(context),
        fallbackStandardEngine: Int = 2
    ): NativeColorLookParams {
        val safeStandardEngine = fallbackStandardEngine.takeIf { it in 0..3 } ?: 2
        return when (this) {
            // The native Log/LUT implementation is private to this look, never serialized as a user LUT.
            Everyday -> NativeColorLookParams(2, Everyday.F_LOG2, Everyday.LUT, null)
            is Standard -> NativeColorLookParams(
                colorEngineMode = engineMode.takeIf { it in 0..3 } ?: safeStandardEngine,
                targetLogIndex = 0,
                lutPath = null,
                filmParams = null
            )
            is ModernFilm -> {
                try {
                    ColorProcessor.ensureFilmPackLoaded(context)
                } catch (_: UnsatisfiedLinkError) {
                    // JVM / Robolectric unit tests may invoke toNativeParams without loading native libs.
                }
                NativeColorLookParams(
                    colorEngineMode = ColorProcessor.COLOR_ENGINE_C41_FILM,
                    targetLogIndex = 0,
                    lutPath = null,
                    filmParams = recipe.toFloatArray()
                )
            }
            is LogLut -> {
                val logIdx = if (isLogActive(logCurve)) {
                    PreferenceKeys.LOG_CURVES.indexOf(logCurve).takeIf { it >= 0 } ?: 0
                } else {
                    0
                }
                val cleanLut = cleanLutName(lutFileName)
                val lutPath = cleanLut?.let { name ->
                    File(lutManager.lutDir, name).takeIf { it.exists() }?.absolutePath
                        ?: File(File(context.filesDir, "luts"), name).takeIf { it.exists() }?.absolutePath
                }
                NativeColorLookParams(
                    colorEngineMode = safeStandardEngine,
                    targetLogIndex = logIdx,
                    lutPath = lutPath,
                    filmParams = null
                )
            }
        }
    }

    fun toLegacyLogAndLut(): Pair<String, String?> = when (this) {
        is LogLut -> Pair(
            if (isLogActive(logCurve)) logCurve else "None",
            cleanLutName(lutFileName)
        )
        Everyday, is Standard, is ModernFilm -> Pair("None", null)
    }

    companion object {
        private fun isLogActive(logName: String?): Boolean =
            !logName.isNullOrBlank() && !logName.equals("None", ignoreCase = true)

        private fun cleanLutName(lutName: String?): String? =
            lutName?.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) }

        fun fromLegacy(
            logName: String?,
            lutName: String?,
            filmRecipe: FilmRecipe? = null,
            standardEngineMode: Int = 2
        ): ColorLook {
            val logActive = isLogActive(logName)
            val cleanLut = cleanLutName(lutName)
            return when {
                logActive || cleanLut != null -> LogLut(
                    logCurve = if (logActive) logName!! else "None",
                    lutFileName = cleanLut
                )
                filmRecipe != null -> ModernFilm(recipe = filmRecipe)
                standardEngineMode == ColorProcessor.COLOR_ENGINE_C41_FILM -> ModernFilm()
                standardEngineMode == Everyday.ID -> Everyday
                else -> Standard(
                    engineMode = standardEngineMode.takeIf { it != ColorProcessor.COLOR_ENGINE_C41_FILM } ?: 2
                )
            }
        }
    }
}

fun EditConfig.toColorLook(fallbackStandardEngine: Int = 2): ColorLook {
    val logActive = !log.isNullOrBlank() && !log.equals("None", ignoreCase = true)
    val cleanLut = lut?.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) }
    val safeStandard = colorEngineMode.takeIf { it in 0..3 } ?: fallbackStandardEngine.takeIf { it in 0..3 } ?: 2
    val logCurve = if (logActive) log.orEmpty() else "None"
    return when {
        logActive || cleanLut != null -> ColorLook.LogLut(
            logCurve = logCurve,
            lutFileName = cleanLut
        )
        colorEngineMode == ColorLook.Everyday.ID -> ColorLook.Everyday
        colorEngineMode == ColorProcessor.COLOR_ENGINE_C41_FILM ->
            ColorLook.ModernFilm(recipe = filmRecipe ?: FilmRecipe())
        else -> ColorLook.Standard(engineMode = safeStandard)
    }
}

fun EditConfig.withColorLook(
    look: ColorLook,
    fallbackStandardEngine: Int = 2
): EditConfig {
    val safeStandard = colorEngineMode.takeIf { it in 0..3 }
        ?: fallbackStandardEngine.takeIf { it in 0..3 }
        ?: 2
    return when (look) {
        ColorLook.Everyday -> copy(
            colorEngineMode = ColorLook.Everyday.ID,
            log = "None",
            lut = "None",
            filmRecipe = null
        )
        is ColorLook.Standard -> copy(
            colorEngineMode = look.engineMode.takeIf { it in 0..3 } ?: safeStandard,
            log = "None",
            lut = "None",
            filmRecipe = null
        )
        is ColorLook.ModernFilm -> copy(
            colorEngineMode = ColorProcessor.COLOR_ENGINE_C41_FILM,
            log = "None",
            lut = "None",
            filmRecipe = look.recipe
        )
        is ColorLook.LogLut -> {
            val normalizedLog = look.logCurve.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) } ?: "None"
            val normalizedLut = look.lutFileName?.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) } ?: "None"
            copy(
                colorEngineMode = safeStandard,
                log = normalizedLog,
                lut = normalizedLut,
                filmRecipe = null
            )
        }
    }
}

fun DarkbagPreferences.toColorLook(): ColorLook {
    val logActive = targetLog.isNotBlank() && !targetLog.equals("None", ignoreCase = true)
    val cleanLut = activeLut.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) }
    return when {
        logActive || cleanLut != null -> ColorLook.LogLut(
            logCurve = if (logActive) targetLog else "None",
            lutFileName = cleanLut
        )
        filmModeEnabled || colorEngineMode == ColorProcessor.COLOR_ENGINE_C41_FILM -> ColorLook.ModernFilm(recipe = toFilmRecipe())
        colorEngineMode == ColorLook.Everyday.ID -> ColorLook.Everyday
        else -> ColorLook.Standard(engineMode = colorEngineMode)
    }
}

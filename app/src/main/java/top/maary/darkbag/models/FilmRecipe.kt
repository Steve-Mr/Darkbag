package top.maary.darkbag.models

import android.os.Parcelable
import androidx.annotation.StringRes
import kotlinx.parcelize.Parcelize
import top.maary.darkbag.R

enum class FilmStock(val index: Int, val id: String, val isSlide: Boolean = false, val isMono: Boolean = false) {
    KODAK_PORTRA_160(0, "kodak_portra_160"),
    KODAK_PORTRA_400(1, "kodak_portra_400"),
    KODAK_GOLD_200(2, "kodak_gold_200"),
    KODAK_EKTAR_100(3, "kodak_ektar_100"),
    KODAK_VISION3_500T(4, "kodak_vision3_500t"),
    FUJIFILM_PRO_400H(5, "fujifilm_pro_400h"),
    FUJIFILM_PROVIA_100F(6, "fujifilm_provia_100f", isSlide = true),
    SILVER_MONO_400(7, "silver_mono_400", isMono = true);

    @StringRes
    fun labelResId(): Int = when (this) {
        KODAK_PORTRA_160 -> R.string.film_stock_portra_160
        KODAK_PORTRA_400 -> R.string.film_stock_portra_400
        KODAK_GOLD_200 -> R.string.film_stock_gold_200
        KODAK_EKTAR_100 -> R.string.film_stock_ektar_100
        KODAK_VISION3_500T -> R.string.film_stock_vision3_500t
        FUJIFILM_PRO_400H -> R.string.film_stock_pro_400h
        FUJIFILM_PROVIA_100F -> R.string.film_stock_provia_100f
        SILVER_MONO_400 -> R.string.film_stock_silver_400
    }

    companion object {
        fun fromIndex(index: Int): FilmStock =
            entries.getOrElse(index) { KODAK_PORTRA_400 }
    }
}

enum class FilmPaper(val index: Int, val id: String) {
    KODAK_PORTRA_ENDURA(0, "kodak_portra_endura"),
    FUJI_CRYSTAL_ARCHIVE(1, "fujifilm_crystal_archive_typeii"),
    KODAK_2383(2, "kodak_2383"),
    KODAK_ENDURA_PREMIER(3, "kodak_endura_premier");

    @StringRes
    fun labelResId(): Int = when (this) {
        KODAK_PORTRA_ENDURA -> R.string.film_paper_portra_endura
        FUJI_CRYSTAL_ARCHIVE -> R.string.film_paper_crystal_archive
        KODAK_2383 -> R.string.film_paper_kodak_2383
        KODAK_ENDURA_PREMIER -> R.string.film_paper_endura_premier
    }

    companion object {
        fun fromIndex(index: Int): FilmPaper =
            entries.getOrElse(index) { KODAK_PORTRA_ENDURA }
    }
}

enum class FilmViewMode(val index: Int) {
    POSITIVE(0),
    NEGATIVE(1);

    companion object {
        fun fromIndex(index: Int): FilmViewMode =
            if (index == NEGATIVE.index) NEGATIVE else POSITIVE
    }
}

enum class FilmLensCharacter(val index: Int) {
    CLEAN(0),
    SLR_35MM(1),
    COMPACT_35MM(2),
    DISPOSABLE(3);

    @StringRes
    fun labelResId(): Int = when (this) {
        CLEAN -> R.string.film_lens_clean
        SLR_35MM -> R.string.film_lens_slr
        COMPACT_35MM -> R.string.film_lens_compact
        DISPOSABLE -> R.string.film_lens_disposable
    }

    companion object {
        fun fromIndex(index: Int): FilmLensCharacter =
            entries.getOrElse(index) { CLEAN }
    }
}

/**
 * Physical film simulation recipe matching native `FilmRecipeNative`.
 * Packed into 8 floats for JNI / C++ transport:
 * [stockIndex, paperIndex, viewMode, grainScale, halationScale, scannerAuto, lensCharacter, exposureEv]
 */
@Parcelize
data class FilmRecipe(
    val stock: FilmStock = FilmStock.KODAK_PORTRA_400,
    val paper: FilmPaper = FilmPaper.KODAK_PORTRA_ENDURA,
    val viewMode: FilmViewMode = FilmViewMode.POSITIVE,
    val grainScale: Float = 1.0f,
    val halationScale: Float = 1.0f,
    val scannerAuto: Boolean = false,
    val lensCharacter: FilmLensCharacter = FilmLensCharacter.CLEAN,
    val exposureEv: Float = 0.0f
) : Parcelable {

    fun toFloatArray(): FloatArray = floatArrayOf(
        stock.index.toFloat(),
        paper.index.toFloat(),
        viewMode.index.toFloat(),
        grainScale.coerceIn(0.0f, 2.0f),
        halationScale.coerceIn(0.0f, 2.0f),
        if (scannerAuto) 1.0f else 0.0f,
        lensCharacter.index.toFloat(),
        exposureEv.coerceIn(-3.0f, 3.0f)
    )

    fun previewCacheKey(): Triple<Int, Int, Int> =
        Triple(stock.index, paper.index, viewMode.index)

    companion object {
        fun fromFloatArray(arr: FloatArray?): FilmRecipe {
            if (arr == null || arr.size < 7) return FilmRecipe()
            return FilmRecipe(
                stock = FilmStock.fromIndex(arr[0].toInt()),
                paper = FilmPaper.fromIndex(arr[1].toInt()),
                viewMode = FilmViewMode.fromIndex(arr[2].toInt()),
                grainScale = arr[3].coerceIn(0.0f, 2.0f),
                halationScale = arr[4].coerceIn(0.0f, 2.0f),
                scannerAuto = arr[5] > 0.5f,
                lensCharacter = FilmLensCharacter.fromIndex(arr[6].toInt()),
                exposureEv = if (arr.size >= 8) arr[7].coerceIn(-3.0f, 3.0f) else 0.0f
            )
        }
    }
}

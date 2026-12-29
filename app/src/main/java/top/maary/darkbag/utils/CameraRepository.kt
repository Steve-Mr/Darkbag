package top.maary.darkbag.utils

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.Log
import android.util.Range
import android.util.Size
import kotlin.math.abs
import kotlin.math.sqrt

data class LensInfo(
    val id: String,          // The Camera2 cameraId (e.g. "0", "1")
    val physicalId: String?, // Physical cameraId for logical multi-camera
    val sensorId: String,    // A unique identifier for the physical sensor
    val name: String,
    val focalLength: Float,
    val equivalentFocalLength: Float,
    val multiplier: Float,
    val type: LensType,
    val facing: Int,         // LENS_FACING_BACK or LENS_FACING_FRONT
    val isLogicalAuto: Boolean = false,
    val zoomRange: Range<Float>? = null,
    val isZoomPreset: Boolean = false,
    val targetZoomRatio: Float? = null,
    val useCamera2: Boolean = true
)

enum class LensType {
    ULTRA_WIDE,
    WIDE,
    TELE,
    UNKNOWN
}

data class UltraHighResSensorCapability(
    val supported: Boolean,
    val defaultRawSize: Size?,
    val maxResolutionRawSize: Size?,
    val areaRatio: Float
)

class CameraRepository(private val context: Context) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val TAG = "CameraRepository"

    companion object {
        // Global cache to persist across repository instances and fragment recreations
        private val idToCharsCache = java.util.concurrent.ConcurrentHashMap<String, CameraCharacteristics>()
        private var hasProbed = false
        private val probeLock = Any()

        const val VIRTUAL_TELE_2X_SUFFIX = "-virtual-tele-2x"

        fun getCharacteristics(cameraManager: CameraManager, id: String): CameraCharacteristics {
            return idToCharsCache.getOrPut(id) {
                cameraManager.getCameraCharacteristics(id)
            }
        }

        /**
         * Selects the optimal viewfinder preview resolution for SurfaceTexture.
         * Caps resolution at <= 1920x1440 to avoid choking the GPU on high-res sensors (e.g. 4096x3072),
         * while prioritizing 4:3 aspect ratio matching the sensor format.
         */
        fun selectOptimalPreviewSize(availableSizes: Array<android.util.Size>?): android.util.Size {
            val candidates = availableSizes
                ?.filter { it.width.toFloat() / it.height.toFloat() in 1.3f..1.4f }
            return candidates
                ?.filter { it.width <= 1920 && it.height <= 1440 }
                ?.maxByOrNull { it.width * it.height }
                ?: candidates?.minByOrNull { it.width * it.height }
                ?: android.util.Size(1440, 1080)
        }

        fun evaluateUltraHighResCapability(
            sdkInt: Int,
            capabilities: IntArray?,
            defaultRawSizes: Array<Size>?,
            maxResRawSizes: Array<Size>?
        ): UltraHighResSensorCapability {
            val defaultMax = defaultRawSizes?.maxByOrNull { it.width.toLong() * it.height.toLong() }
            val maxResMax = maxResRawSizes?.maxByOrNull { it.width.toLong() * it.height.toLong() }
            if (sdkInt < Build.VERSION_CODES.S) {
                return UltraHighResSensorCapability(false, defaultMax, null, 1.0f)
            }
            val hasUltraHighResCap = capabilities?.contains(
                CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR
            ) == true
            if (!hasUltraHighResCap || defaultMax == null || maxResMax == null) {
                return UltraHighResSensorCapability(false, defaultMax, maxResMax, 1.0f)
            }
            val defaultArea = defaultMax.width.toLong() * defaultMax.height.toLong()
            val maxArea = maxResMax.width.toLong() * maxResMax.height.toLong()
            if (defaultArea <= 0L || maxArea <= 0L) {
                return UltraHighResSensorCapability(false, defaultMax, maxResMax, 1.0f)
            }
            val areaRatio = maxArea.toFloat() / defaultArea.toFloat()
            return UltraHighResSensorCapability(
                supported = areaRatio >= 1.8f,
                defaultRawSize = defaultMax,
                maxResolutionRawSize = maxResMax,
                areaRatio = areaRatio
            )
        }

        fun probeUltraHighResCapability(chars: CameraCharacteristics): UltraHighResSensorCapability {
            val capabilities = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            val defaultMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val maxResMap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
            } else {
                null
            }
            return evaluateUltraHighResCapability(
                sdkInt = Build.VERSION.SDK_INT,
                capabilities = capabilities,
                defaultRawSizes = defaultMap?.getOutputSizes(ImageFormat.RAW_SENSOR),
                maxResRawSizes = maxResMap?.getOutputSizes(ImageFormat.RAW_SENSOR)
            )
        }

        /**
         * Expands a lens list (physical + virtual 2x presets) into the ordered list of
         * optical and built-in digital focal length stops eligible for volume-key stepping.
         */
        fun buildVolumeKeyZoomCandidates(
            presets: List<LensInfo>,
            presets1xProvider: (LensInfo) -> List<LensInfo>
        ): List<LensInfo> {
            val expanded = mutableListOf<LensInfo>()
            for (lens in presets) {
                if (lens.multiplier in 0.95f..1.05f && !lens.isZoomPreset) {
                    val subPresets = presets1xProvider(lens)
                    if (subPresets.isNotEmpty()) {
                        expanded.addAll(subPresets)
                    } else {
                        expanded.add(lens)
                    }
                } else {
                    expanded.add(lens)
                }
            }
            return expanded.distinctBy { it.sensorId }.sortedBy { it.multiplier }
        }

        /**
         * Applies user-selected stop filtering; falls back to all [candidates] when unset
         * or when fewer than 2 saved stops match the current device.
         */
        fun resolveActiveVolumeKeyZoomStops(
            candidates: List<LensInfo>,
            selectedSensorIds: Set<String>
        ): List<LensInfo> {
            if (selectedSensorIds.isEmpty()) return candidates
            val filtered = candidates.filter { it.sensorId in selectedSensorIds }
            return if (filtered.size >= 2) filtered else candidates
        }

        fun effectiveEquivalentFocalMm(lens: LensInfo): Int {
            val zoom = lens.targetZoomRatio ?: 1.0f
            return kotlin.math.round(lens.equivalentFocalLength * zoom).toInt().coerceAtLeast(1)
        }
    }

    private fun probeAllCameras() {
        if (hasProbed) return
        synchronized(probeLock) {
            if (hasProbed) return
            Log.d(TAG, "Performing one-time aggressive camera probe (0-63)")
            val probeIds = mutableSetOf<String>()
            probeIds.addAll(cameraManager.cameraIdList)
            for (i in 0..63) probeIds.add(i.toString())

            for (id in probeIds) {
                try {
                    getCharacteristics(cameraManager, id)
                } catch (e: Exception) {}
            }
            hasProbed = true
        }
    }

    fun enumerateCameras(facing: Int = CameraCharacteristics.LENS_FACING_BACK): List<LensInfo> {
        probeAllCameras()

        val availableLenses = mutableListOf<LensInfo>()
        val idToChars = idToCharsCache.filter { it.value.get(CameraCharacteristics.LENS_FACING) == facing }

        // 2. Baseline for Multipliers
        var mainWideEqFocal = 24f
        val facingCameraIds = idToChars.keys
        val mainId = if (facingCameraIds.contains("0")) "0" else if (facingCameraIds.contains("1")) "1" else facingCameraIds.firstOrNull()
        mainId?.let { id ->
            mainWideEqFocal = calculateEquivalentFocalLength(idToChars[id]!!)
        }

        // 3. Identify Anchor and All Physicals
        val currentFacingIds = idToChars.keys
        val anchorId = currentFacingIds.firstOrNull() ?: return emptyList()

        val anchorChars = idToChars[anchorId] ?: return emptyList()
        val zoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            anchorChars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        } else null

        // A. Add ALL facing-matched physical sensors found during probe
        for (id in currentFacingIds) {
            val chars = idToChars[id] ?: continue
            val isAnchor = id == anchorId
            val capabilities = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
            val isLogicalMulti = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)
            } else false

            val info = createLensInfo(
                id = id,
                physicalId = null,
                chars = chars,
                mainFocal35mm = mainWideEqFocal,
                facing = facing,
                isAuto = isLogicalMulti,
                zoomRange = if (isAnchor) zoomRange else null,
                useCamera2 = true
            )

            // Avoid adding duplicates (e.g. if we already have a lens with this sensorId)
            if (availableLenses.none { it.sensorId == info.sensorId }) {
                availableLenses.add(info)
            }
        }

        // B. Ensure we have at least the anchor camera
        if (availableLenses.none { it.id == anchorId && it.physicalId == null }) {
            availableLenses.add(createLensInfo(anchorId, null, anchorChars, mainWideEqFocal, facing, isAuto = false, zoomRange = zoomRange, useCamera2 = true))
        }

        // Sort by focal length multiplier
        return availableLenses.sortedBy { it.multiplier }
    }

    /**
     * Returns a unified list of physical lenses and digital focal length presets (28mm, 35mm, 2.0x).
     * Used for settings and UI logic.
     */
    fun getFocalLengthPresets(facing: Int = CameraCharacteristics.LENS_FACING_BACK): List<LensInfo> {
        val physicalLenses = enumerateCameras(facing)
        val nonAutoLenses = physicalLenses.filter { !it.isLogicalAuto }
        val baseLenses = if (nonAutoLenses.isNotEmpty()) {
            nonAutoLenses
        } else {
            physicalLenses.map { it.copy(name = String.format("%.1fx", it.multiplier), isLogicalAuto = false) }
        }

        // Deduplicate physical lenses that share the same multiplier (e.g. logical anchor + physical wide both 1.0x)
        val distinctPhysical = mutableListOf<LensInfo>()
        for (lens in baseLenses) {
            if (distinctPhysical.none { abs(it.multiplier - lens.multiplier) < 0.08f }) {
                distinctPhysical.add(lens)
            }
        }

        val result = distinctPhysical.toMutableList()

        // 2.0x virtual if no physical 2x exists (between 1.8x and 2.2x)
        val hasPhysical2x = distinctPhysical.any { it.multiplier in 1.8f..2.2f }
        if (!hasPhysical2x) {
            val mainWide = result.find { it.multiplier in 0.95f..1.05f }
            if (mainWide != null) {
                result.add(mainWide.copy(
                    sensorId = "${mainWide.sensorId}-virtual-2x",
                    name = "2.0x",
                    multiplier = mainWide.multiplier * 2.0f,
                    isZoomPreset = true,
                    targetZoomRatio = 2.0f
                ))
            }
        }

        // 2x crop for the largest physical tele lens (> 1.0x) - Back camera only
        if (facing == CameraCharacteristics.LENS_FACING_BACK) {
            val largestTele = result.filter { it.multiplier > 1.05f && !it.isZoomPreset }.maxByOrNull { it.multiplier }
            if (largestTele != null) {
                val virtualMultiplier = largestTele.multiplier * 2.0f
                result.add(largestTele.copy(
                    sensorId = "${largestTele.sensorId}${VIRTUAL_TELE_2X_SUFFIX}",
                    name = String.format("%.1fx", virtualMultiplier),
                    multiplier = virtualMultiplier,
                    isZoomPreset = true,
                    targetZoomRatio = 2.0f
                ))
            }
        }

        return result.sortedBy { it.multiplier }
    }

    /**
     * Returns presets for a telephoto lens (Native and 2.0x virtual).
     */
    fun getTelePresets(teleLens: LensInfo): List<LensInfo> {
        val result = mutableListOf<LensInfo>()
        // Native
        result.add(teleLens)
        // 2.0x Virtual Crop
        val virtualMultiplier = teleLens.multiplier * 2.0f
        result.add(teleLens.copy(
            sensorId = "${teleLens.sensorId}${VIRTUAL_TELE_2X_SUFFIX}",
            name = String.format("%.1fx", virtualMultiplier),
            multiplier = virtualMultiplier,
            isZoomPreset = true,
            targetZoomRatio = 2.0f
        ))
        return result
    }

    /**
     * Returns the "main wide" (1.0x) lens for a given facing.
     */
    fun getMainWideLens(facing: Int = CameraCharacteristics.LENS_FACING_BACK): LensInfo? {
        val lenses = enumerateCameras(facing)
        return lenses.find { it.multiplier in 0.95f..1.05f }
            ?: lenses.firstOrNull()
    }

    /**
     * Returns a unified list of both back and front cameras for settings.
     */
    fun getAllFocalLengthPresets(): List<LensInfo> {
        return getFocalLengthPresets(CameraCharacteristics.LENS_FACING_BACK) +
                getFocalLengthPresets(CameraCharacteristics.LENS_FACING_FRONT)
    }

    /**
     * Returns all optical and built-in digital focal length stops for volume-key zoom customization.
     */
    fun getVolumeKeyZoomCandidates(facing: Int = CameraCharacteristics.LENS_FACING_BACK): List<LensInfo> {
        val presets = getFocalLengthPresets(facing)
        return buildVolumeKeyZoomCandidates(presets) { mainWide -> get1xPresets(mainWide) }
    }

    fun getFacingOfSensorId(sensorId: String): Int {
        probeAllCameras()
        val rawId = if (sensorId.startsWith("c2-")) {
            sensorId.substring(3).split("-")[0]
        } else {
            sensorId.split("-")[0]
        }
        return idToCharsCache[rawId]?.get(CameraCharacteristics.LENS_FACING) ?: CameraCharacteristics.LENS_FACING_BACK
    }

    /**
     * Returns sub-presets for the 1.0x lens (24mm, 28mm, 35mm).
     */
    fun get1xPresets(mainWide: LensInfo): List<LensInfo> {
        val result = mutableListOf<LensInfo>()
        val mainEqFocal = mainWide.equivalentFocalLength
        val baseFocalInt = kotlin.math.round(mainEqFocal).toInt()
        val baseName = "${baseFocalInt}mm"

        // Base
        result.add(mainWide.copy(
            sensorId = "${mainWide.sensorId}-$baseName",
            name = baseName,
            multiplier = mainWide.multiplier,
            isZoomPreset = false, // Base 1.0x is not a crop
            targetZoomRatio = 1.0f
        ))

        // 28mm
        if (baseFocalInt <= 26) {
            val targetEq = 28f
            val zoom = targetEq / mainEqFocal
            result.add(mainWide.copy(
                sensorId = "${mainWide.sensorId}-28mm",
                name = "28mm",
                multiplier = mainWide.multiplier * zoom,
                isZoomPreset = true,
                targetZoomRatio = zoom
            ))
        }

        // 35mm
        if (baseFocalInt <= 33) {
            val targetEq = 35f
            val zoom = targetEq / mainEqFocal
            result.add(mainWide.copy(
                sensorId = "${mainWide.sensorId}-35mm",
                name = "35mm",
                multiplier = mainWide.multiplier * zoom,
                isZoomPreset = true,
                targetZoomRatio = zoom
            ))
        }
        return result
    }

    private fun createLensInfo(
        id: String,
        physicalId: String?,
        chars: CameraCharacteristics,
        mainFocal35mm: Float,
        facing: Int,
        isAuto: Boolean = false,
        name: String? = null,
        isPreset: Boolean = false,
        targetZoom: Float? = null,
        zoomRange: Range<Float>? = null,
        useCamera2: Boolean = true
    ): LensInfo {
        val eqFocal = calculateEquivalentFocalLength(chars)
        val f = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 0f
        val multiplier = eqFocal / mainFocal35mm

        val type = when {
            eqFocal < 22f -> LensType.ULTRA_WIDE
            eqFocal < 35f -> LensType.WIDE
            else -> LensType.TELE
        }

        var finalName = name ?: when {
            isAuto -> "Auto"
            else -> String.format("%.1fx", multiplier)
        }
        if (facing == CameraCharacteristics.LENS_FACING_FRONT) {
            finalName = "$finalName - Front"
        }
        val sensorId = if (useCamera2) "c2-$id" else (physicalId ?: "$id-${targetZoom ?: 0f}")

        return LensInfo(id, physicalId, sensorId, finalName, f, eqFocal, multiplier, type, facing, isAuto, zoomRange, isPreset, targetZoom, useCamera2)
    }

    private fun calculateEquivalentFocalLength(chars: CameraCharacteristics): Float {
        val focalLengths = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
        val sensorSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)

        if (focalLengths == null || sensorSize == null || focalLengths.isEmpty()) return 24f

        val f = focalLengths[0]
        val sw = sensorSize.width
        val sh = sensorSize.height

        val diag = sqrt((sw * sw + sh * sh).toDouble()).toFloat()
        return f * (43.27f / diag)
    }
}

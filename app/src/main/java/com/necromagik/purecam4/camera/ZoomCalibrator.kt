package com.necromagik.purecam4.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.Log
import java.util.Locale
import kotlin.math.hypot

data class ModuleCalibration(
    val id: String,
    val facing: String,
    val isLogical: Boolean,
    val physicalIds: Set<String>,
    val focalLengthMm: Float?,
    val eq35mm: Float?,
    val relativeToMain: Float?,
    val stdZoomRange: String,
    val maxDigitalZoom: Float?,
    val vendorMinZoom: Float?,
    val activeArray: String,
    val zoomRequestKeys: List<String>,
    val zoomCharKeys: List<String>
)

object ZoomCalibrator {

    private const val TAG = "PureCam4Calib"

    @Suppress("UNCHECKED_CAST")
    private fun <T> newCharKey(name: String, type: Class<T>): CameraCharacteristics.Key<T>? = runCatching {
        val ctor = CameraCharacteristics.Key::class.java.getConstructor(String::class.java, Class::class.java)
        ctor.newInstance(name, type) as CameraCharacteristics.Key<T>
    }.getOrNull()

    fun runCalibration(context: Context): Pair<List<ModuleCalibration>, String> {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val keyVendorMinZoom = newCharKey(
            "com.oneplus.camera2.staticMeta.availableMinDigitalZoom",
            Float::class.javaObjectType
        )

        val ids = runCatching { cm.cameraIdList.toList() }.getOrDefault(emptyList())

        // Сначала считаем эквивалентное фокусное (35мм) для основной камеры ID 0 как эталон 1.0x
        val mainEq35 = ids.firstOrNull { it == "0" }?.let { id ->
            runCatching { calcEq35mm(cm.getCameraCharacteristics(id)) }.getOrNull()
        }

        val results = mutableListOf<ModuleCalibration>()
        val report = StringBuilder()
        report.append("=== PureCam4 Zoom Calibrator ===\n")
        report.append("Visible IDs (${ids.size}): ${ids.joinToString()}\n\n")

        for (id in ids) {
            try {
                val c = cm.getCameraCharacteristics(id)
                val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
                    CameraCharacteristics.LENS_FACING_BACK -> "BACK"
                    CameraCharacteristics.LENS_FACING_FRONT -> "FRONT"
                    else -> "EXT"
                }

                val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
                val isLogical = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)
                val physIds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) c.physicalCameraIds else emptySet()

                val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
                val eq35 = calcEq35mm(c)
                val rel = if (eq35 != null && mainEq35 != null && mainEq35 > 0f) eq35 / mainEq35 else null

                val stdRange = c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.toString() ?: "n/a"
                val maxDig = c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM)
                val vendorMin = keyVendorMinZoom?.let { runCatching { c.get(it) }.getOrNull() }
                val activeArray = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.toShortString() ?: "n/a"

                val keywords = listOf("zoom", "scale", "sat", "package", "lens", "fusion", "master")
                val reqKeys = c.availableCaptureRequestKeys
                    .map { it.name }
                    .filter { name -> keywords.any { name.contains(it, ignoreCase = true) } }
                    .sorted()

                val charKeys = c.keys
                    .map { it.name }
                    .filter { name -> keywords.any { name.contains(it, ignoreCase = true) } }
                    .sorted()

                val item = ModuleCalibration(
                    id = id,
                    facing = facing,
                    isLogical = isLogical,
                    physicalIds = physIds,
                    focalLengthMm = focal,
                    eq35mm = eq35,
                    relativeToMain = rel,
                    stdZoomRange = stdRange,
                    maxDigitalZoom = maxDig,
                    vendorMinZoom = vendorMin,
                    activeArray = activeArray,
                    zoomRequestKeys = reqKeys,
                    zoomCharKeys = charKeys
                )
                results.add(item)

                report.append("----------------------------------------\n")
                report.append("ID [$id] ($facing) | ${if (isLogical) "LOGICAL phys=$physIds" else "PHYSICAL"}\n")
                report.append(
                    "Focal: ${focal?.let { String.format(Locale.US, "%.2fmm", it) } ?: "n/a"} | " +
                            "Eq35: ${eq35?.let { String.format(Locale.US, "%.1fmm", it) } ?: "n/a"} | " +
                            "RelZoom: ${rel?.let { String.format(Locale.US, "%.2fx", it) } ?: "n/a"}\n"
                )
                report.append("StdZoom: $stdRange | MaxDig: $maxDig | VendorMin: $vendorMin\n")
                report.append("ActiveArray: $activeArray\n")
                if (reqKeys.isNotEmpty()) {
                    report.append("RequestKeys (${reqKeys.size}):\n")
                    reqKeys.forEach { report.append("  • $it\n") }
                }
                if (charKeys.isNotEmpty()) {
                    report.append("CharKeys (${charKeys.size}):\n")
                    charKeys.forEach { report.append("  • $it\n") }
                }
            } catch (e: Exception) {
                report.append("ID [$id] ERROR: ${e.message}\n")
            }
        }

        val finalText = report.toString()
        // Выводим в Logcat построчно, чтобы Android не обрезал длинный текст
        finalText.lines().forEach { Log.i(TAG, it) }
        return results to finalText
    }

    private fun calcEq35mm(c: CameraCharacteristics): Float? {
        val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return null
        val sensor = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
        val diag = hypot(sensor.width.toDouble(), sensor.height.toDouble()).toFloat()
        if (diag <= 0f) return null
        // Диагональ полного кадра 35мм = 43.2666 мм
        return focal * (43.2666f / diag)
    }
}
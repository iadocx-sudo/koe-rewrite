package jp.himmel.silentcamera

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.Size

/** 端末がアプリに開放している写真サイズ */
class Caps(val id: String, val facing: Int?, val focal: Float?, val std: Size?, val high: Size?) {
    /** 標準より大きい「高画素」が開放されているか */
    val hasHigh get() = high != null && std != null && area(high) > area(std) * 1.2
    override fun toString() = "id=$id facing=$facing focal=$focal std=$std high=$high"

    companion object {
        fun area(s: Size?) = if (s == null) 0L else s.width.toLong() * s.height
        fun mp(s: Size?): String {
            val m = area(s) / 1_000_000.0
            return if (m >= 20) "${Math.round(m)}MP" else "%.1fMP".format(m)
        }

        fun of(c: Context, id: String): Caps {
            val ch = c.getSystemService(CameraManager::class.java).getCameraCharacteristics(id)
            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val std = map?.getOutputSizes(ImageFormat.JPEG)?.maxByOrNull { area(it) }
            val big = ArrayList<Size>()
            map?.getHighResolutionOutputSizes(ImageFormat.JPEG)?.let { big += it }
            if (Build.VERSION.SDK_INT >= 31)
                ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)?.let { m ->
                    m.getOutputSizes(ImageFormat.JPEG)?.let { big += it }
                    m.getHighResolutionOutputSizes(ImageFormat.JPEG)?.let { big += it }
                }
            return Caps(
                id, ch.get(CameraCharacteristics.LENS_FACING),
                ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull(),
                std, big.maxByOrNull { area(it) }
            )
        }

        fun dump(c: Context) = c.getSystemService(CameraManager::class.java).cameraIdList
            .joinToString("\n") { try { of(c, it).toString() } catch (e: Exception) { "id=$it $e" } }
    }
}

package jp.himmel.silentcamera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.util.Log
import androidx.camera.camera2.Camera2Config
import androidx.camera.core.CameraXConfig
import androidx.camera.core.impl.CameraFactory
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import kotlin.math.atan

/**
 * 一覧に出てこない超広角（0.6倍）を、CameraXで使えるようにする。
 * HyperOSは、普通のアプリが見る一覧（cameraIdList）から3台目以降を外しているだけで、
 * 番号を指定すれば、読むことも開くこともできる（2027/1/1、POCO X7 Proの実機で確認。超広角は「2」）。
 * CameraXは一覧にあるカメラしか使わないので、CameraXの持つ一覧に番号を足す。
 */
object Hidden {
    private const val TAG = "SilentCam"

    /** 足した超広角の番号。無い端末では null のまま */
    @Volatile var id: String? = null; private set

    private fun prefs(c: Context) = c.getSharedPreferences("hidden", Context.MODE_PRIVATE)
    /** カメラ全体が始まらなくなった時に、次から足さないようにする */
    fun off(c: Context) = prefs(c).edit().putBoolean("off", true).apply()
    fun isOff(c: Context) = prefs(c).getBoolean("off", false)

    /** 横の画角（度） */
    private fun angle(ch: CameraCharacteristics): Double? {
        val f = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull() ?: return null
        val w = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width ?: return null
        return if (f > 0 && w > 0) Math.toDegrees(2 * atan(w / (2.0 * f))) else null
    }

    private fun find(c: Context): String? {
        val m = c.getSystemService(CameraManager::class.java)
        val shown = m.cameraIdList.toSet()
        fun back(ch: CameraCharacteristics) = ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        val main = shown.map { m.getCameraCharacteristics(it) }.filter { back(it) }.mapNotNull { angle(it) }.maxOrNull() ?: return null
        return (0..9).map { "$it" }.filter { it !in shown }.mapNotNull { n ->
            try {
                val ch = m.getCameraCharacteristics(n)
                val ok = back(ch) && ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                    ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE) == true
                val a = angle(ch)
                if (ok && a != null && a > main * 1.15) n to a else null
            } catch (_: Exception) { null } // その番号は無い
        }.maxByOrNull { it.second }?.first
    }

    fun config(c: Context): CameraXConfig {
        val base = Camera2Config.defaultConfig()
        if (isOff(c)) return base
        return try {
            val org = base.getCameraFactoryProvider(null)!!
            val mine = Proxy.newProxyInstance(CameraFactory.Provider::class.java.classLoader, arrayOf(CameraFactory.Provider::class.java)) { _, m, a ->
                val r = try { if (a == null) m.invoke(org) else m.invoke(org, *a) } catch (e: InvocationTargetException) { throw e.targetException }
                if (r is CameraFactory) add(c, r)
                r
            } as CameraFactory.Provider
            CameraXConfig.Builder.fromConfig(base).setCameraFactoryProvider(mine).build()
        } catch (e: Throwable) { Log.w(TAG, "hidden config", e); base }
    }

    private fun add(c: Context, f: CameraFactory) = try {
        val n = find(c)
        if (n == null) Log.i(TAG, "HIDDEN none")
        else {
            val k = f.javaClass.getDeclaredField("mAvailableCameraIds").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST") val l = k.get(f) as MutableList<String>
            if (n !in l) l.add(n) // 最後に足す。標準のカメラの順番は変えない
            id = n
            Log.i(TAG, "HIDDEN added=$n ids=${f.availableCameraIds}")
        }
        Unit
    } catch (e: Throwable) { Log.w(TAG, "hidden", e); Unit }
}

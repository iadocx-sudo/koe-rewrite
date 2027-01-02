package jp.himmel.silentcamera

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.KeyguardManager
import android.app.StatusBarManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.Outline
import android.graphics.RenderEffect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import android.util.Rational
import android.util.Size
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.TorchState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

const val TAG = "SilentCam"

private const val MFB = "com.mediatek.mfnrfeature.mfbmode"
const val CLAUDE = "com.anthropic.claude"
private const val YELLOW = 0xFFFFC94D.toInt()
private const val DARK = 0xFF2A2A2A.toInt()
private const val FULL = 3

enum class Mode(val label: String) {
    PRO("プロ"), VIDEO("ビデオ"), PHOTO("写真"), PORTRAIT("ポートレート"), DOC("ドキュメント"), NIGHT("夜景")
}

/** 広告なし・無音のカメラ。音を鳴らす処理は一切持たない（画面タップの操作音も切っている） */
class MainActivity : ComponentActivity() {
    companion object { @Volatile var visible = false }

    private val prefs by lazy { getSharedPreferences("cam", Context.MODE_PRIVATE) }
    private val ui = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    private lateinit var root: FrameLayout
    private lateinit var area: FrameLayout
    private lateinit var back: FrameLayout
    private lateinit var mid: FrameLayout
    private lateinit var ctl: FrameLayout
    private lateinit var col: LinearLayout
    private lateinit var shades: List<View>
    private lateinit var edgeTop: View
    private lateinit var edgeBottom: View
    private var bars = androidx.core.graphics.Insets.NONE
    private lateinit var finder: PreviewView
    private lateinit var blink: View
    private lateinit var ring: View
    private lateinit var grid: View
    private lateinit var flashBtn: ImageView
    private lateinit var timerBtn: TextView
    private lateinit var ratioBtn: TextView
    private lateinit var keepBtn: TextView
    private lateinit var sizeBtn: TextView
    private lateinit var filterBtn: ImageView
    private lateinit var evBtn: ImageView
    private lateinit var thumb: ImageView
    private lateinit var shutter: View
    private lateinit var zoomRow: LinearLayout
    private lateinit var infoText: TextView
    private lateinit var countText: TextView
    private lateinit var qrChip: TextView
    private lateinit var panel: LinearLayout
    private lateinit var modeRow: LinearLayout
    private lateinit var strip: LinearLayout
    private lateinit var hint: TextView
    private lateinit var allBtn: TextView
    private lateinit var claudeBtn: TextView
    private lateinit var copyBtn: TextView
    private lateinit var pcBtn: TextView
    private lateinit var moreBtn: TextView
    private lateinit var rotatables: List<View>

    private var provider: ProcessCameraProvider? = null
    private var ext: ExtensionsManager? = null
    private var camera: Camera? = null
    private var capture: ImageCapture? = null
    private var video: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var mode = Mode.PHOTO
    private var front = false
    private var wide = false
    private var extOn = false
    private var rotation = Surface.ROTATION_0
    private var filter = "なし"
    private var timer = 0
    private var counting = false

    private val shots = ArrayList<Shot>()
    private var last: Shot? = null
    private var lastVideo: Uri? = null
    private var undo: List<Shot> = emptyList()
    private var pending = 0
    private var after: (() -> Unit)? = null
    private var cropper: View? = null

    // プロ：0=自動
    private var iso = 0
    private var expo = 0L
    private var wb = CaptureRequest.CONTROL_AWB_MODE_AUTO
    private var focus = -1f
    @Volatile private var liveIso = 100
    @Volatile private var liveExpo = 10_000_000L

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) { start(); offerTile(false) }
        else toast("カメラの許可が必要です。画面をタップするともう一度表示します")
    }
    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) toast("マイクが未許可のため、音声なしで録画します")
    }
    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        val ok = r.values.any { it }
        prefs.edit().putBoolean("gps", ok).apply()
        toast(if (ok) "写真に位置情報を付けます" else "位置情報は付けません")
    }

    private val tilt by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(deg: Int) {
                if (deg == ORIENTATION_UNKNOWN || recording != null) return
                // 境目でばたつかないよう、45度の前後15度は前の向きを保つ
                val r = when {
                    deg >= 330 || deg <= 30 -> Surface.ROTATION_0
                    deg in 60..120 -> Surface.ROTATION_270
                    deg in 150..210 -> Surface.ROTATION_180
                    deg in 240..300 -> Surface.ROTATION_90
                    else -> return
                }
                if (r == rotation) return
                rotation = r
                capture?.targetRotation = r
                video?.targetRotation = r
                applyCrop()
                val a = when (r) {
                    Surface.ROTATION_90 -> 90f
                    Surface.ROTATION_270 -> -90f
                    Surface.ROTATION_180 -> 180f
                    else -> 0f
                }
                rotatables.forEach { it.animate().rotation(a).setDuration(180).start() }
            }
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        buildUi()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    cropper != null -> closeCropper()
                    recording != null -> recording?.stop()
                    else -> moveTaskToBack(true)
                }
            }
        })
        worker.execute { try { Shots.purge(applicationContext) } catch (_: Exception) {} }
        Updater.schedule(this)
        Keeper.check(this)
        if (hasCamera()) start() else askCamera.launch(Manifest.permission.CAMERA)
    }

    override fun onStart() {
        super.onStart()
        visible = true
        tilt.enable()
        // 「残さない」を消し忘れて、残したい写真まで残らないのを防ぐ
        if (noKeep() && System.currentTimeMillis() - prefs.getLong("left", 0) > 30 * 60_000L) setNoKeep(false)
        else showKeep()
        ui.postDelayed(qrLoop, 1500)
    }

    override fun onPause() { super.onPause(); Keeper.soon(this) }

    override fun onStop() {
        visible = false
        prefs.edit().putLong("left", System.currentTimeMillis()).apply()
        tilt.disable()
        ui.removeCallbacks(qrLoop)
        counting = false
        super.onStop()
    }

    override fun onDestroy() { worker.shutdown(); super.onDestroy() }

    private fun has(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun hasCamera() = has(Manifest.permission.CAMERA)
    private fun noKeep() = prefs.getBoolean("nokeep", false)

    // ---- カメラ ----

    private fun start() {
        val f = ProcessCameraProvider.getInstance(this)
        f.addListener({
            try {
                val p = f.get(); provider = p; bind()
                val e = ExtensionsManager.getInstanceAsync(this, p)
                e.addListener({
                    try { ext = e.get(); Log.i(TAG, "EXT " + extNames()); buildModes() } catch (x: Exception) { Log.w(TAG, "ext", x) }
                }, mainExecutor)
            } catch (e: Exception) {
                // 足した超広角のせいで始まらない時は、次から足さない
                if (Hidden.id != null && provider == null) { Hidden.off(this); toast("0.6倍を外しました。アプリを開き直してください") }
                fail(e)
            }
        }, mainExecutor)
        thread { Log.i(TAG, "CAPS\n" + try { Caps.dump(this) } catch (e: Exception) { "$e" }) }
    }

    private fun hasExt(m: Int) = try { ext?.isExtensionAvailable(baseSelector(), m) == true } catch (_: Exception) { false }
    private fun extNames() = listOf(
        "ぼかし" to ExtensionMode.BOKEH, "夜景" to ExtensionMode.NIGHT, "HDR" to ExtensionMode.HDR,
        "美肌" to ExtensionMode.FACE_RETOUCH, "自動" to ExtensionMode.AUTO
    ).filter { hasExt(it.second) }.joinToString("・") { it.first }.ifEmpty { "なし" }

    private fun baseSelector(): CameraSelector {
        val p = provider ?: return CameraSelector.DEFAULT_BACK_CAMERA
        return when {
            front && p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
            p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
            else -> CameraSelector.DEFAULT_FRONT_CAMERA
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun idOf(i: CameraInfo) = Camera2CameraInfo.from(i).cameraId

    @OptIn(ExperimentalCamera2Interop::class)
    private fun <T> trait(k: CameraCharacteristics.Key<T>): T? =
        try { camera?.let { Camera2CameraInfo.from(it.cameraInfo).getCameraCharacteristic(k) } } catch (_: Exception) { null }

    /** 背面の標準レンズから切り替えられない、別扱いの超広角 */
    private fun wideInfo(p: ProcessCameraProvider): CameraInfo? = try {
        p.availableCameraInfos.filter {
            it.lensFacing == CameraSelector.LENS_FACING_BACK && it.intrinsicZoomRatio < 0.9f &&
                Caps.area(Caps.of(this, idOf(it)).std) > 4_000_000
        }.minByOrNull { it.intrinsicZoomRatio }
    } catch (e: Exception) { null }

    /** 倍率の表示。一覧に出てこない超広角は、標準カメラに合わせて0.6とする */
    private fun wideRatio(i: CameraInfo) = if (idOf(i) == Hidden.id) 0.6f else i.intrinsicZoomRatio

    @OptIn(ExperimentalCamera2Interop::class)
    private fun bind() {
        val p = provider ?: return
        if (isDestroyed) return
        try {
            val w = if (wide && !front) wideInfo(p) else null
            var sel = w?.cameraSelector ?: baseSelector()
            val caps = Caps.of(this, idOf(p.getCameraInfo(sel)))
            val want = when {
                w != null -> ExtensionMode.NONE
                mode == Mode.NIGHT -> ExtensionMode.NIGHT
                mode == Mode.PORTRAIT -> ExtensionMode.BOKEH
                mode == Mode.PHOTO && prefs.getBoolean("beauty", false) -> ExtensionMode.FACE_RETOUCH
                mode == Mode.PHOTO && prefs.getBoolean("hdr", false) -> ExtensionMode.HDR
                else -> ExtensionMode.NONE
            }
            extOn = want != ExtensionMode.NONE && hasExt(want)
            if (extOn) sel = ext!!.getExtensionEnabledCameraSelector(sel, want)
            val high = caps.hasHigh && !extOn && mode != Mode.VIDEO && prefs.getBoolean("high", false)

            val pb = Preview.Builder().setResolutionSelector(
                ResolutionSelector.Builder().setAspectRatioStrategy(
                    if (mode == Mode.VIDEO) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
                    else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
                ).build()
            )
            if (mode == Mode.PRO) Camera2Interop.Extender(pb).setSessionCaptureCallback(object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(s: CameraCaptureSession, q: CaptureRequest, r: TotalCaptureResult) {
                    r.get(CaptureResult.SENSOR_SENSITIVITY)?.let { liveIso = it }
                    r.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.let { liveExpo = it }
                }
            })
            val pv = pb.build()
            pv.surfaceProvider = finder.surfaceProvider
            p.unbindAll()

            if (mode == Mode.VIDEO) {
                capture = null
                val q = if (prefs.getBoolean("4k", false)) Quality.UHD else Quality.FHD
                val rec = Recorder.Builder()
                    .setQualitySelector(QualitySelector.from(q, FallbackStrategy.lowerQualityOrHigherThan(q))).build()
                val vc = VideoCapture.withOutput(rec)
                vc.targetRotation = rotation
                camera = p.bindToLifecycle(this, sel, pv, vc)
                video = vc
                showVideoSize(p.getCameraInfo(sel))
                Log.i(TAG, "BOUND VIDEO")
            } else {
                video = null
                val rs = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO))
                    .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
                if (high) rs.setAllowedResolutionMode(ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE)
                val icb = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setResolutionSelector(rs.build())
                    .setFlashMode(flashMode())
                    .setTargetRotation(rotation)
                if (w != null) stack(icb, idOf(w))
                val ic = icb.build()
                camera = p.bindToLifecycle(this, sel, pv, ic)
                capture = ic
                applyCrop()
                val now = ic.resolutionInfo?.resolution
                Log.i(TAG, "BOUND $caps use=$now high=$high mode=$mode ext=$extOn")
                if (high && Caps.area(now) <= Caps.area(caps.std)) {
                    prefs.edit().putBoolean("high", false).apply()
                    toast("この端末では、高画素をこのレンズで使えませんでした")
                }
                showSize(caps, now)
            }
            if (w != null) camera?.cameraInfo?.cameraState?.observe(this) { s ->
                val e = s.error
                if (wide && e != null && e.type == androidx.camera.core.CameraState.ErrorType.CRITICAL) {
                    Log.w(TAG, "WIDE error ${e.code}"); wide = false; toast("0.6倍を使えなかったので、1倍に戻しました"); ui.post { bind() }
                }
            }
            showZoom(p)
            showPanel(null)
            if (mode == Mode.PRO) { showPro(); applyPro() } else clearPro()
        } catch (e: Exception) {
            Log.w(TAG, "bind", e)
            if (prefs.getBoolean("high", false)) { prefs.edit().putBoolean("high", false).apply(); bind() }
            else if (wide) { wide = false; bind() }
            else if (prefs.getBoolean("hdr", false) || prefs.getBoolean("beauty", false)) {
                prefs.edit().putBoolean("hdr", false).putBoolean("beauty", false).apply(); bind()
            }
            else if (mode != Mode.PHOTO) { toast("このモードは使えませんでした"); setMode(Mode.PHOTO) }
            else fail(e)
        }
    }

    /**
     * 0.6倍のざらつき対策：複数枚を重ねてノイズを消す処理（MFNR）を、スマホの部品（MediaTek）に頼む。
     * 標準カメラの0.6倍も同じ処理で6枚を重ねている（2027/1/1、実機の記録で確認）。頼んでいない時は1枚だけだった。
     * 値は255（自動）。2027/1/1の実測：0＝1枚だけでざらつく、2と255＝6枚を重ね、標準カメラとほぼ同じ粗さになった。
     * 対応していない端末では何もしない
     */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun stack(b: ImageCapture.Builder, id: String) = try {
        val ch = getSystemService(android.hardware.camera2.CameraManager::class.java).getCameraCharacteristics(id)
        if (ch.availableCaptureRequestKeys.any { it.name == MFB }) {
            val v = intent?.getIntExtra("mfb", 255) ?: 255 // 試験の時だけ、外から値を変えられる
            Camera2Interop.Extender(b).setCaptureRequestOption(CaptureRequest.Key(MFB, IntArray::class.java), intArrayOf(v))
            Log.i(TAG, "MFNR asked=$v")
        } else Log.i(TAG, "MFNR none")
        Unit
    } catch (e: Throwable) { Log.w(TAG, "mfnr", e); Unit }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        if (i.hasExtra("mfb")) { setIntent(i); bind() }
    }

    private fun fail(e: Exception) {
        Log.e(TAG, "camera", e)
        toast("カメラを開けませんでした：${e.message}")
    }

    private fun setMode(m: Mode) {
        if (recording != null || m == mode) return
        mode = m
        if (m == Mode.VIDEO && !has(Manifest.permission.RECORD_AUDIO)) askMic.launch(Manifest.permission.RECORD_AUDIO)
        buildModes(); showTop(); area.requestLayout(); bind()
    }

    // ---- 撮影 ----

    private fun press() {
        if (cropper != null) return
        if (!hasCamera()) { askCamera.launch(Manifest.permission.CAMERA); return }
        if (counting) { counting = false; countText.text = ""; return }
        if (recording != null) { recording?.stop(); return }
        if (timer == 0) { fire(); return }
        counting = true
        fun tick(n: Int) {
            if (!counting) { countText.text = ""; return }
            if (n == 0) { counting = false; countText.text = ""; fire(); return }
            countText.text = "$n"
            ui.postDelayed({ tick(n - 1) }, 1000)
        }
        tick(timer)
    }

    private fun fire() = if (mode == Mode.VIDEO) record() else shoot(false)

    private fun shoot(burst: Boolean) {
        val ic = capture ?: return
        if (mode == Mode.DOC && pending > 0) return
        val m = mode; val fl = filter; val keep = !noKeep(); val oem = extOn
        val f = Shots.newFile(this)
        val meta = ImageCapture.Metadata().apply {
            isReversedHorizontal = front && prefs.getBoolean("mirror", true)
            if (prefs.getBoolean("gps", false)) location = place()
        }
        pending++
        undo = emptyList()
        ic.takePicture(ImageCapture.OutputFileOptions.Builder(f).setMetadata(meta).build(), mainExecutor,
            object : ImageCapture.OnImageSavedCallback {
                // 露光が始まった瞬間に画面だけ一瞬暗くする（音の代わりの合図）
                override fun onCaptureStarted() {
                    blink.animate().cancel()
                    blink.alpha = 0.85f
                    blink.animate().alpha(0f).setDuration(160).start()
                }
                override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                    if (m == Mode.DOC) { openCropper(f, keep); return }
                    finish(f, keep, burst) {
                        if (m == Mode.PORTRAIT && !oem && !Imaging.portrait(f)) toastLater("人物が見つからず、ぼかしなしで保存しました")
                        Imaging.filter(f, fl)
                    }
                }
                override fun onError(e: ImageCaptureException) {
                    Log.e(TAG, "shoot", e)
                    f.delete()
                    settle()
                    toast("撮影できませんでした（${e.imageCaptureError}）")
                }
            })
    }

    /** 加工→ギャラリーへ写す→下の列に並べる。加工に失敗しても、撮ったままの写真は残す */
    private fun finish(f: File, keep: Boolean, burst: Boolean, edit: () -> Unit) = worker.execute {
        try { edit() } catch (e: Throwable) { Log.e(TAG, "edit", e); toastLater("加工できなかったため、撮ったままの写真を保存しました") }
        var g: Uri? = null
        if (keep) try { g = Shots.toGallery(applicationContext, f) } catch (e: Exception) {
            Log.e(TAG, "gallery", e); toastLater("写真への保存に失敗しました。アプリ内には残っています")
        }
        val s = Shot(f, g)
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(f.path, o)
        Log.i(TAG, "SAVED ${f.name} ${o.outWidth}x${o.outHeight} gallery=${g != null}")
        ui.post {
            // 残す写真は、直前の1枚だけを選んでおく。残さない写真は、全部まとめて渡す前提で全部選ぶ
            if (keep) shots.forEach { it.selected = false } else shots.forEach { if (it.gallery != null) it.selected = false }
            shots.add(s); last = s; lastVideo = null
            showStrip(); showThumb()
            settle()
        }
    }

    private fun settle() {
        pending = max(0, pending - 1)
        if (pending == 0) { val a = after; after = null; a?.invoke() }
    }

    private fun startBurst() {
        if (mode != Mode.PHOTO || counting || timer > 0) return
        var n = 0
        fun next() {
            if (!shutter.isPressed || n >= 30) { if (n > 1) toast("${n}枚 連写しました"); return }
            if (pending < 3) { n++; shoot(true) }
            ui.postDelayed({ next() }, 200)
        }
        next()
    }

    @SuppressLint("MissingPermission")
    private fun place() = try {
        val lm = getSystemService(LocationManager::class.java)
        lm.allProviders.mapNotNull { try { lm.getLastKnownLocation(it) } catch (_: Exception) { null } }.maxByOrNull { it.time }
    } catch (_: Exception) { null }

    @SuppressLint("MissingPermission")
    private fun record() {
        val vc = video ?: return
        val v = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "VID_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()))
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "DCIM/Camera")
        }
        val o = MediaStoreOutputOptions.Builder(contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).setContentValues(v).build()
        var p = vc.output.prepareRecording(this, o)
        if (has(Manifest.permission.RECORD_AUDIO)) p = p.withAudioEnabled()
        recording = p.start(mainExecutor) { e ->
            when (e) {
                is VideoRecordEvent.Start -> { showShutter(); infoText.setTextColor(0xFFFF5252.toInt()) }
                is VideoRecordEvent.Status -> {
                    val s = e.recordingStats.recordedDurationNanos / 1_000_000_000
                    infoText.text = "● %02d:%02d".format(s / 60, s % 60)
                }
                is VideoRecordEvent.Finalize -> {
                    recording = null
                    infoText.setTextColor(Color.WHITE); infoText.text = ""
                    showShutter()
                    val u = e.outputResults.outputUri
                    Log.i(TAG, "VIDEO err=${e.error} $u")
                    if (u == Uri.EMPTY || e.error == VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA) toast("録画できませんでした（${e.error}）")
                    else { lastVideo = u; showThumb() }
                }
                else -> {}
            }
        }
        showShutter()
    }

    // ---- 共有・コピー ----

    private fun chosen() = shots.filter { it.selected }

    /** 保存の途中なら、終わってから行う */
    private fun act(f: (List<Shot>) -> Unit) {
        val go = {
            val l = chosen()
            if (l.isEmpty()) toast("写真を選んでください") else f(l)
        }
        if (pending > 0) { after = go; toast("保存が終わり次第、続けます") } else go()
    }

    private fun toClaude(l: List<Shot>) {
        val many = l.size > 1
        val files = l.map { it.file }
        val canMany = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/jpeg").setPackage(CLAUDE), 0).isNotEmpty()
        if (many && !canMany) {
            worker.execute {
                try {
                    val f = Shots.newFile(this)
                    Imaging.join(files, f)
                    ui.post { if (send(listOf(f), CLAUDE)) { toast("1枚にまとめて送りました"); clearOut(l) } else f.delete() }
                } catch (e: Throwable) { Log.e(TAG, "join", e); toastLater("まとめられませんでした") }
            }
        } else if (send(files, CLAUDE)) clearOut(l)
    }

    /** pkg=nullなら共有先を選ぶ画面を出す */
    private fun send(files: List<File>, pkg: String?): Boolean {
        val u = ArrayList(files.map { Shots.uri(this, it) })
        val i = Intent(if (u.size > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND).setType("image/jpeg")
        if (u.size > 1) i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, u) else i.putExtra(Intent.EXTRA_STREAM, u[0])
        i.clipData = clip(u)
        // 同じ内容の共有とみなされると、相手のアプリが前に出るだけで写真が届かない
        i.identifier = files.joinToString { it.name }
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            startActivity(if (pkg != null) i.setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else Intent.createChooser(i, "共有"))
            true
        } catch (e: Exception) {
            Log.w(TAG, "send", e)
            toast(if (pkg == CLAUDE) "Claudeアプリを開けませんでした。写真は消していません" else "共有できませんでした")
            false
        }
    }

    private fun clip(u: List<Uri>) = ClipData.newUri(contentResolver, "photo", u[0]).apply {
        u.drop(1).forEach { addItem(ClipData.Item(it)) }
    }

    private fun copy(l: List<Shot>) {
        try {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(clip(l.map { Shots.uri(this, it.file) }))
        } catch (e: Exception) { Log.w(TAG, "copy", e); toast("コピーできませんでした。写真は消していません"); return }
        clearOut(l)
    }

    /** 渡し終えた写真を、スマホの写真から消す。アプリ内の控えは3日残る */
    private fun clearOut(l: List<Shot>) {
        l.forEach { Shots.removeFromGallery(this, it) }
        shots.removeAll(l.toSet())
        shots.forEach { it.selected = false }
        if (last in l) last = shots.lastOrNull()
        undo = l
        Log.i(TAG, "CLEARED ${l.size}")
        showStrip(); showThumb()
    }

    private fun restore() {
        val l = undo; undo = emptyList()
        worker.execute {
            val n = l.count { s -> try { s.gallery = Shots.toGallery(applicationContext, s.file); s.gallery != null } catch (_: Exception) { false } }
            ui.post { toast(if (n == l.size) "写真に保存しました" else "${l.size - n}枚を保存できませんでした"); showStrip() }
        }
        showStrip()
    }

    private fun unlocked(f: () -> Unit) {
        val k = getSystemService(KeyguardManager::class.java)
        if (!k.isKeyguardLocked) { f(); return }
        k.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = f()
        })
    }

    private fun lens(s: Shot) {
        val u = Shots.uri(this, s.file)
        val i = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, u)
            .setPackage("com.google.android.googlequicksearchbox").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = clip(listOf(u))
        val a = packageManager.queryIntentActivities(i, 0).map { it.activityInfo }
            .firstOrNull { it.name.contains("lens", true) }
        try {
            if (a != null) i.component = ComponentName(a.packageName, a.name)
            startActivity(i)
        } catch (e: Exception) { toast("Googleレンズを開けませんでした") }
    }

    private fun moreMenu(v: View) {
        val m = PopupMenu(this, v)
        val sel = chosen()
        if (sel.size == 1) m.menu.add(0, 1, 0, "Googleレンズで調べる")
        if (sel.isNotEmpty()) m.menu.add(0, 2, 0, "ほかのアプリに共有（写真は残す）")
        if (sel.any { it.gallery == null }) m.menu.add(0, 3, 0, "写真に保存")
        if (sel.isNotEmpty()) m.menu.add(0, 4, 0, "削除（${sel.size}枚）")
        if (shots.isNotEmpty()) m.menu.add(0, 5, 0, "この列を片付ける")
        m.menu.add(0, 6, 0, "渡した写真・残さない写真（3日分）")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> act { l -> unlocked { lens(l[0]) } }
                2 -> act { l -> unlocked { send(l.map { s -> s.file }, null) } }
                3 -> act { l -> undo = l.filter { s -> s.gallery == null }; restore() }
                4 -> act { l ->
                    AlertDialog.Builder(this).setMessage("${l.size}枚を完全に削除します。元に戻せません。")
                        .setPositiveButton("削除") { _, _ ->
                            l.forEach { s -> Shots.destroy(this, s) }
                            shots.removeAll(l.toSet()); if (last in l) last = shots.lastOrNull()
                            showStrip(); showThumb()
                        }.setNegativeButton("やめる", null).show()
                }
                5 -> { shots.clear(); undo = emptyList(); showStrip() }
                6 -> unlocked { history() }
            }
            true
        }
        m.show()
    }

    private fun history() {
        val inRow = shots.map { it.file.name }.toSet()
        val l = Shots.leftovers(this).filter { it.name !in inRow }
        if (l.isEmpty()) { toast("ありません"); return }
        val g = GridView(this).apply { numColumns = 4; horizontalSpacing = dp(3); verticalSpacing = dp(3); setPadding(dp(8), dp(12), dp(8), 0) }
        val d = AlertDialog.Builder(this).setTitle("タップで下の列に戻す").setView(g).setNegativeButton("閉じる", null).create()
        g.adapter = object : android.widget.BaseAdapter() {
            override fun getCount() = l.size
            override fun getItem(i: Int) = l[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, p: ViewGroup): View {
                val v = (old as? ImageView) ?: ImageView(this@MainActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP; layoutParams = android.widget.AbsListView.LayoutParams(-1, dp(84))
                }
                loadThumb(v, l[i]); return v
            }
        }
        g.setOnItemClickListener { _, _, i, _ ->
            shots.add(Shot(l[i], null)); undo = emptyList(); showStrip(); d.dismiss()
        }
        d.show()
    }

    private fun loadThumb(v: ImageView, f: File) {
        v.tag = f.path; v.setImageBitmap(null)
        thread {
            val b = try { android.media.ThumbnailUtils.createImageThumbnail(f, Size(200, 200), null) } catch (_: Exception) { null }
            ui.post { if (v.tag == f.path) v.setImageBitmap(b) }
        }
    }

    // ---- ドキュメント ----

    private fun openCropper(f: File, keep: Boolean) = worker.execute {
        try {
            val b = Imaging.load(f, 14_000_000)
            val pts = Imaging.corners(b)
            Log.i(TAG, "CORNERS " + pts.joinToString { "%.2f,%.2f".format(it.x, it.y) })
            ui.post { showCropper(f, keep, b, pts) }
        } catch (e: Throwable) { Log.e(TAG, "doc", e); finish(f, keep, false) {} }
    }

    private fun showCropper(f: File, keep: Boolean, b: Bitmap, pts: Array<android.graphics.PointF>) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK); isClickable = true }
        val cv = CropView(this, b, pts)
        box.addView(cv, LinearLayout.LayoutParams(-1, 0, 1f))
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(24)) }
        fun btn(t: String, main: Boolean, g: () -> Unit) = row.addView(pill(t).apply {
            if (main) paint(this, YELLOW, Color.BLACK)
            setPadding(dp(16), 0, dp(16), 0); setOnClickListener { g() }
        }, LinearLayout.LayoutParams(-2, dp(44)).apply { marginStart = dp(6); marginEnd = dp(6) })
        fun use(mono: Boolean) {
            root.removeView(box); cropper = null
            finish(f, keep, false) { Imaging.save(Imaging.flatten(b, cv.pts, mono), f) }
        }
        btn("撮り直す", false) { closeCropper() }
        btn("白黒", false) { use(true) }
        btn("カラーで使う", true) { use(false) }
        box.addView(row)
        box.tag = f
        box.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        root.addView(box, FrameLayout.LayoutParams(-1, -1))
        cropper = box
    }

    private fun closeCropper() {
        val c = cropper ?: return
        (c.tag as? File)?.delete()
        root.removeView(c); cropper = null
        settle()
    }

    // ---- プロ ----

    @OptIn(ExperimentalCamera2Interop::class)
    private fun applyPro() {
        val c = camera ?: return
        val b = CaptureRequestOptions.Builder()
        if (iso > 0 || expo > 0) {
            // 片方だけ固定するとき、もう片方は直前の自動の値を使う
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            b.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, if (iso > 0) iso else autoIso)
            b.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, if (expo > 0) expo else autoExpo)
        }
        if (wb != CaptureRequest.CONTROL_AWB_MODE_AUTO) b.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, wb)
        if (focus >= 0) {
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            b.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, focus)
        }
        try { Camera2CameraControl.from(c.cameraControl).setCaptureRequestOptions(b.build()) } catch (e: Exception) { Log.w(TAG, "pro", e) }
    }
    /** プロで固定した値は、カメラ側に残って他のモードにも効いてしまうので消す */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun clearPro() {
        try { camera?.let { Camera2CameraControl.from(it.cameraControl).clearCaptureRequestOptions() } } catch (e: Exception) { Log.w(TAG, "pro", e) }
    }
    private var autoIso = 100
    private var autoExpo = 10_000_000L

    private var proTab = "ISO"
    private fun showPro() {
        val isoR = trait(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val exR = trait(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val manual = trait(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) == true && isoR != null && exR != null
        val near = trait(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        val wbs = listOf(
            CaptureRequest.CONTROL_AWB_MODE_AUTO to "自動", CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT to "電球",
            CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT to "蛍光灯", CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT to "晴れ",
            CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT to "曇り", CaptureRequest.CONTROL_AWB_MODE_SHADE to "日陰"
        ).filter { w -> trait(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)?.contains(w.first) ?: (w.first == 1) }
        val tabs = ArrayList<String>()
        if (manual) { tabs += "ISO"; tabs += "速度" }
        tabs += "色温度"
        if (near > 0) tabs += "ピント"
        if (proTab !in tabs) proTab = tabs[0]

        fun sec(n: Long) = if (n >= 400_000_000L) "%.1f秒".format(n / 1e9) else "1/${(1e9 / n).roundToInt()}"
        fun value(t: String) = when (t) {
            "ISO" -> if (iso > 0) "$iso" else "自動"
            "速度" -> if (expo > 0) sec(expo) else "自動"
            "色温度" -> wbs.firstOrNull { it.first == wb }?.second ?: "自動"
            else -> if (focus < 0) "自動" else if (focus < 0.05f) "∞" else "%.0fcm".format(100 / focus)
        }
        panel.removeAllViews()
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER }
        val labels = HashMap<String, TextView>()
        fun refresh() = labels.forEach { (t, v) -> v.text = "$t\n${value(t)}"; v.setTextColor(if (t == proTab) YELLOW else Color.WHITE) }
        val bar = SeekBar(this).apply { max = 100; contentDescription = "調整" }
        // 0は自動。それ以外は等比で割り当てる
        fun lg(lo: Double, hi: Double, p: Int) = exp(ln(lo) + (ln(hi) - ln(lo)) * (p - 1) / 99.0)
        fun pos(lo: Double, hi: Double, v: Double) = (1 + 99 * (ln(v) - ln(lo)) / (ln(hi) - ln(lo))).roundToInt().coerceIn(1, 100)
        val exLo = (exR?.lower ?: 1L).coerceAtLeast(20_000L).toDouble()
        val exHi = min(exR?.upper ?: 1L, 4_000_000_000L).toDouble().coerceAtLeast(exLo + 1)
        val isLo = (isoR?.lower ?: 100).toDouble(); val isHi = (isoR?.upper ?: 200).toDouble().coerceAtLeast(isLo + 1)
        fun load() {
            bar.max = if (proTab == "色温度") wbs.size - 1 else 100
            bar.progress = when (proTab) {
                "ISO" -> if (iso > 0) pos(isLo, isHi, iso.toDouble()) else 0
                "速度" -> if (expo > 0) pos(exLo, exHi, expo.toDouble()) else 0
                "色温度" -> wbs.indexOfFirst { it.first == wb }.coerceAtLeast(0)
                else -> if (focus < 0) 0 else (1 + 99 * focus / near).roundToInt().coerceIn(1, 100)
            }
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) {
                if (!user) return
                if (iso == 0 && expo == 0L) { autoIso = liveIso; autoExpo = liveExpo }
                when (proTab) {
                    "ISO" -> iso = if (p == 0) 0 else lg(isLo, isHi, p).roundToInt()
                    "速度" -> expo = if (p == 0) 0 else lg(exLo, exHi, p).toLong()
                    "色温度" -> wb = wbs[p].first
                    else -> focus = if (p == 0) -1f else near * (p - 1) / 99f
                }
                refresh(); applyPro()
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        tabs.forEach { t ->
            val v = TextView(this).apply {
                gravity = Gravity.CENTER; textSize = 12f; isSoundEffectsEnabled = false
                setOnClickListener { proTab = t; refresh(); load() }
            }
            labels[t] = v; row.addView(v, LinearLayout.LayoutParams(0, dp(42), 1f))
        }
        panel.addView(row); panel.addView(bar)
        refresh(); load()
        panel.visibility = View.VISIBLE
        zoomRow.visibility = View.GONE
    }

    // ---- 画面の部品の更新 ----

    /** プレビューに重ねる調整欄。nullなら閉じて倍率ボタンに戻す */
    private var panelKind: String? = null
    private fun showPanel(k: String?) {
        panelKind = k
        panel.removeAllViews()
        panel.visibility = if (k == null) View.GONE else View.VISIBLE
        zoomRow.visibility = if (k == null) View.VISIBLE else View.GONE
        if (k == null && mode == Mode.PRO) showPro()
        if (k == "ev") {
            val st = camera?.cameraInfo?.exposureState ?: return
            if (!st.isExposureCompensationSupported) { toast("明るさ補正に対応していません"); showPanel(null); return }
            val r = st.exposureCompensationRange; val step = st.exposureCompensationStep.toFloat()
            val t = TextView(this).apply { setTextColor(Color.WHITE); gravity = Gravity.CENTER }
            fun say(i: Int) { t.text = "明るさ %+.1f".format(i * step) }
            say(st.exposureCompensationIndex)
            panel.addView(t)
            panel.addView(SeekBar(this).apply {
                max = r.upper - r.lower; progress = st.exposureCompensationIndex - r.lower; contentDescription = "明るさの調整"
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) {
                        if (user) { camera?.cameraControl?.setExposureCompensationIndex(p + r.lower); say(p + r.lower) }
                    }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) {}
                })
            })
        }
        if (k == "filter") {
            val sc = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val row = LinearLayout(this)
            Imaging.FILTERS.forEach { n ->
                row.addView(pill(n).apply {
                    setPadding(dp(14), 0, dp(14), 0)
                    if (n == filter) paint(this, YELLOW, Color.BLACK)
                    setOnClickListener { filter = n; showFilter(); showPanel("filter") }
                }, LinearLayout.LayoutParams(-2, dp(38)).apply { marginEnd = dp(8) })
            }
            sc.addView(row); panel.addView(sc)
        }
    }

    private fun showFilter() {
        filterBtn.imageTintList = ColorStateList.valueOf(if (filter == "なし") Color.WHITE else YELLOW)
        if (Build.VERSION.SDK_INT >= 31) {
            val m = if (mode == Mode.VIDEO || mode == Mode.DOC) null else Imaging.matrix(filter)
            finder.setRenderEffect(m?.let { RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(it)) })
        }
    }

    private fun flashMode() = prefs.getInt("flash", ImageCapture.FLASH_MODE_OFF)
    private fun showFlash() = flashBtn.setImageResource(
        if (mode == Mode.VIDEO) (if (camera?.cameraInfo?.torchState?.value == TorchState.ON) R.drawable.ic_flash_on else R.drawable.ic_flash_off)
        else when (flashMode()) {
            ImageCapture.FLASH_MODE_ON -> R.drawable.ic_flash_on
            ImageCapture.FLASH_MODE_AUTO -> R.drawable.ic_flash_auto
            else -> R.drawable.ic_flash_off
        }
    )

    /** 全画面：画面と同じ縦横比（写真は左右を切った縦長になる）。ビデオとドキュメントは対象外 */
    private fun full() = mode != Mode.VIDEO && mode != Mode.DOC && prefs.getInt("ratio", 0) == FULL
    private fun screen(): Pair<Int, Int> {
        if (root.width > 0 && root.height > root.width) return root.width to root.height
        if (Build.VERSION.SDK_INT >= 30) windowManager.maximumWindowMetrics.bounds.let {
            if (it.height() > it.width()) return it.width() to it.height()
        }
        return 9 to 20
    }

    private fun ratio(): Pair<Int, Int> = when {
        mode == Mode.VIDEO -> 9 to 16
        mode == Mode.DOC -> 3 to 4
        else -> when (prefs.getInt("ratio", 0)) { 1 -> 9 to 16; 2 -> 1 to 1; FULL -> screen(); else -> 3 to 4 }
    }

    private fun applyCrop() {
        val ic = capture ?: return
        val (a, b) = ratio()
        val side = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
        ic.setCropAspectRatio(if (side) Rational(b, a) else Rational(a, b))
    }

    private fun showTop() {
        showFlash(); showFilter()
        val v = mode == Mode.VIDEO
        timerBtn.text = if (timer == 0) "" else "$timer"
        timerBtn.setTextColor(YELLOW)
        timerBtn.background = if (timer == 0) getDrawable(R.drawable.ic_timer)?.let { android.graphics.drawable.InsetDrawable(it, dp(11)) } else null
        ratioBtn.text = if (full()) "全画面" else ratio().let { "${it.first}:${it.second}" }
        layoutFull()
        ratioBtn.alpha = if (v || mode == Mode.DOC) 0.35f else 1f
        keepBtn.visibility = if (v) View.INVISIBLE else View.VISIBLE
        filterBtn.visibility = if (v || mode == Mode.DOC) View.GONE else View.VISIBLE
        grid.visibility = if (prefs.getBoolean("grid", false)) View.VISIBLE else View.GONE
        showShutter()
    }

    /** 全画面では映像を一番奥に敷き、ボタンを上に重ねる。それ以外は、映像を真ん中の枠に戻す */
    private fun layoutFull() {
        val f = full()
        val home = if (f) back else mid
        if (area.parent !== home) {
            (area.parent as? ViewGroup)?.removeView(area)
            home.addView(area, 0, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        }
        shades.forEach { it.setBackgroundColor(if (f) 0x80000000.toInt() else Color.TRANSPARENT) }
        hint.setTextColor(if (f) Color.WHITE else 0xFF9E9E9E.toInt())
        ctl.requestLayout()
    }

    private fun showShutter() {
        shutter.background = if (mode != Mode.VIDEO) oval(Color.WHITE, 0xFF9E9E9E.toInt(), dp(5))
        else if (recording == null) oval(0xFFE53935.toInt(), Color.WHITE, dp(5))
        else GradientDrawable().apply { setColor(0xFFE53935.toInt()); cornerRadius = dp(18).toFloat(); setStroke(dp(5), Color.WHITE) }
        shutter.contentDescription = if (mode != Mode.VIDEO) "撮影" else if (recording == null) "録画開始" else "録画停止"
    }

    private fun setNoKeep(on: Boolean) { prefs.edit().putBoolean("nokeep", on).apply(); showKeep() }
    private fun showKeep() {
        val n = noKeep()
        keepBtn.text = if (n) "残さない" else "保存する"
        if (n) paint(keepBtn, YELLOW, Color.BLACK) else paint(keepBtn, DARK, Color.WHITE)
        showStrip()
    }

    private fun buildModes() {
        modeRow.removeAllViews()
        val list = Mode.values().filter { it != Mode.NIGHT || hasExt(ExtensionMode.NIGHT) }
        list.forEach { m ->
            modeRow.addView(TextView(this).apply {
                text = m.label; textSize = 14f; gravity = Gravity.CENTER; isSoundEffectsEnabled = false
                setPadding(dp(11), 0, dp(11), 0)
                setTextColor(if (m == mode) YELLOW else Color.WHITE)
                setOnClickListener { setMode(m) }
            }, LinearLayout.LayoutParams(-2, dp(38)))
        }
        modeRow.post {
            val v = modeRow.getChildAt(list.indexOf(mode)) ?: return@post
            val s = modeRow.parent as HorizontalScrollView
            s.smoothScrollTo(v.left + v.width / 2 - s.width / 2, 0)
        }
    }

    private fun showStrip() {
        strip.removeAllViews()
        shots.forEach { s ->
            strip.addView(ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = if (s.selected) "選択中の写真" else "写真"
                isSoundEffectsEnabled = false
                setPadding(dp(2), dp(2), dp(2), dp(2))
                setBackgroundColor(if (s.selected) YELLOW else Color.TRANSPARENT)
                alpha = if (s.selected) 1f else 0.55f
                loadThumb(this, s.file)
                setOnClickListener { s.selected = !s.selected; showStrip() }
                setOnLongClickListener { unlocked { view(s) }; true }
            }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(4) })
        }
        val n = chosen().size
        val any = shots.isNotEmpty()
        hint.visibility = if (any) View.GONE else View.VISIBLE
        hint.text = when {
            undo.isNotEmpty() -> "渡しました。写真には残していません　"
            noKeep() -> "撮った写真は残さず、ここに並びます"
            else -> "撮るとここに並び、すぐ渡せます"
        }
        val back = undo.isNotEmpty() && !any
        allBtn.visibility = if (shots.size > 1 && n < shots.size) View.VISIBLE else View.GONE
        claudeBtn.visibility = if (any) View.VISIBLE else View.GONE
        claudeBtn.text = if (n > 1) "Claude $n" else "Claude"
        copyBtn.visibility = if (any || back) View.VISIBLE else View.GONE
        copyBtn.text = if (back) "やっぱり残す" else if (n > 1) "コピー $n" else "コピー"
        pcBtn.visibility = if (any) View.VISIBLE else View.GONE
        listOf(claudeBtn, copyBtn, pcBtn).forEach { it.alpha = if (n > 0 || back) 1f else 0.4f }
        strip.post { (strip.parent as? HorizontalScrollView)?.fullScroll(View.FOCUS_RIGHT) }
    }

    private fun showThumb() {
        val v = lastVideo; val s = last
        if (v != null) thread {
            val b = try { contentResolver.loadThumbnail(v, Size(200, 200), null) } catch (_: Exception) { null }
            ui.post { thumb.tag = null; thumb.setImageBitmap(b) }
        } else if (s != null) loadThumb(thumb, s.file) else { thumb.tag = null; thumb.setImageBitmap(null) }
    }

    private fun view(s: Shot) = open(s.gallery ?: Shots.uri(this, s.file), "image/jpeg")
    private fun open(u: Uri, t: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, t).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
        catch (e: Exception) { toast("開くアプリがありません") }
    }

    private fun showSize(c: Caps, now: Size?) {
        val (a, b) = ratio()
        val full = Caps.area(now).toDouble()
        val crop = if (a * 4 == b * 3) full else if (a == b) full * 0.75 else full * (a / b.toDouble()) / 0.75
        sizeBtn.text = "%.1fM".format(crop / 1e6).replace(Regex("(\\d{2})\\.\\dM"), "$1M") + if (c.hasHigh && !extOn) "⇄" else ""
        sizeBtn.setOnClickListener {
            if (extOn) { toast("このモードの最大画素数です"); return@setOnClickListener }
            if (!c.hasHigh) { toast("このレンズでアプリが使える最大画素数です"); return@setOnClickListener }
            val h = !prefs.getBoolean("high", false)
            prefs.edit().putBoolean("high", h).apply()
            toast(if (h) "高画素（明るい場所向き）" else "標準（暗い場所にも強い）")
            bind()
        }
    }

    private fun showVideoSize(i: CameraInfo) {
        val k4 = Recorder.getVideoCapabilities(i).getSupportedQualities(androidx.camera.core.DynamicRange.SDR).contains(Quality.UHD)
        sizeBtn.text = if (k4 && prefs.getBoolean("4k", false)) "4K" else "HD"
        sizeBtn.setOnClickListener {
            if (recording != null) return@setOnClickListener
            if (!k4) { toast("このレンズは4K録画に対応していません"); return@setOnClickListener }
            prefs.edit().putBoolean("4k", !prefs.getBoolean("4k", false)).apply(); bind()
        }
    }

    private fun showZoom(p: ProcessCameraProvider) {
        zoomRow.removeAllViews()
        val z = camera?.cameraInfo?.zoomState ?: return
        val base = if (wide && !front) wideInfo(p)?.let { wideRatio(it) } ?: 1f else 1f
        val w = if (front) null else wideInfo(p)
        val min = z.value?.minZoomRatio ?: 1f
        val max = z.value?.maxZoomRatio ?: 1f
        z.removeObservers(this)
        val bs = ArrayList<Pair<Float, TextView>>()
        fun add(at: Float, f: () -> Unit) {
            val v = pill("").apply { setOnClickListener { f() } }
            bs += at to v
            zoomRow.addView(v, LinearLayout.LayoutParams(dp(52), dp(38)).apply { marginStart = dp(5); marginEnd = dp(5) })
        }
        if (min < 0.95f) add(min) { camera?.cameraControl?.setZoomRatio(min) }
        else if (w != null) add(wideRatio(w)) { if (!wide) { wide = true; bind() } }
        add(1f) { if (wide) { wide = false; bind() } else camera?.cameraControl?.setZoomRatio(1f) }
        if (max >= 2f && !wide) add(2f) { camera?.cameraControl?.setZoomRatio(2f) }
        fun name(v: Float) = if (v < 1f) "%.1f".format(v) else if (v % 1f < 0.05f) "${v.toInt()}" else "%.1f".format(v)
        z.observe(this) { s ->
            val now = s.zoomRatio * base
            val on = bs.lastOrNull { it.first <= now + 0.02f } ?: bs.first()
            bs.forEach { (at, v) ->
                v.text = if (v === on.second) name(now) + "x" else name(at)
                v.setTextColor(if (v === on.second) YELLOW else Color.WHITE)
            }
        }
    }

    // ---- QRコード ----

    private var qrText = ""
    private val qrLoop = object : Runnable {
        override fun run() {
            if (!visible) return
            if (mode == Mode.PHOTO && cropper == null && capture != null && prefs.getBoolean("qr", true)) scanQr()
            ui.postDelayed(this, 1300)
        }
    }
    private val hideQr = Runnable { qrChip.visibility = View.GONE }

    private fun scanQr() {
        val tv = (0 until finder.childCount).map { finder.getChildAt(it) }.filterIsInstance<TextureView>().firstOrNull() ?: return
        if (!tv.isAvailable) return
        val b = tv.getBitmap(540, 720) ?: return
        thread {
            val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height); b.recycle()
            val t = try { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(540, 720, px)))).text } catch (_: Exception) { null }
            if (!t.isNullOrBlank()) ui.post {
                qrText = t
                qrChip.text = "QR　" + if (t.length > 40) t.take(40) + "…" else t
                qrChip.visibility = View.VISIBLE
                ui.removeCallbacks(hideQr); ui.postDelayed(hideQr, 5000)
            }
        }
    }

    private fun openQr() {
        val t = qrText
        val web = t.startsWith("http://", true) || t.startsWith("https://", true)
        val d = AlertDialog.Builder(this).setTitle(if (web) "このリンクを開きますか？" else "QRコードの内容").setMessage(t)
            .setNegativeButton("閉じる", null)
            .setNeutralButton("コピー") { _, _ -> getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("QR", t)) }
        if (web) d.setPositiveButton("開く") { _, _ ->
            unlocked { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(t))) } catch (_: Exception) { toast("開けませんでした") } }
        }
        d.show()
    }

    // ---- コントロールセンター・設定 ----

    /** force=falseは初回だけ。Android 13以降は、確認画面で「追加」を押すだけで置ける */
    private fun offerTile(force: Boolean) {
        if (!force && prefs.getBoolean("tileAsked", false)) return
        prefs.edit().putBoolean("tileAsked", true).apply()
        val how = "コントロールセンターの「編集」から「無音カメラ」を追加してください"
        if (Build.VERSION.SDK_INT < 33) { if (force) toast(how); return }
        try {
            getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(this, CamTile::class.java), getString(R.string.app_name),
                Icon.createWithResource(this, R.drawable.ic_tile), mainExecutor
            ) { r ->
                Log.i(TAG, "TILE $r")
                when (r) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> if (force) toast("追加済みです")
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> toast("追加しました")
                    else -> if (force) toast(how)
                }
            }
        } catch (e: Exception) { Log.w(TAG, "tile", e); toast(how) }
    }

    private fun menu(v: View) {
        val m = PopupMenu(this, v)
        fun sw(id: Int, t: String, key: String, def: Boolean) =
            m.menu.add(0, id, 0, t).apply { isCheckable = true; isChecked = prefs.getBoolean(key, def) }
        sw(10, "グリッド線", "grid", false)
        sw(11, "QRコードを読む", "qr", true)
        sw(12, "自撮りを左右反転", "mirror", true)
        sw(13, "位置情報を付ける", "gps", false)
        sw(16, "スクショの直後にボタンを出す", "shotbar", true)
        sw(17, "共有の先頭にパッとスクショを出す", "front", true)
        if (hasExt(ExtensionMode.HDR)) sw(14, "HDR", "hdr", false)
        if (hasExt(ExtensionMode.FACE_RETOUCH)) sw(15, "美肌", "beauty", false)
        val stock = packageManager.getLaunchIntentForPackage("com.android.camera")
        if (stock != null) m.menu.add(0, 5, 1, if (provider?.let { wideInfo(it) } != null) "標準カメラを開く（50MPなど・音が出ます）" else "標準カメラを開く（0.6倍など・音が出ます）")
        m.menu.add(0, 1, 1, "コントロールセンターに追加")
        if (!packageManager.canRequestPackageInstalls()) m.menu.add(0, 2, 1, "自動更新を許可")
        m.menu.add(0, 3, 1, "更新を確認")
        m.menu.add(0, 4, 1, "不具合の報告用に端末情報をコピー")
        m.setOnMenuItemClickListener {
            fun flip(key: String, def: Boolean) = prefs.edit().putBoolean(key, !prefs.getBoolean(key, def)).apply()
            when (it.itemId) {
                10 -> { flip("grid", false); showTop() }
                11 -> flip("qr", true)
                12 -> flip("mirror", true)
                16 -> flip("shotbar", true)
                17 -> { flip("front", true); thread { Link.front(applicationContext) } }
                13 -> if (prefs.getBoolean("gps", false)) flip("gps", false)
                    else askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                14 -> { flip("hdr", false); prefs.edit().putBoolean("beauty", false).apply(); bind() }
                15 -> { flip("beauty", false); prefs.edit().putBoolean("hdr", false).apply(); bind() }
                5 -> try { startActivity(stock) } catch (e: Exception) { toast("標準カメラを開けませんでした") }
                1 -> offerTile(true)
                2 -> startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                3 -> thread { val r = Updater.run(applicationContext, false); runOnUiThread { toast(r) } }
                4 -> {
                    val many = packageManager.queryIntentActivities(Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/jpeg").setPackage(CLAUDE), 0).size
                    val t = "${Build.MANUFACTURER} ${Build.MODEL} Android ${Build.VERSION.RELEASE} 版${packageManager.getPackageInfo(packageName, 0).versionName}\n" +
                        "使用中=${capture?.resolutionInfo?.resolution}\n2回押し=${PowerButton.chosen(this)}/${PowerButton.instance != null}\nメーカー機能=${extNames()}\nClaude複数枚=$many\n超広角=${Hidden.id ?: "なし"}\n" + Caps.dump(this)
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("camera", t))
                    toast("コピーしました")
                }
            }
            true
        }
        m.show()
    }

    // 音量キーでも撮れる。押しっぱなしでは連写しない
    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_CAMERA) {
            if (e.repeatCount == 0) press()
            return true
        }
        return super.onKeyDown(code, e)
    }

    override fun onKeyUp(code: Int, e: KeyEvent) =
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) true else super.onKeyUp(code, e)

    // ---- 画面 ----

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun toastLater(s: String) { ui.post { toast(s) } }
    private fun oval(fill: Int, stroke: Int = 0, w: Int = 0) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL; setColor(fill); if (w > 0) setStroke(w, stroke)
    }
    private fun paint(v: TextView, bg: Int, fg: Int) {
        v.background = GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(bg) }
        v.setTextColor(fg)
    }

    private fun pill(t: String) = TextView(this).apply {
        text = t; textSize = 13f; gravity = Gravity.CENTER; maxLines = 1
        paint(this, 0x66000000, Color.WHITE)
        isSoundEffectsEnabled = false
    }

    private fun icon(res: Int, desc: String, f: (View) -> Unit) = ImageView(this).apply {
        if (res != 0) setImageResource(res)
        contentDescription = desc
        setPadding(dp(11), dp(11), dp(11), dp(11))
        isSoundEffectsEnabled = false
        setOnClickListener(f)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildUi() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        back = FrameLayout(this)
        root.addView(back, FrameLayout.LayoutParams(-1, -1))
        // 全画面のとき、時刻と下のバーの下にも暗い帯を敷く（明るい景色でも読めるように）
        edgeTop = View(this); edgeBottom = View(this)
        root.addView(edgeTop, FrameLayout.LayoutParams(-1, 0, Gravity.TOP))
        root.addView(edgeBottom, FrameLayout.LayoutParams(-1, 0, Gravity.BOTTOM))
        col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(col, FrameLayout.LayoutParams(-1, -1))
        // 画面の端まで使う。ボタン類は、時刻や下のバーに重ならないよう内側に寄せる
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION") run { window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT }
        window.isNavigationBarContrastEnforced = false
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { _, i ->
            bars = i.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            col.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            edgeTop.layoutParams = edgeTop.layoutParams.apply { height = bars.top }
            edgeBottom.layoutParams = edgeBottom.layoutParams.apply { height = bars.bottom }
            cropper?.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            i
        }

        // 上：フラッシュ｜タイマー｜比率｜残す・残さない｜画素数｜設定
        flashBtn = icon(0, "フラッシュ") {
            if (mode == Mode.VIDEO) {
                val on = camera?.cameraInfo?.torchState?.value != TorchState.ON
                if (camera?.cameraInfo?.hasFlashUnit() == true) {
                    camera?.cameraControl?.enableTorch(on)
                    flashBtn.setImageResource(if (on) R.drawable.ic_flash_on else R.drawable.ic_flash_off)
                }
            } else {
                val n = when (flashMode()) {
                    ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
                    ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                    else -> ImageCapture.FLASH_MODE_OFF
                }
                prefs.edit().putInt("flash", n).apply()
                capture?.flashMode = n
                showFlash()
            }
        }
        fun word(d: String, f: (View) -> Unit) = TextView(this).apply {
            contentDescription = d; textSize = 14f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); maxLines = 1
            isSoundEffectsEnabled = false; setOnClickListener(f)
        }
        timerBtn = word("タイマー") {
            timer = when (timer) { 0 -> 3; 3 -> 5; 5 -> 10; else -> 0 }
            toast(if (timer == 0) "タイマーなし" else "${timer}秒後に撮影"); showTop()
        }
        ratioBtn = word("縦横比") {
            if (mode != Mode.VIDEO && mode != Mode.DOC) {
                val n = when (prefs.getInt("ratio", 0)) { 0 -> 1; 1 -> FULL; FULL -> 2; else -> 0 }
                prefs.edit().putInt("ratio", n).apply()
                showTop(); area.requestLayout(); bind()
            }
        }
        keepBtn = pill("").apply {
            contentDescription = "写真を残すか"
            setOnClickListener {
                setNoKeep(!noKeep())
                toast(if (noKeep()) "撮った写真をスマホの写真に残しません（アプリ内の控えも3日で消えます）" else "撮った写真を保存します")
            }
        }
        sizeBtn = word("画素数") {}
        val more = icon(R.drawable.ic_more, "メニュー") { menu(it) }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), 0, dp(4), 0) }
        top.addView(flashBtn, LinearLayout.LayoutParams(dp(46), dp(46)))
        top.addView(timerBtn, LinearLayout.LayoutParams(dp(46), dp(46)))
        top.addView(ratioBtn, LinearLayout.LayoutParams(dp(48), dp(46)))
        top.addView(FrameLayout(this).apply { addView(keepBtn, FrameLayout.LayoutParams(dp(92), dp(34), Gravity.CENTER)) }, LinearLayout.LayoutParams(0, dp(46), 1f))
        top.addView(sizeBtn, LinearLayout.LayoutParams(dp(58), dp(46)))
        top.addView(more, LinearLayout.LayoutParams(dp(46), dp(46)))
        col.addView(top, LinearLayout.LayoutParams(-1, dp(50)))

        // 中：プレビュー（写真に写る範囲と同じ枠）
        finder = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        blink = View(this).apply { setBackgroundColor(Color.BLACK); alpha = 0f }
        ring = View(this).apply { background = oval(0, YELLOW, dp(2)); alpha = 0f }
        grid = GridLines(this)
        infoText = TextView(this).apply { setTextColor(Color.WHITE); textSize = 15f; setShadowLayer(4f, 0f, 0f, Color.BLACK) }
        countText = TextView(this).apply { setTextColor(Color.WHITE); textSize = 96f; setShadowLayer(12f, 0f, 0f, Color.BLACK) }
        qrChip = pill("").apply {
            paint(this, YELLOW, Color.BLACK); setPadding(dp(14), 0, dp(14), 0); visibility = View.GONE
            contentDescription = "QRコード"; setOnClickListener { openQr() }
        }
        zoomRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE; isClickable = true
            background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(0x99000000.toInt()) }
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        evBtn = icon(R.drawable.ic_ev, "明るさ") { showPanel(if (panelKind == "ev") null else "ev") }.apply { background = oval(0x66000000) }
        filterBtn = icon(R.drawable.ic_filter, "フィルター") { showPanel(if (panelKind == "filter") null else "filter") }.apply { background = oval(0x66000000) }
        class Frame(val free: () -> Boolean) : FrameLayout(this) {
            override fun onMeasure(w: Int, h: Int) {
                if (free()) { super.onMeasure(w, h); return }
                val (a, b) = ratio()
                var ww = MeasureSpec.getSize(w); val hh = MeasureSpec.getSize(h)
                var height = ww * b / a
                if (height > hh) { height = hh; ww = hh * a / b }
                super.onMeasure(MeasureSpec.makeMeasureSpec(ww, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
            }
        }
        area = Frame { full() }
        area.clipChildren = true
        ctl = Frame { full() } // 映像の上の部品。全画面のときは、上下のボタンの間に収まる
        area.addView(finder, FrameLayout.LayoutParams(-1, -1))
        area.addView(grid, FrameLayout.LayoutParams(-1, -1))
        area.addView(blink, FrameLayout.LayoutParams(-1, -1))
        area.addView(ring, FrameLayout.LayoutParams(dp(68), dp(68)))
        ctl.addView(infoText, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(8) })
        area.addView(countText, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        ctl.addView(qrChip, FrameLayout.LayoutParams(-2, dp(38), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(36) })
        ctl.addView(zoomRow, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = dp(12) })
        ctl.addView(evBtn, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.BOTTOM or Gravity.START).apply { bottomMargin = dp(10); marginStart = dp(10) })
        ctl.addView(filterBtn, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.BOTTOM or Gravity.END).apply { bottomMargin = dp(10); marginEnd = dp(10) })
        ctl.addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = dp(60); marginStart = dp(10); marginEnd = dp(10) })
        mid = FrameLayout(this)
        mid.addView(area, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        mid.addView(ctl, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        col.addView(mid, LinearLayout.LayoutParams(-1, 0, 1f))

        val pinch = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val z = camera?.cameraInfo?.zoomState?.value ?: return true
                camera?.cameraControl?.setZoomRatio((z.zoomRatio * d.scaleFactor).coerceIn(z.minZoomRatio, z.maxZoomRatio))
                return true
            }
        })
        var multi = false
        finder.setOnTouchListener { _, e ->
            pinch.onTouchEvent(e)
            if (e.actionMasked == MotionEvent.ACTION_DOWN) multi = false
            if (e.pointerCount > 1) multi = true
            if (e.actionMasked == MotionEvent.ACTION_UP && !multi) {
                if (!hasCamera()) askCamera.launch(Manifest.permission.CAMERA)
                else if (panelKind != null) showPanel(null)
                else if (mode != Mode.PRO || focus < 0) {
                    camera?.cameraControl?.startFocusAndMetering(
                        FocusMeteringAction.Builder(finder.meteringPointFactory.createPoint(e.x, e.y)).build()
                    )
                    ring.x = e.x - ring.width / 2; ring.y = e.y - ring.height / 2
                    ring.animate().cancel(); ring.alpha = 1f
                    ring.animate().alpha(0f).setStartDelay(700).setDuration(250).start()
                }
            }
            true
        }

        // 下1：撮った写真の列と、渡すボタン
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(4), 0) }
        strip = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        hint = TextView(this).apply { setTextColor(0xFF9E9E9E.toInt()); textSize = 12f; maxLines = 2 }
        val left = FrameLayout(this)
        left.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(strip) }, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
        left.addView(hint, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
        bar.addView(left, LinearLayout.LayoutParams(0, dp(48), 1f))
        fun act(t: String, bg: Int, fg: Int, f: (View) -> Unit) = pill(t).apply {
            paint(this, bg, fg); setPadding(dp(12), 0, dp(12), 0); setOnClickListener(f)
        }.also { bar.addView(it, LinearLayout.LayoutParams(-2, dp(40)).apply { marginStart = dp(5) }) }
        allBtn = act("全部", DARK, Color.WHITE) { shots.forEach { it.selected = true }; showStrip() }
        claudeBtn = act("Claude", 0xFFD97757.toInt(), Color.WHITE) { act { l -> unlocked { toClaude(l) } } }
        copyBtn = act("コピー", 0xFF3D6FE0.toInt(), Color.WHITE) {
            if (undo.isNotEmpty() && shots.isEmpty()) restore() else act { l -> copy(l) }
        }
        pcBtn = act("PCへ", 0xFFFFC629.toInt(), Color.BLACK) {
            if (Link.token(this).isEmpty()) toast("まだPCとつながっていません") else act { l -> Link.enqueue(this, l.map { it.file }); clearOut(l) }
        }
        moreBtn = act("…", Color.TRANSPARENT, Color.WHITE) { moreMenu(it) }.apply { contentDescription = "その他"; textSize = 20f }
        col.addView(bar, LinearLayout.LayoutParams(-1, dp(56)))

        // 下2：モード
        modeRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        val modes = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; isFillViewport = true; addView(modeRow) }
        col.addView(modes, LinearLayout.LayoutParams(-1, dp(38)))

        // 下3：直前の写真｜シャッター｜前後切替
        thumb = icon(0, "直前の写真") {
            val v = lastVideo; val s = last
            if (v != null) unlocked { open(v, "video/mp4") } else if (s != null) unlocked { view(s) }
        }.apply {
            setPadding(0, 0, 0, 0); scaleType = ImageView.ScaleType.CENTER_CROP
            background = oval(DARK); clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) = o.setOval(0, 0, v.width, v.height)
            }
        }
        shutter = View(this).apply {
            isSoundEffectsEnabled = false; isHapticFeedbackEnabled = false
            setOnClickListener { press() }
            setOnLongClickListener { if (mode == Mode.PHOTO && timer == 0) { startBurst(); true } else false }
        }
        val flip = icon(R.drawable.ic_flip, "前後切替") { if (recording == null) { front = !front; wide = false; bind() } }
            .apply { background = oval(DARK); setPadding(dp(15), dp(15), dp(15), dp(15)) }
        val bottom = FrameLayout(this)
        bottom.addView(thumb, FrameLayout.LayoutParams(dp(54), dp(54), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = dp(36) })
        bottom.addView(shutter, FrameLayout.LayoutParams(dp(76), dp(76), Gravity.CENTER))
        bottom.addView(flip, FrameLayout.LayoutParams(dp(54), dp(54), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(36) })
        col.addView(bottom, LinearLayout.LayoutParams(-1, dp(100)))

        shades = listOf(edgeTop, top, bar, modes, bottom, edgeBottom)
        rotatables = listOf(flashBtn, timerBtn, ratioBtn, sizeBtn, more, thumb, flip, evBtn, filterBtn)
        setContentView(root, ViewGroup.LayoutParams(-1, -1))
        androidx.core.view.WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = false; isAppearanceLightNavigationBars = false
        }
        buildModes(); showTop(); showKeep()
    }
}

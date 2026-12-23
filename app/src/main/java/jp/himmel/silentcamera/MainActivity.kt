package jp.himmel.silentcamera

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.StatusBarManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import android.util.Size
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

const val TAG = "SilentCam"

/** 広告なし・無音のカメラ。音を鳴らす処理は一切持たない（画面タップの操作音も切っている） */
class MainActivity : ComponentActivity() {
    companion object { @Volatile var visible = false }

    private val prefs by lazy { getSharedPreferences("cam", Context.MODE_PRIVATE) }
    private lateinit var finder: PreviewView
    private lateinit var blink: View
    private lateinit var ring: View
    private lateinit var flashBtn: ImageView
    private lateinit var sizeBtn: TextView
    private lateinit var thumb: ImageView
    private lateinit var zoomRow: LinearLayout
    private lateinit var zoomText: TextView
    private lateinit var rotatables: List<View>

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var capture: ImageCapture? = null
    private var front = false
    private var wide = false
    private var lastUri: Uri? = null
    private var rotation = Surface.ROTATION_0

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) { start(); offerTile(false) }
        else toast("カメラの許可が必要です。画面をタップするともう一度表示します")
    }

    private val tilt by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(deg: Int) {
                if (deg == ORIENTATION_UNKNOWN) return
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
        Updater.schedule(this)
        if (hasCamera()) start() else askCamera.launch(Manifest.permission.CAMERA)
    }

    override fun onStart() { super.onStart(); visible = true; tilt.enable() }
    override fun onStop() { visible = false; tilt.disable(); super.onStop() }

    private fun hasCamera() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    // ---- カメラ ----

    private fun start() {
        val f = ProcessCameraProvider.getInstance(this)
        f.addListener({
            try { provider = f.get(); bind() } catch (e: Exception) { fail(e) }
        }, mainExecutor)
        thread { Log.i(TAG, "CAPS\n" + try { Caps.dump(this) } catch (e: Exception) { "$e" }) }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun idOf(i: CameraInfo) = Camera2CameraInfo.from(i).cameraId

    /** 背面の標準レンズから切り替えられない、別扱いの超広角 */
    private fun wideInfo(p: ProcessCameraProvider): CameraInfo? = try {
        p.availableCameraInfos.filter {
            it.lensFacing == CameraSelector.LENS_FACING_BACK && it.intrinsicZoomRatio < 0.9f &&
                Caps.area(Caps.of(this, idOf(it)).std) > 4_000_000
        }.minByOrNull { it.intrinsicZoomRatio }
    } catch (e: Exception) { null }

    private fun bind() {
        val p = provider ?: return
        if (isDestroyed) return
        try {
            val base = when {
                front && p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
                p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
                else -> CameraSelector.DEFAULT_FRONT_CAMERA
            }
            val w = if (wide && !front) wideInfo(p) else null
            val sel = w?.cameraSelector ?: base
            val caps = Caps.of(this, idOf(p.getCameraInfo(sel)))
            val high = caps.hasHigh && prefs.getBoolean("high", false)

            val rs = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO))
                .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            if (high) rs.setAllowedResolutionMode(ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE)
            val ic = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setResolutionSelector(rs.build())
                .setFlashMode(flashMode())
                .setTargetRotation(rotation)
                .build()
            val pv = Preview.Builder().setResolutionSelector(
                ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build()
            ).build()
            pv.surfaceProvider = finder.surfaceProvider

            p.unbindAll()
            camera = p.bindToLifecycle(this, sel, pv, ic)
            capture = ic
            val now = ic.resolutionInfo?.resolution
            Log.i(TAG, "BOUND $caps use=$now high=$high")
            if (high && Caps.area(now) <= Caps.area(caps.std)) {
                prefs.edit().putBoolean("high", false).apply()
                toast("この端末では、高画素をこのレンズで使えませんでした")
            }
            showSize(caps, now)
            showZoom(p)
        } catch (e: Exception) {
            if (prefs.getBoolean("high", false)) { prefs.edit().putBoolean("high", false).apply(); bind() }
            else if (wide) { wide = false; bind() }
            else fail(e)
        }
    }

    private fun shoot() {
        val ic = capture ?: return if (hasCamera()) Unit else askCamera.launch(Manifest.permission.CAMERA)
        val name = "IMG_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val v = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/Camera")
        }
        val out = ImageCapture.OutputFileOptions
            .Builder(contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v).build()
        ic.takePicture(out, mainExecutor, object : ImageCapture.OnImageSavedCallback {
            // 露光が始まった瞬間に画面だけ一瞬暗くする（音の代わりの合図）
            override fun onCaptureStarted() {
                blink.animate().cancel()
                blink.alpha = 0.85f
                blink.animate().alpha(0f).setDuration(160).start()
            }
            override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                Log.i(TAG, "SAVED ${r.savedUri}")
                val u = r.savedUri ?: return
                lastUri = u
                thread {
                    val bmp = try { contentResolver.loadThumbnail(u, Size(200, 200), null) } catch (e: Exception) { null }
                    runOnUiThread { if (lastUri == u) thumb.setImageBitmap(bmp) }
                }
            }
            override fun onError(e: ImageCaptureException) {
                Log.e(TAG, "shoot", e)
                toast("撮影できませんでした（${e.imageCaptureError}）")
            }
        })
    }

    private fun fail(e: Exception) {
        Log.e(TAG, "camera", e)
        toast("カメラを開けませんでした：${e.message}")
    }

    private fun flashMode() = prefs.getInt("flash", ImageCapture.FLASH_MODE_OFF)

    private fun showFlash() = flashBtn.setImageResource(
        when (flashMode()) {
            ImageCapture.FLASH_MODE_ON -> R.drawable.ic_flash_on
            ImageCapture.FLASH_MODE_AUTO -> R.drawable.ic_flash_auto
            else -> R.drawable.ic_flash_off
        }
    )

    private fun showSize(c: Caps, now: Size?) {
        sizeBtn.text = if (c.hasHigh) "${Caps.mp(now)} ⇄" else Caps.mp(now)
        sizeBtn.setOnClickListener {
            if (!c.hasHigh) { toast("このレンズでアプリが使える最大画素数です"); return@setOnClickListener }
            val h = !prefs.getBoolean("high", false)
            prefs.edit().putBoolean("high", h).apply()
            toast(if (h) "高画素（明るい場所向き）" else "標準（暗い場所にも強い）")
            bind()
        }
    }

    private fun showZoom(p: ProcessCameraProvider) {
        zoomRow.removeAllViews()
        val z = camera?.cameraInfo?.zoomState ?: return
        z.removeObservers(this)
        z.observe(this) { s ->
            val shown = s.zoomRatio * (if (wide && !front) wideInfo(p)?.intrinsicZoomRatio ?: 1f else 1f)
            zoomText.text = "%.1f×".format(shown)
        }
        val min = z.value?.minZoomRatio ?: 1f
        val max = z.value?.maxZoomRatio ?: 1f
        fun add(label: String, f: () -> Unit) = zoomRow.addView(pill(label).apply { setOnClickListener { f() } },
            LinearLayout.LayoutParams(dp(52), dp(38)).apply { marginStart = dp(5); marginEnd = dp(5) })
        val w = if (front) null else wideInfo(p)
        if (min < 0.95f) add("%.1f".format(min)) { camera?.cameraControl?.setZoomRatio(min) }
        else if (w != null) add("%.1f".format(w.intrinsicZoomRatio)) { if (!wide) { wide = true; bind() } }
        add("1×") { if (wide) { wide = false; bind() } else camera?.cameraControl?.setZoomRatio(1f) }
        if (max >= 2f && !wide) add("2×") { camera?.cameraControl?.setZoomRatio(2f) }
    }

    // ---- コントロールセンター ----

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
        m.menu.add(0, 1, 0, "コントロールセンターに追加")
        if (!packageManager.canRequestPackageInstalls()) m.menu.add(0, 2, 0, "自動更新を許可")
        m.menu.add(0, 3, 0, "更新を確認")
        m.menu.add(0, 4, 0, "カメラ情報をコピー")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> offerTile(true)
                2 -> startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                3 -> thread { val r = Updater.run(applicationContext, false); runOnUiThread { toast(r) } }
                4 -> {
                    val t = "${Build.MANUFACTURER} ${Build.MODEL} Android ${Build.VERSION.RELEASE}\n" +
                        "使用中=${capture?.resolutionInfo?.resolution}\n" + Caps.dump(this)
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("camera", t))
                    toast("コピーしました")
                }
            }
            true
        }
        m.show()
    }

    private fun openLast() {
        val u = lastUri ?: return
        val go = {
            try {
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, "image/jpeg")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (e: Exception) { toast("写真を開くアプリがありません") }
        }
        val k = getSystemService(KeyguardManager::class.java)
        if (!k.isKeyguardLocked) { go(); return }
        k.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { go() }
        })
    }

    // 音量キーでも撮れる。押しっぱなしでは連写しない
    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_CAMERA) {
            if (e.repeatCount == 0) shoot()
            return true
        }
        return super.onKeyDown(code, e)
    }

    override fun onKeyUp(code: Int, e: KeyEvent) =
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) true else super.onKeyUp(code, e)

    // ---- 画面 ----

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun oval(fill: Int, stroke: Int = 0, w: Int = 0) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL; setColor(fill); if (w > 0) setStroke(w, stroke)
    }

    private fun pill(t: String) = TextView(this).apply {
        text = t; setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER
        background = GradientDrawable().apply { cornerRadius = dp(19).toFloat(); setColor(0x66000000) }
        isSoundEffectsEnabled = false
    }

    private fun icon(res: Int, desc: String, f: (View) -> Unit) = ImageView(this).apply {
        if (res != 0) setImageResource(res)
        contentDescription = desc
        setPadding(dp(13), dp(13), dp(13), dp(13))
        isSoundEffectsEnabled = false
        setOnClickListener(f)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK) }

        flashBtn = icon(0, "フラッシュ") {
            val n = when (flashMode()) {
                ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
                ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                else -> ImageCapture.FLASH_MODE_OFF
            }
            prefs.edit().putInt("flash", n).apply()
            capture?.flashMode = n
            showFlash()
        }
        showFlash()
        sizeBtn = pill("").apply { contentDescription = "画素数"; setBackgroundColor(Color.TRANSPARENT) }
        val more = icon(R.drawable.ic_more, "メニュー") { menu(it) }
        val top = FrameLayout(this)
        top.addView(flashBtn, FrameLayout.LayoutParams(dp(50), dp(50), Gravity.START or Gravity.CENTER_VERTICAL))
        top.addView(sizeBtn, FrameLayout.LayoutParams(dp(130), dp(50), Gravity.CENTER))
        top.addView(more, FrameLayout.LayoutParams(dp(50), dp(50), Gravity.END or Gravity.CENTER_VERTICAL))
        root.addView(top, LinearLayout.LayoutParams(-1, dp(56)))

        finder = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
        blink = View(this).apply { setBackgroundColor(Color.BLACK); alpha = 0f }
        ring = View(this).apply { background = oval(0, 0xFFFFD54F.toInt(), dp(2)); alpha = 0f }
        zoomText = TextView(this).apply { setTextColor(Color.WHITE); textSize = 13f; setShadowLayer(4f, 0f, 0f, Color.BLACK) }
        zoomRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        // 写真に写る範囲（縦3:4）と同じ枠
        val area = object : FrameLayout(this) {
            override fun onMeasure(w: Int, h: Int) {
                var ww = MeasureSpec.getSize(w); val hh = MeasureSpec.getSize(h)
                var height = ww * 4 / 3
                if (height > hh) { height = hh; ww = hh * 3 / 4 }
                super.onMeasure(MeasureSpec.makeMeasureSpec(ww, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
            }
        }
        area.addView(finder, FrameLayout.LayoutParams(-1, -1))
        area.addView(blink, FrameLayout.LayoutParams(-1, -1))
        area.addView(ring, FrameLayout.LayoutParams(dp(68), dp(68)))
        area.addView(zoomText, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(8) })
        area.addView(zoomRow, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = dp(12) })
        val mid = FrameLayout(this)
        mid.addView(area, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        root.addView(mid, LinearLayout.LayoutParams(-1, 0, 1f))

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
                if (!hasCamera()) askCamera.launch(Manifest.permission.CAMERA) else {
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

        thumb = icon(0, "直前の写真") { openLast() }.apply {
            setPadding(0, 0, 0, 0); scaleType = ImageView.ScaleType.CENTER_CROP
            background = oval(0xFF2A2A2A.toInt()); clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) = o.setOval(0, 0, v.width, v.height)
            }
        }
        val shutter = View(this).apply {
            contentDescription = "撮影"; isSoundEffectsEnabled = false
            background = oval(Color.WHITE, 0xFF9E9E9E.toInt(), dp(5))
            setOnClickListener { shoot() }
        }
        val flip = icon(R.drawable.ic_flip, "前後切替") { front = !front; wide = false; bind() }
            .apply { background = oval(0xFF2A2A2A.toInt()) }
        val bottom = FrameLayout(this)
        bottom.addView(thumb, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = dp(36) })
        bottom.addView(shutter, FrameLayout.LayoutParams(dp(78), dp(78), Gravity.CENTER))
        bottom.addView(flip, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(36) })
        root.addView(bottom, LinearLayout.LayoutParams(-1, dp(136)))

        rotatables = listOf(flashBtn, sizeBtn, more, thumb, flip)
        setContentView(root, ViewGroup.LayoutParams(-1, -1))
    }
}

package jp.himmel.silentcamera

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 撮った1枚。gallery=nullなら、スマホの写真には残していない */
class Shot(val file: File, @Volatile var gallery: Uri?) { var selected = true }

/**
 * 写真はまずアプリ内（他のアプリからは見えない場所）に置き、「保存する」のときだけギャラリーへ写す。
 * 共有・コピーで渡すのはアプリ内の控えなので、ギャラリー側はすぐ消してよい。控えは3日で自動的に消える。
 */
object Shots {
    private const val DAY = 24 * 3600_000L
    fun dir(c: Context) = File(c.filesDir, "shots").apply { mkdirs() }
    private fun img(f: File) = f.extension == "jpg" || f.extension == "png"
    private fun mark(f: File) = File(f.path + ".kept")

    fun newFile(c: Context) =
        File(dir(c), "IMG_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date()) + ".jpg")

    fun uri(c: Context, f: File): Uri = FileProvider.getUriForFile(c, "jp.himmel.silentcamera.files", f)

    fun toGallery(c: Context, f: File): Uri? {
        val r = c.contentResolver
        val v = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, f.name)
            put(MediaStore.Images.Media.MIME_TYPE, if (f.extension == "png") "image/png" else "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, if (f.name.startsWith("SCR_")) "DCIM/Screenshots" else "DCIM/Camera")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val u = r.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: return null
        return try {
            r.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
            r.update(u, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            mark(f).createNewFile()
            u
        } catch (e: Exception) { r.delete(u, null, null); throw e }
    }

    /** ギャラリーから消し、アプリ内の控えだけにする（このアプリが撮った写真なので確認画面は出ない） */
    fun removeFromGallery(c: Context, s: Shot) {
        s.gallery?.let { try { c.contentResolver.delete(it, null, null) } catch (_: Exception) {} }
        s.gallery = null
        mark(s.file).delete()
        s.file.setLastModified(System.currentTimeMillis())
    }

    fun destroy(c: Context, s: Shot) { removeFromGallery(c, s); s.file.delete() }

    /** ギャラリーに無い写真のうち、まだアプリ内に残っているもの */
    fun leftovers(c: Context) = (dir(c).listFiles() ?: emptyArray())
        .filter { img(it) && it.length() > 0 && !mark(it).exists() }.sortedByDescending { it.lastModified() }

    fun purge(c: Context) {
        val now = System.currentTimeMillis()
        dir(c).listFiles()?.filter { img(it) && !Link.waiting(c, it) }?.forEach {
            val kept = mark(it).exists()
            if (now - it.lastModified() > (if (kept) DAY else 3 * DAY)) { it.delete(); mark(it).delete() }
        }
    }
}

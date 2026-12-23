package app.reelkin.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.LruCache
import androidx.exifinterface.media.ExifInterface
import app.reelkin.ui.art.Buf
import app.reelkin.ui.art.CoverArt
import java.io.File
import java.util.UUID

/** Posters in the app's own folder, and their small pixel-ready copies in memory. */
object Covers {
    /** The posters seen last: a big collection would otherwise keep every picture in memory at once. */
    private val cache = LruCache<String, CoverArt>(96)
    /** Names whose file isn't there, so they aren't looked for on every frame. */
    private val gone = HashSet<String>()

    fun dir(context: Context): File = File(context.filesDir, "covers").apply { mkdirs() }

    fun file(context: Context, name: String?): File? = name?.let { File(dir(context), it) }?.takeIf { it.exists() }

    /** The files changed under us (a backup was loaded): forget what was in memory. */
    fun forget() { synchronized(cache) { cache.evictAll(); gone.clear() } }

    /** Removes a poster unless something else still shows it. */
    fun delete(context: Context, name: String?) { file(context, name)?.delete(); name?.let { synchronized(cache) { cache.remove(it) } } }

    /** Saves picture bytes as a poster, shrunk to a sane size and turned upright; the file's name. */
    fun save(context: Context, bytes: ByteArray): String? {
        val bmp = decode(bytes, 480) ?: return null
        val name = UUID.randomUUID().toString() + ".jpg"
        File(dir(context), name).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        return name
    }

    fun saveUri(context: Context, uri: Uri): String? = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()?.let { save(context, it) }

    private fun decode(bytes: ByteArray, max: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0) return null
        var sample = 1
        while (o.outWidth / (sample * 2) >= max || o.outHeight / (sample * 2) >= max) sample *= 2
        val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val rot = runCatching { ExifInterface(bytes.inputStream()).rotationDegrees }.getOrDefault(0)
        return grounded(if (rot == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(rot.toFloat()) }, true))
    }

    /**
     * A see-through picture – a series' logo from Wikipedia, most often – on a ground of its own: a JPEG has no
     * transparency and made it a black rectangle (#49). Dark letters get a light ground, light ones a dark one.
     */
    fun grounded(b: Bitmap): Bitmap {
        if (!b.hasAlpha()) return b
        var light = 0L; var n = 0; var clear = false
        val row = IntArray(b.width)
        for (y in 0 until b.height step maxOf(1, b.height / 64)) {
            b.getPixels(row, 0, b.width, 0, y, b.width, 1)
            for (x in row.indices step maxOf(1, b.width / 64)) {
                val p = row[x]
                if (p ushr 24 < 128) { clear = true; continue }
                light += ((p shr 16 and 255) * 3 + (p shr 8 and 255) * 6 + (p and 255)) / 10; n++
            }
        }
        if (!clear) return b
        val out = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(out).apply { drawColor(if (n > 0 && light / n > 140) 0xFF2A2230.toInt() else 0xFFF3E6D0.toInt()); drawBitmap(b, 0f, 0f, null) }
        return out
    }

    /** The picture as a small buffer the art can redraw at any size. */
    fun art(context: Context, name: String?): CoverArt? {
        name ?: return null
        peek(name)?.let { return it }
        if (synchronized(cache) { name in gone }) return null
        val a = file(context, name)?.readBytes()?.let { fromBytes(it) }
        synchronized(cache) { if (a != null) cache.put(name, a) else gone += name }
        return a
    }

    /** The poster if it's already in memory, without touching the disk. */
    fun peek(name: String?): CoverArt? = name?.let { synchronized(cache) { cache.get(it) } }

    fun fromBytes(bytes: ByteArray): CoverArt? {
        val keep = bytes
        val b = decode(bytes, 160) ?: return null
        val s = 120.0 / maxOf(b.width, b.height)
        val w = maxOf(8, (b.width * s).toInt()); val h = maxOf(8, (b.height * s).toInt())
        val small = Bitmap.createScaledBitmap(b, w, h, true)
        val buf = Buf(w, h)
        small.getPixels(buf.d, 0, w, 0, 0, w, h)
        for (i in buf.d.indices) buf.d[i] = buf.d[i] or Buf.OPAQUE
        return CoverArt(buf) { decode(keep, 360) }
    }
}

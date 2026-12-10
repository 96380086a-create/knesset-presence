package il.knesset.presence

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Loads MK portraits from the Knesset site, scaled down to a small square.
 * Kept in memory and on disk, so each photo is downloaded once per version.
 */
object ImageLoader {
    private const val SIZE = 160 // px, enough for the round thumbnails
    private val pool = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())
    private val memory = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val failed = HashSet<String>()
    private val inFlight = HashMap<String, MutableList<(Bitmap?) -> Unit>>()

    /** Shows [url] in [view] when ready. [onLoaded] runs on the main thread if a photo was set. */
    fun load(ctx: Context, url: String, view: ImageView, onLoaded: () -> Unit) {
        if (url.isBlank()) return
        view.tag = url
        memory.get(url)?.let { view.setImageBitmap(it); onLoaded(); return }
        if (failed.contains(url)) return
        val cb: (Bitmap?) -> Unit = { bmp ->
            if (bmp != null && view.tag == url) { view.setImageBitmap(bmp); onLoaded() }
        }
        val waiting = inFlight[url]
        if (waiting != null) { waiting += cb; return }
        inFlight[url] = mutableListOf(cb)
        val dir = File(ctx.applicationContext.cacheDir, "photos").apply { mkdirs() }
        pool.execute {
            val bmp = try { fetch(url, dir) } catch (e: Exception) { null }
            main.post {
                if (bmp != null) memory.put(url, bmp) else failed.add(url)
                inFlight.remove(url)?.forEach { it(bmp) }
            }
        }
    }

    /** Lets photos that failed (e.g. no connection) be tried again on the next refresh. */
    fun retryFailed() = failed.clear()

    private fun fetch(url: String, dir: File): Bitmap? {
        val file = File(dir, sha1(url) + ".img")
        if (!file.exists() || file.length() == 0L) {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 30000
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) KnessetPresenceApp")
            c.setRequestProperty("Referer", "https://main.knesset.gov.il/")
            if (c.responseCode !in 200..299) { c.disconnect(); return null }
            val tmp = File(dir, file.name + ".part")
            c.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            c.disconnect()
            tmp.renameTo(file)
        }
        // decode at a reduced size
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0) { file.delete(); return null }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= SIZE && bounds.outHeight / (sample * 2) >= SIZE) sample *= 2
        val raw = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        // square crop from the top (faces are in the upper part of the portrait)
        val side = minOf(raw.width, raw.height)
        val x = (raw.width - side) / 2
        val sq = Bitmap.createBitmap(raw, x, 0, side, side)
        val out = if (side > SIZE) Bitmap.createScaledBitmap(sq, SIZE, SIZE, true) else sq
        return out
    }

    private fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}

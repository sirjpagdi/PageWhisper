package com.pagewhisper.app.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.pagewhisper.app.discover.OkHttpGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

/**
 * Loads provider covers for the Discover screen. A download belongs to this loader, not to the list row that asked for it, so
 * scrolling a row away (which cancels the row) no longer throws the download away. Each cover is fetched once, retried a few
 * times, kept in memory, and warmed as soon as results arrive.
 */
object CoverLoader {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Semaphore(4)
    private val mem = LruCache<String, ImageBitmap>(160)
    private val inflight = ConcurrentHashMap<String, Deferred<ImageBitmap?>>()

    fun cached(url: String?): ImageBitmap? = url?.let { mem.get(it) }

    /** Starts fetching in the background (results land in the cache). */
    fun prefetch(urls: List<String?>, referer: (String) -> String?) {
        for (u in urls) if (u != null && mem.get(u) == null) start(u, referer(u))
    }

    private fun start(url: String, referer: String?): Deferred<ImageBitmap?> {
        inflight[url]?.let { return it }
        val d = CompletableDeferred<ImageBitmap?>()
        val existing = inflight.putIfAbsent(url, d)
        if (existing != null) return existing
        scope.launch {
            var result: ImageBitmap? = null
            try {
                gate.withPermit {
                    for (attempt in 0 until 3) {
                        try {
                            result = decode(OkHttpGateway.bytes(url, referer))
                            if (result != null) break
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) { /* try again */ }
                        delay(500L * (attempt + 1))
                    }
                }
                result?.let { mem.put(url, it) }
            } finally {
                inflight.remove(url)
                d.complete(result)
            }
        }
        return d
    }

    /** The cover, from memory or the network. Null only after every retry failed. */
    suspend fun load(url: String, referer: String?): ImageBitmap? = cached(url) ?: start(url, referer).await()

    private fun decode(raw: ByteArray): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null // not an image (for example a bot-check page)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 360 && bounds.outHeight / (sample * 2) >= 520) sample *= 2
        return BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
    }
}

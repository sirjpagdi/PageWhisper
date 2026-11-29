package com.pagewhisper.app.discover

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

data class HttpReply(val code: Int, val body: String, val finalUrl: String, val headers: Map<String, String>)

/** All provider traffic goes through this, so tests can replace the network. */
interface HttpGateway {
    suspend fun get(url: String, headers: Map<String, String> = emptyMap()): HttpReply
    suspend fun postForm(url: String, form: Map<String, String>): HttpReply
}

/**
 * Spaces requests to one host. [minIntervalMs] is the least gap between two requests; [maxPerWindow] per [windowMs] is a
 * hard ceiling (RanobeDB asks for at most 60 requests a minute; we stay at 50).
 */
class RequestLimiter(
    private val minIntervalMs: Long,
    private val maxPerWindow: Int = Int.MAX_VALUE,
    private val windowMs: Long = 60_000L,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val stamps = ArrayDeque<Long>()
    private val mutex = Mutex()

    /** How long a request made now must wait, in ms. Pure; used by [acquire] and by tests. */
    fun waitFor(t: Long): Long {
        while (stamps.isNotEmpty() && t - stamps.first() >= windowMs) stamps.removeFirst()
        val gap = if (stamps.isEmpty()) 0L else (stamps.last() + minIntervalMs - t).coerceAtLeast(0L)
        val window = if (stamps.size >= maxPerWindow) (stamps.first() + windowMs - t).coerceAtLeast(0L) else 0L
        return maxOf(gap, window)
    }

    fun record(t: Long) { stamps.addLast(t) }

    suspend fun acquire() = mutex.withLock {
        val w = waitFor(now())
        if (w > 0) delay(w)
        record(now())
    }
}

/** Recognises answers that are a bot check, not content. PageWhisper stops there and offers the original site instead. */
object Challenge {
    private val MARKERS = listOf(
        "just a moment", "cf-browser-verification", "challenge-platform", "attention required! | cloudflare",
        "cf-challenge", "g-recaptcha", "h-captcha", "hcaptcha.com", "checking your browser", "verify you are human",
        "enable javascript and cookies to continue",
    )

    fun isChallenge(code: Int, body: String, headers: Map<String, String>): Boolean {
        if (headers["cf-mitigated"]?.contains("challenge", ignoreCase = true) == true) return true
        if (code != 200 && code != 403 && code != 503 && code != 429) return false
        val head = body.take(6000).lowercase()
        return MARKERS.any { it in head } && (code != 200 || body.length < 20_000)
    }

    /** Turns a reply into the page text or the right [SourceException]. */
    fun check(r: HttpReply, what: String): String {
        if (isChallenge(r.code, r.body, r.headers)) throw SourceException(FailureKind.BLOCKED, "$what: the site asks for a bot check, which PageWhisper does not bypass.")
        return when (r.code) {
            in 200..299 -> r.body
            401, 402 -> throw SourceException(FailureKind.AUTH, "$what: sign-in or payment is required.")
            429 -> throw SourceException(FailureKind.RATE_LIMITED, "$what: the site says too many requests. Try again later.")
            else -> throw SourceException(FailureKind.HTTP, "$what: HTTP ${r.code}")
        }
    }
}

/**
 * The real network. Honest user agent (no pretending to be a browser), one limiter per host, no retries on 403/429/503,
 * no proxies and no cookies kept between calls.
 */
object OkHttpGateway : HttpGateway {
    const val UA = "PageWhisper/0.9.0 (Android; personal reading app; client-side, no server)"
    private const val MAX_BODY = 3_000_000L

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).callTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true).build()

    private val limiters = HashMap<String, RequestLimiter>()

    /** Per-host spacing. RanobeDB: a ceiling of 50 a minute. Scraped sites: at least 1.2 s between requests. */
    @Synchronized
    private fun limiterFor(host: String): RequestLimiter = limiters.getOrPut(host) {
        if (host.endsWith("ranobedb.org")) RequestLimiter(minIntervalMs = 400, maxPerWindow = 50) else RequestLimiter(minIntervalMs = 1200)
    }

    private val imageLimiters = HashMap<String, RequestLimiter>()

    /** Covers are static files, so they get a lighter spacing than pages. */
    @Synchronized
    private fun imageLimiterFor(host: String): RequestLimiter = imageLimiters.getOrPut(host) { RequestLimiter(minIntervalMs = 250) }

    private suspend fun run(req: Request): HttpReply {
        limiterFor(req.url.host).acquire()
        return withContext(Dispatchers.IO) {
            try {
                client.newCall(req).execute().use { r ->
                    val body = r.body?.source()?.let { s -> s.request(MAX_BODY + 1); s.buffer.clone().readUtf8().take(MAX_BODY.toInt()) }.orEmpty()
                    HttpReply(r.code, body, r.request.url.toString(), r.headers.toMultimap().mapKeys { it.key.lowercase() }.mapValues { it.value.joinToString(",") })
                }
            } catch (e: IOException) {
                throw SourceException(FailureKind.NETWORK, "Network problem: ${e.message ?: e.javaClass.simpleName}", e)
            }
        }
    }

    override suspend fun get(url: String, headers: Map<String, String>): HttpReply =
        run(Request.Builder().url(url).header("User-Agent", UA).header("Accept-Language", "en").apply { headers.forEach { (k, v) -> header(k, v) } }.build())

    /** A cover image. Same honest user agent and per-host spacing as everything else. */
    suspend fun bytes(url: String, maxBytes: Long = 4_000_000L): ByteArray {
        imageLimiterFor(url.toHttpUrl().host).acquire()
        return withContext(Dispatchers.IO) {
            try {
                client.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
                    if (!r.isSuccessful) throw SourceException(FailureKind.HTTP, "Image: HTTP ${r.code}")
                    val src = r.body?.source() ?: throw SourceException(FailureKind.HTTP, "Image: empty answer")
                    src.request(maxBytes + 1)
                    if (src.buffer.size > maxBytes) throw SourceException(FailureKind.HTTP, "Image: too large")
                    src.buffer.readByteArray()
                }
            } catch (e: IOException) {
                throw SourceException(FailureKind.NETWORK, "Network problem: ${e.message ?: e.javaClass.simpleName}", e)
            }
        }
    }

    override suspend fun postForm(url: String, form: Map<String, String>): HttpReply {
        val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
        return run(Request.Builder().url(url).header("User-Agent", UA).header("Accept-Language", "en").post(body).build())
    }
}

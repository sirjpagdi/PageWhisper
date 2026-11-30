package com.pagewhisper.app.discover

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What one provider is doing. Shown as a small status line per provider. */
sealed interface ProviderState {
    data object Idle : ProviderState
    data object Loading : ProviderState
    data class Done(val count: Int, val page: Int, val hasMore: Boolean) : ProviderState
    data class Failed(val kind: FailureKind, val message: String) : ProviderState
}

/** One message from one provider: its new state and, when it finished, its results. */
data class DiscoverUpdate(val providerId: String, val state: ProviderState, val results: List<NovelSearchResult> = emptyList())

/**
 * Runs one operation (search, latest, completed) on several providers at the same time. Each provider has its own
 * coroutine, its own timeout and its own failure, so a slow or failing provider never delays or breaks the others. Results
 * are emitted as each provider answers. No Android code here, so it is unit tested on the JVM.
 */
object DiscoverEngine {
    const val TIMEOUT_MS = 25_000L

    fun run(
        sources: List<NovelSource>,
        pageFor: (String) -> Int = { 1 },
        timeoutMs: Long = TIMEOUT_MS,
        op: suspend (NovelSource, Int) -> SourcePage<NovelSearchResult>,
    ): Flow<DiscoverUpdate> = channelFlow {
        for (s in sources) {
            launch {
                send(DiscoverUpdate(s.id, ProviderState.Loading))
                val page = pageFor(s.id)
                send(runOne(s, page, timeoutMs, op))
            }
        }
    }

    suspend fun runOne(
        s: NovelSource, page: Int, timeoutMs: Long,
        op: suspend (NovelSource, Int) -> SourcePage<NovelSearchResult>,
    ): DiscoverUpdate = try {
        val r = withTimeoutOrNull(timeoutMs) { withRetry { op(s, page) } }
        if (r == null) DiscoverUpdate(s.id, ProviderState.Failed(FailureKind.NETWORK, "${s.displayName} did not answer in time."))
        else DiscoverUpdate(s.id, ProviderState.Done(r.items.size, r.page, r.hasMore), r.items)
    } catch (e: CancellationException) {
        throw e
    } catch (e: SourceException) {
        DiscoverUpdate(s.id, ProviderState.Failed(e.kind, e.message ?: "${s.displayName} failed."))
    } catch (e: Throwable) {
        DiscoverUpdate(s.id, ProviderState.Failed(FailureKind.PARSE, "${s.displayName}: ${e.message ?: e.javaClass.simpleName}"))
    }

    /** Runs [load], and once more after a short pause if the connection dropped. Bot checks, rate limits and parse errors are not retried. */
    suspend fun <T> withRetry(load: suspend () -> T): T = try {
        load()
    } catch (e: SourceException) {
        if (e.kind != FailureKind.NETWORK) throw e
        delay(700)
        load()
    }

    /** Appends new results to the list. A hit is identified by provider + provider id only; equal titles are never merged. */
    fun merge(current: List<NovelSearchResult>, incoming: List<NovelSearchResult>): List<NovelSearchResult> {
        val seen = current.mapTo(HashSet()) { it.providerId + "\u0000" + it.novelId }
        return current + incoming.filter { seen.add(it.providerId + "\u0000" + it.novelId) }
    }
}

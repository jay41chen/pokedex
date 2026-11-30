package io.github.jay41chen.pokedex.data.sync

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Runs [block] for each item, at most [size] at a time, starting items in list order.
 * Returns when every item is done; if a block throws, the others are cancelled and the exception propagates.
 *
 * Why sync limits itself although OkHttp's Dispatcher can also cap requests per host:
 * - The limit is sync's policy toward PokéAPI (rate-limit unit unknown; ADR 0003 sizes a round at about 40 s with 5).
 * - It can be tested without OkHttp: sync tests assert the maximum number of requests in flight.
 * - Queue order is what guarantees details before species, ids ascending.
 * The OkHttp client raises its per-host cap so that this pool is the only limit (DataModule).
 */
internal class WorkerPool(private val size: Int) {
    init { require(size > 0) { "size must be positive: $size" } }

    suspend fun <T> run(items: List<T>, block: suspend (T) -> Unit): Unit = coroutineScope {
        val queue = Channel<T>(Channel.UNLIMITED)
        items.forEach { queue.trySend(it) }
        queue.close()
        repeat(size) { launch { for (item in queue) block(item) } }
    }
}

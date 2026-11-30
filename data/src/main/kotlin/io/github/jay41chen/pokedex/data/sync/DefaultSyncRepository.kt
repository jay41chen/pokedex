package io.github.jay41chen.pokedex.data.sync

import io.github.jay41chen.pokedex.data.logging.DataLogger
import io.github.jay41chen.pokedex.data.mapper.InvalidDataException
import io.github.jay41chen.pokedex.data.mapper.toEntities
import io.github.jay41chen.pokedex.data.mapper.toEntity
import io.github.jay41chen.pokedex.data.remote.PokeApi
import io.github.jay41chen.pokedex.data.remote.PokeApiUrls
import io.github.jay41chen.pokedex.data.remote.isRetryableHttpCode
import io.github.jay41chen.pokedex.domain.model.PokemonScope
import io.github.jay41chen.pokedex.domain.model.SyncResult
import io.github.jay41chen.pokedex.domain.model.SyncStatus
import io.github.jay41chen.pokedex.domain.repository.SyncRepository
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.TimeSource as MonotonicTimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import retrofit2.HttpException

internal class DefaultSyncRepository(
    private val api: PokeApi,
    private val store: SyncStore,
    private val connectivity: ConnectivityChecker,
    private val reporter: PermanentFailureReporter,
    private val scope: CoroutineScope,
    private val logger: DataLogger,
) : SyncRepository {

    private val _status = MutableStateFlow<SyncStatus>(SyncStatus.Idle)
    override val status: StateFlow<SyncStatus> = _status.asStateFlow()

    override fun requestSync() {
        // State machine: Idle/Finished --(requestSync, CAS)--> Running --(round ends, single writer)--> Finished.
        // The CAS makes two simultaneous calls start only one round (spec round 4b).
        // The round number is carried by Finished itself: next = previous Finished.round + 1 (Idle -> 0).
        // It is read from the state the CAS replaced, so no separate counter field is needed.
        var previousRound = 0L
        while (true) {
            val current = _status.value
            if (current == SyncStatus.Running) return
            val previous = (current as? SyncStatus.Finished)?.round ?: 0L
            if (_status.compareAndSet(current, SyncStatus.Running)) {
                previousRound = previous
                break
            }
        }
        // Cancellation propagates through Retrofit suspend functions to the OkHttp call (spec round 4b).
        // The application scope is only cancelled when the process ends; not handled separately.
        val round = previousRound + 1
        scope.launch {
            val mark = MonotonicTimeSource.Monotonic.markNow()
            val state = RoundState()
            logger.info { "round=$round start" }
            // The finally block guarantees status is written back to Finished however the block ends
            // (including cancellation and Error), per spec round 4b: status must never stay in Running.
            var result: SyncResult = SyncResult.PartialFailure
            var suffix = ""
            try {
                result = runRound(round, state)
            } catch (e: CancellationException) {
                suffix = " cancelled=true"
                throw e
            } catch (e: Exception) {
                // Unexpected exceptions (pendingIds, isOnline, reporter, ...) must not leave status stuck
                // in Running. Missing data stays in pendingIds and is fetched on the next foreground.
                logger.warn("round=$round failed unexpectedly", e)
                suffix = " error=${e.javaClass.simpleName}"
            } finally {
                _status.value = SyncStatus.Finished(round, result)
                logger.info {
                    "round=$round end result=${result::class.simpleName} ok=${state.ok.get()} " +
                        "transient=${state.transient.get()} permanent=${state.permanent.get()} " +
                        "writeFail=${state.writeFail.get()} ms=${mark.elapsedNow().inWholeMilliseconds}$suffix"
                }
            }
        }
    }

    private sealed interface Job {
        val id: Int

        data class Detail(override val id: Int) : Job
        data class Species(override val id: Int) : Job
    }

    private enum class Kind { Transient, Permanent, Offline }

    /** Thrown to cancel all workers when connectivity is lost mid-round. */
    private class OfflineAbort : Exception()

    private class RoundState {
        val transientFailure = AtomicBoolean(false)
        val localWriteFailure = AtomicBoolean(false)
        val ok = AtomicInteger(0)
        val transient = AtomicInteger(0)
        val permanent = AtomicInteger(0)
        val writeFail = AtomicInteger(0)
    }

    private suspend fun runRound(round: Long, state: RoundState): SyncResult {
        if (!connectivity.isOnline()) return SyncResult.Offline

        var pending = store.pendingIds()
        logger.info {
            "round=$round pending list=${pending.needList} detail=${pending.detailIds.size} " +
                "species=${pending.speciesIds.size}"
        }
        if (pending.needList) {
            val limit = PokemonScope.MAX_ID
            val entities = try {
                api.list(limit).toEntities()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return when (classify(e)) {
                    Kind.Offline -> SyncResult.Offline
                    Kind.Transient -> {
                        logger.warn("round=$round transient url=${PokeApiUrls.list(limit)}", e)
                        state.transient.incrementAndGet()
                        SyncResult.PartialFailure
                    }
                    Kind.Permanent -> {
                        state.permanent.incrementAndGet()
                        logger.info { "round=$round permanent url=${PokeApiUrls.list(limit)}" }
                        safeReport(round, PokeApiUrls.list(limit), e)
                        // Per spec (PO confirmed): permanent failures don't affect the result, so a list
                        // failure with no data still returns Success. Listed in the backlog.
                        SyncResult.Success
                    }
                }
            }
            try {
                store.writeList(entities)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn("round=$round list write failed", e)
                state.writeFail.incrementAndGet()
                return SyncResult.PartialFailure
            }
            state.ok.incrementAndGet()
            pending = store.pendingIds()
            logger.info { "round=$round pending detail=${pending.detailIds.size} species=${pending.speciesIds.size}" }
        }

        val queue = Channel<Job>(Channel.UNLIMITED)
        pending.detailIds.forEach { queue.trySend(Job.Detail(it)) }
        pending.speciesIds.forEach { queue.trySend(Job.Species(it)) }
        queue.close()

        try {
            coroutineScope {
                repeat(WORKER_COUNT) {
                    launch { for (job in queue) process(round, job, state) }
                }
            }
        } catch (_: OfflineAbort) {
            return SyncResult.Offline
        }
        return if (state.transientFailure.get() || state.localWriteFailure.get()) {
            SyncResult.PartialFailure
        } else {
            SyncResult.Success
        }
    }

    private suspend fun process(round: Long, job: Job, state: RoundState) {
        when (job) {
            is Job.Detail -> {
                val (detail, types) = fetch(round, PokeApiUrls.pokemon(job.id), state) {
                    api.pokemon(job.id).toEntities(job.id)
                } ?: return
                write(round, state) { store.writeDetail(detail, types) }
            }
            is Job.Species -> {
                val species = fetch(round, PokeApiUrls.species(job.id), state) {
                    api.species(job.id).toEntity(job.id)
                } ?: return
                write(round, state) { store.writeSpecies(species) }
            }
        }
    }

    /** Fetch + convert. Returns null if this job failed (already classified and recorded). */
    private suspend fun <T> fetch(round: Long, url: String, state: RoundState, block: suspend () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            when (classify(e)) {
                Kind.Offline -> throw OfflineAbort()
                Kind.Transient -> {
                    logger.warn("round=$round transient url=$url", e)
                    state.transientFailure.set(true)
                    state.transient.incrementAndGet()
                }
                Kind.Permanent -> {
                    state.permanent.incrementAndGet()
                    logger.info { "round=$round permanent url=$url" }
                    safeReport(round, url, e)
                }
            }
            null
        }

    /**
     * A failed write leaves no row, so the id stays in pendingIds and is re-fetched the next time
     * the app returns to the foreground. No buffer.
     */
    private suspend fun write(round: Long, state: RoundState, block: suspend () -> Unit) {
        try {
            block()
            state.ok.incrementAndGet()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("round=$round store write failed", e)
            state.localWriteFailure.set(true)
            state.writeFail.incrementAndGet()
        }
    }

    /**
     * The reporter only does side work such as logging or clearing caches. Its failure must not abort
     * the round or make the result worse.
     */
    private fun safeReport(round: Long, url: String, cause: Exception) {
        try {
            reporter.report(url, cause)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("round=$round failure reporter failed for $url", e)
        }
    }

    private fun classify(e: Exception): Kind = when (e) {
        is IOException -> if (!connectivity.isOnline()) Kind.Offline else Kind.Transient
        is HttpException -> if (isRetryableHttpCode(e.code())) Kind.Transient else Kind.Permanent
        is SerializationException, is InvalidDataException -> Kind.Permanent
        // Unlisted exceptions are transient (spec round 4b).
        else -> Kind.Transient
    }

    private companion object {
        const val WORKER_COUNT = 5
    }
}

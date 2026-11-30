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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.TimeSource as MonotonicTimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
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
        // Set Running atomically and look at the old value, so two simultaneous calls start only one round (spec round 4b).
        // Writing Running over Running changes nothing (StateFlow skips equal values); the old value tells us whether a round was already running.
        val before = _status.getAndUpdate { SyncStatus.Running }
        if (before == SyncStatus.Running) return // a round is already running: ignore this call

        val round = ((before as? SyncStatus.Finished)?.round ?: 0L) + 1
        // Cancellation propagates through Retrofit suspend functions to the OkHttp call (spec round 4b).
        // The application scope is only cancelled when the process ends; not handled separately.
        scope.launch {
            val mark = MonotonicTimeSource.Monotonic.markNow()
            val counters = RoundCounters()
            logger.info { "round=$round start" }
            // The finally block guarantees status is written back to Finished however the block ends
            // (including cancellation and Error), per spec round 4b: status must never stay in Running.
            var result: SyncResult = SyncResult.PartialFailure
            var suffix = ""
            try {
                result = runRound(round, counters)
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
                    "round=$round end result=${result::class.simpleName} ok=${counters.ok.get()} " +
                        "transient=${counters.transient.get()} permanent=${counters.permanent.get()} " +
                        "writeFail=${counters.writeFail.get()} ms=${mark.elapsedNow().inWholeMilliseconds}$suffix"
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

    /**
     * Counters for one round, shared by the list step and the [WORKER_COUNT] workers (hence atomic).
     * transient or writeFail > 0 makes the round PartialFailure; permanent never affects the result.
     * All four go into the round's end log.
     */
    private class RoundCounters {
        val ok = AtomicInteger(0)
        val transient = AtomicInteger(0)
        val permanent = AtomicInteger(0)
        val writeFail = AtomicInteger(0)
    }

    private suspend fun runRound(round: Long, counters: RoundCounters): SyncResult {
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
                        counters.transient.incrementAndGet()
                        SyncResult.PartialFailure
                    }
                    Kind.Permanent -> {
                        counters.permanent.incrementAndGet()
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
                counters.writeFail.incrementAndGet()
                return SyncResult.PartialFailure
            }
            counters.ok.incrementAndGet()
            pending = store.pendingIds()
            logger.info { "round=$round pending detail=${pending.detailIds.size} species=${pending.speciesIds.size}" }
        }

        val jobs: List<Job> = pending.detailIds.map { Job.Detail(it) } + pending.speciesIds.map { Job.Species(it) }
        try {
            WorkerPool(WORKER_COUNT).run(jobs) { process(round, it, counters) }
        } catch (_: OfflineAbort) {
            return SyncResult.Offline
        }
        return if (counters.transient.get() > 0 || counters.writeFail.get() > 0) {
            SyncResult.PartialFailure
        } else {
            SyncResult.Success
        }
    }

    private suspend fun process(round: Long, job: Job, counters: RoundCounters) {
        when (job) {
            is Job.Detail -> {
                val (detail, types) = fetch(round, PokeApiUrls.pokemon(job.id), counters) {
                    api.pokemon(job.id).toEntities(job.id)
                } ?: return
                write(round, counters) { store.writeDetail(detail, types) }
            }
            is Job.Species -> {
                val species = fetch(round, PokeApiUrls.species(job.id), counters) {
                    api.species(job.id).toEntity(job.id)
                } ?: return
                write(round, counters) { store.writeSpecies(species) }
            }
        }
    }

    /** Fetch + convert. Returns null if this job failed (already classified and recorded). */
    private suspend fun <T> fetch(round: Long, url: String, counters: RoundCounters, block: suspend () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            when (classify(e)) {
                Kind.Offline -> throw OfflineAbort()
                Kind.Transient -> {
                    logger.warn("round=$round transient url=$url", e)
                    counters.transient.incrementAndGet()
                }
                Kind.Permanent -> {
                    counters.permanent.incrementAndGet()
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
    private suspend fun write(round: Long, counters: RoundCounters, block: suspend () -> Unit) {
        try {
            block()
            counters.ok.incrementAndGet()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("round=$round store write failed", e)
            counters.writeFail.incrementAndGet()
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

    internal companion object {
        const val WORKER_COUNT = 5
    }
}

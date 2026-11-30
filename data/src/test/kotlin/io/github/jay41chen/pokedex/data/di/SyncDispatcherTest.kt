package io.github.jay41chen.pokedex.data.di

import io.github.jay41chen.pokedex.data.sync.DefaultSyncRepository
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncDispatcherTest {

    @Test
    fun `W5 per-host cap is not below the sync worker count`() {
        val perHost = syncDispatcher().maxRequestsPerHost
        assertTrue(
            "maxRequestsPerHost=$perHost < WORKER_COUNT=${DefaultSyncRepository.WORKER_COUNT}",
            perHost >= DefaultSyncRepository.WORKER_COUNT,
        )
    }
}

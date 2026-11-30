package io.github.jay41chen.pokedex.ui.main

import io.github.jay41chen.pokedex.domain.model.SyncResult
import io.github.jay41chen.pokedex.domain.model.SyncStatus
import io.github.jay41chen.pokedex.domain.usecase.ObserveSyncStatus
import io.github.jay41chen.pokedex.domain.usecase.RequestSync
import io.github.jay41chen.pokedex.testing.FakeAppLogger
import io.github.jay41chen.pokedex.testing.FakeSyncRepository
import org.junit.Assert.assertEquals
import org.junit.Test

class MainViewModelTest {
    private val syncRepo = FakeSyncRepository()
    private val logger = FakeAppLogger()

    private fun createViewModel() = MainViewModel(
        requestSync = RequestSync(syncRepo),
        observeSyncStatus = ObserveSyncStatus(syncRepo),
        logger = logger,
    )

    @Test
    fun `V9 offline result triggers one sync when network becomes available`() {
        val vm = createViewModel()
        syncRepo.status.value = SyncStatus.Finished(1, SyncResult.Offline)

        vm.onNetworkAvailable()

        assertEquals(1, syncRepo.requestSyncCount)
    }

    @Test
    fun `V9 success result does not trigger sync when network becomes available`() {
        val vm = createViewModel()
        syncRepo.status.value = SyncStatus.Finished(1, SyncResult.Success)

        vm.onNetworkAvailable()

        assertEquals(0, syncRepo.requestSyncCount)
    }

    @Test
    fun `V9 partial failure result does not trigger sync when network becomes available`() {
        val vm = createViewModel()
        syncRepo.status.value = SyncStatus.Finished(1, SyncResult.PartialFailure)

        vm.onNetworkAvailable()

        assertEquals(0, syncRepo.requestSyncCount)
    }

    @Test
    fun `L7 foreground logs trigger foreground`() {
        val vm = createViewModel()

        vm.onAppForegrounded()

        assertEquals(listOf("trigger=foreground"), logger.infos)
    }

    @Test
    fun `L8 offline network available logs action sync`() {
        val vm = createViewModel()
        syncRepo.status.value = SyncStatus.Finished(1, SyncResult.Offline)

        vm.onNetworkAvailable()

        assertEquals(listOf("trigger=network action=sync"), logger.infos)
        assertEquals(1, syncRepo.requestSyncCount)
    }

    @Test
    fun `L9 non offline network available logs skip with status`() {
        val vm = createViewModel()
        syncRepo.status.value = SyncStatus.Finished(1, SyncResult.Success)

        vm.onNetworkAvailable()

        assertEquals(
            listOf("trigger=network action=skip status=Finished(round=1, result=Success)"),
            logger.infos,
        )
        assertEquals(0, syncRepo.requestSyncCount)
    }
}

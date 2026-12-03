package com.nltv.chafenqi.view.home

import androidx.lifecycle.viewModelScope
import com.nltv.chafenqi.storage.user.CFQUser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module

@OptIn(ExperimentalCoroutinesApi::class)
class HomePageRefreshTest {
    @Before
    fun setUp() {
        startKoin { modules(module { single { CFQUser() } }) }
    }

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun repeatedTriggersShareOneRefreshUntilBothGamesFinish() = testRefresh { refresh ->
        refresh.start()
        refresh.start()
        runCurrent()

        assertEquals(1, refresh.maimaiStarts)
        assertEquals(0, refresh.chunithmStarts)
        assertTrue(refresh.isRefreshing)

        refresh.maimaiLoaded.complete(Unit)
        runCurrent()
        refresh.start()
        runCurrent()

        assertEquals(1, refresh.maimaiStarts)
        assertEquals(1, refresh.chunithmStarts)
        assertTrue(refresh.isRefreshing)
        assertEquals(0, refresh.updates)

        refresh.chunithmLoaded.complete(Unit)
        runCurrent()

        assertFalse(refresh.isRefreshing)
        assertEquals(listOf(true, false), refresh.refreshingChanges)
        assertEquals(1, refresh.updates)
    }

    @Test
    fun cancelledLoadClearsRefreshAndAllowsRetry() = testRefresh { refresh ->
        refresh.start()
        runCurrent()
        refresh.maimaiLoaded.complete(Unit)
        runCurrent()
        refresh.chunithmLoaded.cancel()
        runCurrent()

        assertFalse(refresh.isRefreshing)
        assertEquals(0, refresh.updates)
        assertTrue(refresh.errors.isEmpty())

        refresh.chunithmLoaded = CompletableDeferred()
        refresh.start()
        runCurrent()
        assertTrue(refresh.isRefreshing)
        refresh.chunithmLoaded.complete(Unit)
        runCurrent()

        assertFalse(refresh.isRefreshing)
        assertEquals(2, refresh.maimaiStarts)
        assertEquals(2, refresh.chunithmStarts)
        assertEquals(1, refresh.updates)
    }

    @Test
    fun failedLoadClearsRefreshAndAllowsRetry() = testRefresh { refresh ->
        val failure = IllegalStateException("load failed")
        refresh.start()
        runCurrent()
        refresh.maimaiLoaded.complete(Unit)
        runCurrent()
        refresh.chunithmLoaded.completeExceptionally(failure)
        runCurrent()

        assertFalse(refresh.isRefreshing)
        assertEquals(0, refresh.updates)
        val reported = refresh.errors.single()
        assertEquals(failure::class, reported::class)
        assertEquals(failure.message, reported.message)

        refresh.chunithmLoaded = CompletableDeferred()
        refresh.start()
        runCurrent()
        assertTrue(refresh.isRefreshing)
        refresh.chunithmLoaded.complete(Unit)
        runCurrent()

        assertFalse(refresh.isRefreshing)
        assertEquals(2, refresh.maimaiStarts)
        assertEquals(2, refresh.chunithmStarts)
        assertEquals(1, refresh.updates)
    }

    @Test
    fun cancellingViewModelScopeClearsRefresh() = testRefresh { refresh ->
        refresh.start()
        runCurrent()
        assertTrue(refresh.isRefreshing)

        refresh.model.viewModelScope.cancel()
        runCurrent()

        assertFalse(refresh.isRefreshing)
        assertEquals(0, refresh.chunithmStarts)
        assertEquals(0, refresh.updates)
    }

    private fun testRefresh(test: TestScope.(RefreshProbe) -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val model = HomePageViewModel()
        try {
            test(RefreshProbe(model))
        } finally {
            model.viewModelScope.cancel()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    private class RefreshProbe(val model: HomePageViewModel) {
        val maimaiLoaded = CompletableDeferred<Unit>()
        var chunithmLoaded = CompletableDeferred<Unit>()
        val refreshingChanges = mutableListOf<Boolean>()
        val errors = mutableListOf<Exception>()
        val isRefreshing get() = refreshingChanges.lastOrNull() == true
        var maimaiStarts = 0
        var chunithmStarts = 0
        var updates = 0

        fun start() {
            model.refreshUserData(
                setRefreshing = { refreshingChanges += it },
                loadMaimai = {
                    maimaiStarts++
                    maimaiLoaded.await()
                },
                loadChunithm = {
                    chunithmStarts++
                    chunithmLoaded.await()
                },
                onSuccess = { updates++ },
                onFailure = { errors += it }
            )
        }
    }
}

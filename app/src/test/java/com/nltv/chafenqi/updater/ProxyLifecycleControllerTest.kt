package com.nltv.chafenqi.updater

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class ProxyLifecycleControllerTest {

    @Test
    fun requestStopDoesNotBlockMainThreadAndReleasesInOrder() = withController { harness ->
        harness.controller.requestStart()
        harness.awaitWorker()
        harness.controller.onNativeStarted()
        assertTrue(harness.proxyState.running.value)

        val stopEntered = CompletableDeferred<Unit>()
        val releaseStop = CountDownLatch(1)
        harness.onStopNative = { pfd ->
            harness.events += "stopNative($pfd)"
            stopEntered.complete(Unit)
            assertTrue("stopNative timed out", releaseStop.await(5, TimeUnit.SECONDS))
        }

        // M12: requestStop() returns immediately even while native pthread_join blocks.
        harness.controller.requestStop()
        stopEntered.await()

        assertTrue(harness.closedPfds.isEmpty())
        assertEquals(0, harness.stopServiceUiCount.get())
        assertTrue(harness.proxyState.running.value)

        releaseStop.countDown()
        harness.awaitWorker()

        assertEquals(
            listOf(
                "establishVpn(1)",
                "startNative(1)",
                "running=true",
                "stopNative(1)",
                "closeVpn(1)",
                "running=false"
            ),
            harness.events.toList()
        )
        assertEquals(0, harness.stopServiceUiCount.get())

        harness.drainMain()
        assertFalse(harness.proxyState.running.value)
        assertEquals(1, harness.stopServiceUiCount.get())
        assertEquals(
            listOf(
                "establishVpn(1)",
                "startNative(1)",
                "running=true",
                "stopNative(1)",
                "closeVpn(1)",
                "running=false",
                "stopServiceUi"
            ),
            harness.events.toList()
        )
    }

    @Test
    fun startNativeFailureClosesVpnStopsUiAndAllowsRestart() = withController { harness ->
        var nextStartResult = false
        harness.onStartNative = { pfd ->
            harness.events += "startNative($pfd)"
            nextStartResult
        }

        harness.controller.requestStart()
        harness.awaitWorker()
        harness.drainMain()

        assertEquals(listOf(1), harness.closedPfds)
        assertEquals(1, harness.stopServiceUiCount.get())
        assertEquals(0, harness.stoppedPfds.size)
        assertFalse(harness.proxyState.running.value)
        assertTrue(harness.stateHistory.isEmpty())

        nextStartResult = true
        harness.controller.requestStart()
        harness.awaitWorker()
        harness.drainMain()
        assertFalse(harness.proxyState.running.value)

        harness.controller.onNativeStarted()
        assertTrue(harness.proxyState.running.value)
        assertEquals(listOf(1), harness.closedPfds)
        assertEquals(1, harness.stopServiceUiCount.get())
    }

    @Test
    fun readinessGateAndStaleNativeStartedIgnoredAfterStop() = withController { harness ->
        harness.controller.requestStart()
        harness.awaitWorker()

        // M13: running stays false after jni_start returns true until nativeStarted() fires.
        assertFalse(harness.proxyState.running.value)

        harness.controller.onNativeStarted()
        assertTrue(harness.proxyState.running.value)

        harness.controller.requestStop()
        harness.awaitWorker()
        harness.drainMain()
        assertFalse(harness.proxyState.running.value)

        // Second start: stop before nativeStarted() arrives.
        harness.controller.requestStart()
        harness.awaitWorker()
        assertFalse(harness.proxyState.running.value)

        harness.controller.requestStop()
        harness.controller.onNativeStarted()
        harness.awaitWorker()
        harness.drainMain()

        assertFalse(harness.proxyState.running.value)
        assertEquals(listOf(1, 2), harness.stoppedPfds)
        assertEquals(listOf(1, 2), harness.closedPfds)
        assertEquals(2, harness.stopServiceUiCount.get())
        assertEquals(listOf(true, false), harness.stateHistory)
    }

    @Test
    fun nativeExitReapsThreadClosesVpnStopsUiAndAllowsRestart() = withController { harness ->
        harness.controller.requestStart()
        harness.awaitWorker()
        harness.controller.onNativeStarted()
        assertTrue(harness.proxyState.running.value)

        harness.controller.onNativeExit("epoll_wait error")
        assertFalse(harness.proxyState.running.value)

        harness.awaitWorker()
        harness.drainMain()

        assertEquals(listOf(1), harness.stoppedPfds)
        assertEquals(listOf(1), harness.closedPfds)
        assertEquals(1, harness.stopServiceUiCount.get())
        assertEquals(
            listOf(
                "establishVpn(1)",
                "startNative(1)",
                "running=true",
                "running=false",
                "stopNative(1)",
                "closeVpn(1)",
                "stopServiceUi"
            ),
            harness.events.toList()
        )

        harness.controller.requestStart()
        harness.awaitWorker()
        assertFalse(harness.proxyState.running.value)
        harness.controller.onNativeStarted()
        assertTrue(harness.proxyState.running.value)
        assertEquals(listOf(1), harness.closedPfds)
    }

    @Test
    fun repeatedStopsRevokeAndDestroyDoNotDoubleCloseAndRevokeClearsState() = withController { harness ->
        harness.controller.requestStart()
        harness.awaitWorker()
        harness.controller.onNativeStarted()
        assertTrue(harness.proxyState.running.value)

        harness.controller.requestStop()
        harness.controller.requestStop()
        harness.controller.onRevoke()
        harness.awaitWorker()
        harness.drainMain()
        harness.controller.onDestroyBlocking()

        assertFalse(harness.proxyState.running.value)
        assertEquals(listOf(1), harness.stoppedPfds)
        assertEquals(listOf(1), harness.closedPfds)
        assertEquals(1, harness.stopServiceUiCount.get())
    }

    @Test
    fun revokeClearsStateAndReleasesResourcesOnce() = withController { harness ->
        harness.controller.requestStart()
        harness.awaitWorker()
        harness.controller.onNativeStarted()
        assertTrue(harness.proxyState.running.value)

        harness.controller.onRevoke()
        harness.awaitWorker()
        harness.drainMain()
        harness.controller.onRevoke()
        harness.awaitWorker()
        harness.drainMain()
        harness.controller.onDestroyBlocking()

        assertFalse(harness.proxyState.running.value)
        assertEquals(listOf(1), harness.stoppedPfds)
        assertEquals(listOf(1), harness.closedPfds)
        assertEquals(1, harness.stopServiceUiCount.get())
    }

    @Test
    fun onDestroyBlockingStopsActiveSessionWithoutUiAndNoopsWhenIdle() = withController { harness ->
        harness.controller.requestStart()
        harness.awaitWorker()
        harness.controller.onNativeStarted()
        assertTrue(harness.proxyState.running.value)

        harness.controller.onDestroyBlocking()

        assertFalse(harness.proxyState.running.value)
        assertEquals(listOf(1), harness.stoppedPfds)
        assertEquals(listOf(1), harness.closedPfds)
        assertEquals(0, harness.stopServiceUiCount.get())

        // Subsequent destroy returns immediately without double cleanup.
        harness.controller.onDestroyBlocking()
        assertEquals(listOf(1), harness.stoppedPfds)
        assertEquals(listOf(1), harness.closedPfds)
    }

    private fun withController(block: suspend TestScope.(ControllerHarness) -> Unit) = runTest {
        val mainDispatcher = StandardTestDispatcher()
        val workerExecutor = Executors.newSingleThreadExecutor()
        val workerDispatcher = workerExecutor.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
        val harness = ControllerHarness(scope, workerDispatcher, mainDispatcher)
        try {
            block(harness)
        } finally {
            harness.controller.onDestroyBlocking()
            scope.cancel()
            workerDispatcher.close()
        }
    }

    private class ControllerHarness(
        scope: CoroutineScope,
        private val workerDispatcher: kotlinx.coroutines.CoroutineDispatcher,
        private val mainDispatcher: TestDispatcher
    ) {
        val events: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val stateHistory: MutableList<Boolean> = Collections.synchronizedList(mutableListOf())
        val closedPfds: MutableList<Int> = Collections.synchronizedList(mutableListOf())
        val stoppedPfds: MutableList<Int> = Collections.synchronizedList(mutableListOf())
        val stopServiceUiCount = AtomicInteger(0)

        private val nextPfd = AtomicInteger(0)
        var hasPermission: () -> Boolean = { true }
        var onStartNative: (Int) -> Boolean = { pfd ->
            events += "startNative($pfd)"
            true
        }
        var onStopNative: (Int) -> Unit = { pfd ->
            events += "stopNative($pfd)"
        }

        val proxyState = ProxyRunningState { running ->
            stateHistory += running
            events += "running=$running"
        }

        val controller = ProxyLifecycleController<Int>(
            proxyState = proxyState,
            scope = scope,
            workerDispatcher = workerDispatcher,
            mainDispatcher = mainDispatcher,
            hasVpnPermission = { hasPermission() },
            establishVpn = {
                val pfd = nextPfd.incrementAndGet()
                events += "establishVpn($pfd)"
                pfd
            },
            startNative = { pfd -> onStartNative(pfd) },
            stopNative = { pfd ->
                stoppedPfds += pfd
                onStopNative(pfd)
            },
            closeVpn = { pfd ->
                closedPfds += pfd
                events += "closeVpn($pfd)"
            },
            stopServiceUi = {
                stopServiceUiCount.incrementAndGet()
                events += "stopServiceUi"
            }
        )

        suspend fun awaitWorker() {
            withContext(workerDispatcher) {}
        }

        fun drainMain() {
            mainDispatcher.scheduler.runCurrent()
        }
    }
}

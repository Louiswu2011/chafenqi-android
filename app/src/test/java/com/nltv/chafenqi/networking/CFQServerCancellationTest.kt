package com.nltv.chafenqi.networking

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CFQServerCancellationTest {
    private lateinit var originalClient: HttpClient

    @Before
    fun saveClient() {
        originalClient = CFQServer.client
    }

    @After
    fun restoreClient() {
        CFQServer.client = originalClient
    }

    @Test
    fun `cancelling a running api call does not return a default value`() = runTest {
        val requestStarted = CompletableDeferred<Unit>()
        CFQServer.client = HttpClient(MockEngine {
            requestStarted.complete(Unit)
            awaitCancellation()
        })

        var continuedAfterCall = false
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            CFQServer.apiMaimai("info", "t")
            continuedAfterCall = true
        }
        requestStarted.await()
        job.cancel()
        job.join()

        assertTrue(job.isCancelled)
        assertFalse("cancelled call must not continue with a default value", continuedAfterCall)
    }

    @Test
    fun `ordinary network failure still returns the default value`() = runTest {
        CFQServer.client = HttpClient(MockEngine { throw java.io.IOException("boom") })
        assertEquals("", CFQServer.apiMaimai("info", "t"))
    }
}

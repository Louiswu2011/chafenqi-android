package com.nltv.chafenqi.view.module

import androidx.lifecycle.viewModelScope
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.callContext
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.prepareGet
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.InternalAPI
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class AppUpdaterViewModelTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `concurrent confirmations share one download and installation`() = runTest {
        val first = ByteArray(DEFAULT_BUFFER_SIZE) { 42 }
        val second = ByteArray(DEFAULT_BUFFER_SIZE) { 77 }
        val release = CompletableDeferred<Unit>()
        val response = ByteChannel(autoFlush = true)
        var requests = 0
        val installed = mutableListOf<File>()

        val nextResponse = {
            requests++
            Response(response, length = (first.size + second.size).toString())
        }
        withClient(nextResponse) { client, dispatcher ->
            val cache = temp.newFolder()
            val model = AppUpdaterViewModel()
            val producer = backgroundScope.launch {
                response.writeFully(first)
                release.await()
                response.writeFully(second)
                response.flushAndClose()
            }

            model.startUpdate(cache, dispatcher, { client.prepareGet(APK_URL) }, installed::add)
            testScheduler.runCurrent()
            assertEquals(AppDownloadState.Downloading(0.5f), model.downloadState.first())
            assertTrue(cache.listFiles().orEmpty().single().extension == "part")
            model.startUpdate(cache, dispatcher, { client.prepareGet(APK_URL) }, installed::add)
            testScheduler.runCurrent()
            assertEquals(1, requests)
            assertTrue(installed.isEmpty())

            release.complete(Unit)
            producer.join()
            testScheduler.runCurrent()
            val apk = installed.single()
            assertEquals("apk", apk.extension)
            assertArrayEquals(first + second, apk.readBytes())
            assertEquals(listOf(apk), cache.listFiles().orEmpty().toList())
            assertEquals(AppDownloadState.Idle, model.downloadState.value)
        }
    }

    @Test
    fun `failed and incomplete responses leave no APK for the installer`() = runTest {
        val payload = byteArrayOf(1, 2, 3)
        val responses = ArrayDeque(listOf(
            Response(ByteReadChannel(payload), HttpStatusCode.InternalServerError, "3"),
            Response(ByteReadChannel(payload), HttpStatusCode.PartialContent, "3"),
            Response(ByteReadChannel(payload), length = "4"),
            Response(ByteReadChannel(payload), length = "2"),
            Response(ByteReadChannel(payload), length = "invalid"),
            Response(ByteReadChannel(ByteArray(0)))
        ))
        withClient({ responses.removeFirst() }) { client, dispatcher ->
            val cache = temp.newFolder()
            val model = AppUpdaterViewModel()
            repeat(responses.size) {
                model.startUpdate(cache, dispatcher, { client.prepareGet(APK_URL) }) {
                    throw AssertionError("Installer opened for an invalid response")
                }
                testScheduler.runCurrent()
                val failure = model.downloadState.value as AppDownloadState.Failed
                assertTrue(failure.error.toString(), failure.error is IOException)
                assertTrue(cache.listFiles().orEmpty().isEmpty())
            }
        }
    }

    @Test
    fun `clearing the owner deletes a partial APK and a subsequent download can install`() = runTest {
        val stalled = ByteChannel(autoFlush = true)
        val payload = byteArrayOf(27, 28, 29)
        val responses = ArrayDeque(listOf(
            Response(stalled),
            Response(ByteReadChannel(payload))
        ))
        withClient({ responses.removeFirst() }) { client, dispatcher ->
            val cache = temp.newFolder()
            val model = AppUpdaterViewModel()
            val installed = mutableListOf<File>()

            model.startUpdate(cache, dispatcher, { client.prepareGet(APK_URL) }, installed::add)
            stalled.writeFully(byteArrayOf(65, 66))
            testScheduler.runCurrent()
            assertEquals(AppDownloadState.Downloading(null), model.downloadState.value)
            assertTrue(cache.listFiles().orEmpty().single().extension == "part")

            model.viewModelScope.cancel()
            testScheduler.runCurrent()
            assertEquals(AppDownloadState.Idle, model.downloadState.value)
            assertTrue(cache.listFiles().orEmpty().isEmpty())
            assertTrue(installed.isEmpty())

            val replacement = AppUpdaterViewModel()
            replacement.startUpdate(cache, dispatcher, { client.prepareGet(APK_URL) }, installed::add)
            testScheduler.runCurrent()
            assertArrayEquals(payload, installed.single().readBytes())
        }
    }

    @Test
    fun `installer failure also cleans the published file`() = runTest {
        withClient({ Response(ByteReadChannel(byteArrayOf(1)), length = "1") }) { client, dispatcher ->
            val cache = temp.newFolder()
            val model = AppUpdaterViewModel()
            val installerError = IllegalStateException("No installer")
            model.startUpdate(cache, dispatcher, { client.prepareGet(APK_URL) }) {
                assertTrue(it.exists())
                throw installerError
            }
            testScheduler.runCurrent()
            assertEquals(AppDownloadState.Failed(installerError), model.downloadState.value)
            assertTrue(cache.listFiles().orEmpty().isEmpty())
        }
    }

    private suspend fun TestScope.withClient(
        response: () -> Response,
        test: suspend (HttpClient, CoroutineDispatcher) -> Unit
    ) {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val factory = object : HttpClientEngineFactory<HttpClientEngineConfig> {
            override fun create(block: HttpClientEngineConfig.() -> Unit): HttpClientEngine =
                object : HttpClientEngineBase("In-memory APK responses") {
                    override val config = HttpClientEngineConfig().apply(block)
                    override val dispatcher = testDispatcher

                    @OptIn(InternalAPI::class)
                    override suspend fun execute(data: HttpRequestData): HttpResponseData {
                        val result = response()
                        val headers = result.length?.let { headersOf(HttpHeaders.ContentLength, it) }
                            ?: Headers.Empty
                        return HttpResponseData(
                            result.status,
                            GMTDate(),
                            headers,
                            HttpProtocolVersion.HTTP_1_1,
                            result.body,
                            callContext()
                        )
                    }
                }
        }
        try {
            HttpClient(factory).use { test(it, testDispatcher) }
        } finally {
            Dispatchers.resetMain()
        }
    }

    private data class Response(
        val body: ByteReadChannel,
        val status: HttpStatusCode = HttpStatusCode.OK,
        val length: String? = null
    )

    private companion object {
        const val APK_URL = "https://test.invalid/apk"
    }
}

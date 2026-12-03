package com.nltv.chafenqi.view.songlist.comment

import androidx.lifecycle.viewModelScope
import com.nltv.chafenqi.data.Comment
import com.nltv.chafenqi.storage.user.CFQUser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CommentPageViewModelTest {
    @Test
    fun switchingSongsPublishesDistinctStatesWhileBothReadsArePending() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val first = CompletableDeferred<List<Comment>>()
        val second = CompletableDeferred<List<Comment>>()
        val model = createModel { _, _, musicId ->
            if (musicId == 1) first.await() else second.await()
        }
        val states = mutableListOf<CommentPageUiState>()
        val collector = backgroundScope.launch { model.uiState.toList(states) }
        try {
            runCurrent()
            model.update(0, 1)
            runCurrent()
            model.update(0, 2)
            runCurrent()

            assertEquals(listOf(false, true, true), states.map { it.loading })
            assertTrue(states.all { it.comments.isEmpty() })
            assertFalse(model.isShowing(states[0], 0, 1))
            assertTrue(model.isShowing(states[1], 0, 1))
            assertFalse(model.isShowing(states[1], 0, 2))
            assertTrue(model.isShowing(states[2], 0, 2))

            first.complete(listOf(Comment(id = 1)))
            runCurrent()
            assertEquals(3, states.size)

            second.complete(listOf(Comment(id = 2)))
            runCurrent()
            assertEquals(listOf(2), states.last().comments.map { it.id })
            assertFalse(states.last().loading)
        } finally {
            collector.cancel()
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun concurrentReadsShareTheSameRequest() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val response = CompletableDeferred<List<Comment>>()
        var readCount = 0
        val model = createModel { _, _, _ ->
            readCount++
            response.await()
        }
        try {
            model.update(0, 1)
            model.update(0, 1)
            runCurrent()

            assertEquals(1, readCount)
            assertTrue(model.uiState.value.loading)
            response.complete(listOf(Comment(id = 1, timestamp = 10), Comment(id = 2, timestamp = 20)))
            runCurrent()

            assertEquals(listOf(2, 1), model.uiState.value.comments.map { it.id })
            assertFalse(model.uiState.value.loading)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun aPostRefreshWinsOverTheOldReadAndFailedDeleteDoesNotReload() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val stale = CompletableDeferred<List<Comment>>()
        val fresh = CompletableDeferred<List<Comment>>()
        var readCount = 0
        val model = createModel(post = { _, _, _, _, _ -> true }) { _, _, _ ->
            val reply = if (++readCount == 1) stale else fresh
            withContext(NonCancellable) { reply.await() }
        }
        try {
            model.update(0, 1)
            runCurrent()
            model.submitComment(content = "new")
            runCurrent()
            assertEquals(2, readCount)

            fresh.complete(listOf(Comment(id = 2)))
            runCurrent()
            assertFalse(model.uiState.value.loading)
            stale.complete(listOf(Comment(id = 1)))
            runCurrent()
            assertEquals(listOf(2), model.uiState.value.comments.map { it.id })

            model.deleteComment(2)
            runCurrent()
            assertEquals(2, readCount)
        } finally {
            stale.complete(emptyList())
            fresh.complete(emptyList())
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun switchingSongAndAccountKeepsReadsAndMutationRefreshesWithTheOriginalKey() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val user = CFQUser().apply { token = "account-a" }
        val reads = mutableListOf<Pair<String, Int>>()
        val first = CompletableDeferred<List<Comment>>()
        val post = CompletableDeferred<Boolean>()
        val model = createModel(
            user = user,
            post = { token, game, musicId, _, _ ->
                assertEquals("account-a", token)
                assertEquals("chunithm", game)
                assertEquals(1, musicId)
                post.await()
            },
            delete = { token, game, id -> token == "account-b" && game == "maimai" && id == 2 }
        ) { token, _, musicId ->
            reads += token to musicId
            if (token == "account-a" && musicId == 1) {
                withContext(NonCancellable) { first.await() }
            } else {
                listOf(Comment(id = musicId, content = token))
            }
        }
        try {
            model.update(0, 1)
            runCurrent()
            model.submitComment(content = "old page")
            runCurrent()
            model.update(1, 2)
            runCurrent()
            assertEquals("account-a", model.uiState.value.comments.single().content)

            user.token = "account-b"
            model.update(1, 2)
            runCurrent()
            model.deleteComment(2)
            post.complete(true)
            first.complete(listOf(Comment(id = 1)))
            runCurrent()

            assertEquals(
                listOf("account-a" to 1, "account-a" to 2, "account-b" to 2, "account-b" to 2),
                reads
            )
            assertEquals("account-b", model.uiState.value.comments.single().content)
            assertFalse(model.uiState.value.loading)
        } finally {
            first.complete(emptyList())
            post.complete(false)
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    private fun createModel(
        user: CFQUser = CFQUser(),
        post: suspend (String, String, Int, Int, String) -> Boolean = { _, _, _, _, _ -> false },
        delete: suspend (String, String, Int) -> Boolean = { _, _, _ -> false },
        fetch: suspend (String, String, Int) -> List<Comment>
    ) = CommentPageViewModel.createForTest(user, { _, index -> index }, fetch, post, delete)
}

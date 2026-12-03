package com.nltv.chafenqi.view.songlist.comment

import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nltv.chafenqi.ChafenqiApplication
import com.nltv.chafenqi.data.Comment
import com.nltv.chafenqi.networking.CFQServer
import com.nltv.chafenqi.storage.user.CFQUser
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

internal data class CommentPageUiState(
    val request: CommentRequest? = null,
    val loading: Boolean = false,
    val comments: List<Comment> = emptyList()
)

internal data class CommentRequest(
    val game: String,
    val musicId: Int,
    val token: String,
    val userId: Long
) {
    override fun toString(): String = "CommentRequest(game=$game, musicId=$musicId)"
}

class CommentPageViewModel private constructor(
    val user: CFQUser,
    private val resolveMusicId: (Int, Int) -> Int,
    private val fetchComments: suspend (String, String, Int) -> List<Comment>,
    private val postComment: suspend (String, String, Int, Int, String) -> Boolean,
    private val removeComment: suspend (String, String, Int) -> Boolean
) : ViewModel() {
    constructor() : this(
        CFQUser.getInstance(),
        ::findMusicId,
        CFQServer.Companion::apiFetchComment,
        CFQServer.Companion::apiPostComment,
        CFQServer.Companion::apiDeleteComment
    )

    companion object {
        internal fun createForTest(
            user: CFQUser,
            resolveMusicId: (Int, Int) -> Int,
            fetchComments: suspend (String, String, Int) -> List<Comment>,
            postComment: suspend (String, String, Int, Int, String) -> Boolean,
            removeComment: suspend (String, String, Int) -> Boolean
        ) = CommentPageViewModel(user, resolveMusicId, fetchComments, postComment, removeComment)
    }

    private val _uiState = MutableStateFlow(CommentPageUiState())
    internal val uiState = _uiState.asStateFlow()

    private val activeRequest: CommentRequest?
        get() = _uiState.value.request
    private val reads = mutableMapOf<CommentRequest, Job>()

    var replyComment: Comment? = null
    var showCommentSheet by mutableStateOf(false)

    @MainThread
    fun update(gameType: Int, index: Int) {
        val request = requestFor(gameType, index)
        if (request != activeRequest) {
            _uiState.value = CommentPageUiState(request = request, loading = request != null)
            showCommentSheet = false
            replyComment = null
        }
        if (request != null) load(request)
    }

    @MainThread
    fun submitComment(replyId: Int = -1, content: String) {
        mutate { request ->
            postComment(request.token, request.game, request.musicId, replyId, content)
        }
    }

    @MainThread
    fun deleteComment(commentId: Int) {
        mutate { request ->
            removeComment(request.token, request.game, commentId)
        }
    }

    private fun mutate(action: suspend (CommentRequest) -> Boolean) {
        val request = activeRequest?.takeIf(::isCurrent) ?: return
        viewModelScope.launch {
            if (!action(request)) return@launch
            ensureActive()
            // Invalidate only the read that could predate this change.
            reads.remove(request)?.cancel()
            if (isCurrent(request)) load(request)
        }
    }

    private fun load(request: CommentRequest) {
        if (!isCurrent(request)) return
        _uiState.value = _uiState.value.copy(loading = true)
        if (request in reads) return

        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            var comments: List<Comment>? = null
            try {
                val fetched = fetchComments(request.token, request.game, request.musicId)
                ensureActive()
                comments = fetched.sortedByDescending { it.timestamp }
            } finally {
                if (reads[request] === coroutineContext.job) {
                    reads.remove(request)
                    if (isCurrent(request)) {
                        val state = _uiState.value
                        _uiState.value = state.copy(
                            loading = false,
                            comments = comments ?: state.comments
                        )
                    }
                }
            }
        }
        reads[request] = job
        job.start()
    }

    internal fun isShowing(state: CommentPageUiState, gameType: Int, index: Int): Boolean =
        state.request != null && state.request == requestFor(gameType, index)

    private fun requestFor(gameType: Int, index: Int): CommentRequest? {
        val game = when (gameType) {
            0 -> "chunithm"
            1 -> "maimai"
            else -> return null
        }
        val musicId = resolveMusicId(gameType, index)
        return if (musicId >= 0) CommentRequest(game, musicId, user.token, user.userId) else null
    }

    private fun isCurrent(request: CommentRequest): Boolean =
        activeRequest == request && user.token == request.token && user.userId == request.userId
}

private fun findMusicId(gameType: Int, index: Int): Int = when (gameType) {
    0 -> ChafenqiApplication.getRepository().chunithmMusicList.value.getOrNull(index)?.musicId ?: -1
    1 -> ChafenqiApplication.getRepository().maimaiMusicList.value.getOrNull(index)?.musicId ?: -1
    else -> -1
}

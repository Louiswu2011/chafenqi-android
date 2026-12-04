package com.nltv.chafenqi.updater

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * Serializes VPN/native proxy lifecycle transitions on [workerDispatcher] so main-thread callers
 * never block in native teardown, while gating running state on native readiness and failure exits.
 */
class ProxyLifecycleController<T>(
    private val proxyState: ProxyRunningState,
    private val scope: CoroutineScope,
    private val workerDispatcher: CoroutineDispatcher,
    private val mainDispatcher: CoroutineDispatcher,
    private val hasVpnPermission: () -> Boolean,
    private val establishVpn: () -> T?,
    private val startNative: (T) -> Boolean,
    private val stopNative: (T) -> Unit,
    private val closeVpn: (T) -> Unit,
    private val stopServiceUi: () -> Unit,
) {
    private enum class UiState {
        IDLE,
        ACTIVE,
        STOPPED
    }

    private class ActiveSession<T>(
        val id: Long,
        val pfd: T,
        var acceptingStart: Boolean = true,
    )

    private val stateLock = Any()
    private var nextSessionId = 0L
    private var commandSeq = 0L
    private var latestStartSeq = 0L
    private var latestStopSeq = 0L
    private var uiState = UiState.IDLE
    private var activeSession: ActiveSession<T>? = null
    private var tailJob: Job? = null
    private var destroyed = false

    fun requestStart() {
        enqueue(isStart = true) { seq ->
            val skipStart = synchronized(stateLock) {
                if (destroyed) return@enqueue
                uiState = UiState.ACTIVE
                activeSession != null || latestStopSeq > seq
            }
            if (skipStart) {
                val stoppedLater = synchronized(stateLock) { latestStopSeq > seq && activeSession == null }
                if (stoppedLater) {
                    synchronized(stateLock) {
                        proxyState.onStopped()
                    }
                    dispatchStopServiceUi(seq)
                }
                return@enqueue
            }

            if (!hasVpnPermission()) {
                synchronized(stateLock) {
                    proxyState.onStopped()
                }
                dispatchStopServiceUi(seq)
                return@enqueue
            }

            val pfd = try {
                establishVpn()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }

            if (pfd == null) {
                synchronized(stateLock) {
                    proxyState.onStopped()
                }
                dispatchStopServiceUi(seq)
                return@enqueue
            }

            val sessionId = synchronized(stateLock) {
                if (destroyed || latestStopSeq > seq) {
                    -1L
                } else {
                    val id = ++nextSessionId
                    activeSession = ActiveSession(id = id, pfd = pfd, acceptingStart = true)
                    id
                }
            }

            if (sessionId < 0L) {
                closeVpnSafely(pfd)
                synchronized(stateLock) {
                    proxyState.onStopped()
                }
                dispatchStopServiceUi(seq)
                return@enqueue
            }

            val started = try {
                startNative(pfd)
            } catch (ce: CancellationException) {
                val taken = takeSessionIfMatches(sessionId)
                if (taken != null) {
                    closeVpnSafely(taken.pfd)
                }
                synchronized(stateLock) {
                    proxyState.onStopped()
                }
                throw ce
            } catch (_: Throwable) {
                false
            }

            if (!started) {
                val taken = takeSessionIfMatches(sessionId)
                if (taken != null) {
                    closeVpnSafely(taken.pfd)
                }
                synchronized(stateLock) {
                    proxyState.onStopped()
                }
                dispatchStopServiceUi(seq)
            }
        }
    }

    fun requestStop() {
        enqueueStop(notifyState = { proxyState.onStopped() })
    }

    fun onRevoke() {
        enqueueStop(notifyState = { proxyState.onRevoked() })
    }

    fun onNativeStarted() {
        synchronized(stateLock) {
            val session = activeSession
            if (!destroyed && session != null && session.acceptingStart) {
                proxyState.onStarted()
            }
        }
    }

    fun onNativeExit(reason: String?) {
        if (reason == null) return
        synchronized(stateLock) {
            activeSession?.acceptingStart = false
            proxyState.onNativeExit(reason)
        }
        enqueueStop(notifyState = { proxyState.onNativeExit(reason) })
    }

    fun onDestroyBlocking() {
        val pendingTail: Job?
        val hasActive: Boolean
        synchronized(stateLock) {
            destroyed = true
            activeSession?.acceptingStart = false
            pendingTail = tailJob
            hasActive = activeSession != null
        }

        if ((pendingTail == null || pendingTail.isCompleted) && !hasActive) {
            return
        }

        runBlocking {
            pendingTail?.join()
            val needsCleanup = synchronized(stateLock) { activeSession != null }
            if (needsCleanup) {
                withContext(workerDispatcher + NonCancellable) {
                    cleanupActiveSession(
                        notifyState = { proxyState.onStopped() },
                        seq = null
                    )
                }
            }
        }
    }

    private fun enqueueStop(notifyState: () -> Unit) {
        synchronized(stateLock) {
            activeSession?.acceptingStart = false
        }
        enqueue(isStart = false) { seq ->
            cleanupActiveSession(notifyState = notifyState, seq = seq)
        }
    }

    private fun enqueue(isStart: Boolean, block: suspend (Long) -> Unit): Job {
        synchronized(stateLock) {
            if (destroyed) return CompletableDeferred(Unit)
            val seq = ++commandSeq
            if (isStart) {
                latestStartSeq = seq
            } else {
                latestStopSeq = seq
            }
            val prev = tailJob
            val job = scope.launch(workerDispatcher) {
                prev?.join()
                block(seq)
            }
            tailJob = job
            return job
        }
    }

    private fun cleanupActiveSession(
        notifyState: () -> Unit,
        seq: Long?,
    ) {
        val session = synchronized(stateLock) {
            val current = activeSession
            activeSession = null
            current
        }

        if (session != null) {
            try {
                stopNative(session.pfd)
            } catch (ce: CancellationException) {
                closeVpnSafely(session.pfd)
                synchronized(stateLock) {
                    notifyState()
                }
                throw ce
            } catch (_: Throwable) {
                // Always release the TUN descriptor even if native stop threw.
            }
            closeVpnSafely(session.pfd)
        }

        synchronized(stateLock) {
            notifyState()
        }

        if (seq != null) {
            dispatchStopServiceUi(seq)
        }
    }

    private fun dispatchStopServiceUi(seq: Long) {
        val shouldDispatch = synchronized(stateLock) {
            if (!destroyed && uiState != UiState.STOPPED && latestStartSeq <= seq) {
                uiState = UiState.STOPPED
                true
            } else {
                false
            }
        }
        if (shouldDispatch) {
            scope.launch(mainDispatcher) {
                val stillValid = synchronized(stateLock) {
                    !destroyed && latestStartSeq <= seq
                }
                if (stillValid) {
                    stopServiceUi()
                }
            }
        }
    }

    private fun takeSessionIfMatches(sessionId: Long): ActiveSession<T>? = synchronized(stateLock) {
        val current = activeSession
        if (current != null && current.id == sessionId) {
            activeSession = null
            current
        } else {
            null
        }
    }

    private fun closeVpnSafely(pfd: T) {
        try {
            closeVpn(pfd)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // Best-effort TUN descriptor close.
        }
    }
}

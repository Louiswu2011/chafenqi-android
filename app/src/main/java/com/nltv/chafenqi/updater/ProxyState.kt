package com.nltv.chafenqi.updater

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-memory running state of the VPN proxy. The VPN service, the app UI and the tile live in the
 * same process, so memory is the source of truth. [onChange] fires only when the value changes.
 */
class ProxyRunningState(@Volatile var onChange: (Boolean) -> Unit = {}) {
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    fun onStarted() = set(true)
    fun onStopped() = set(false)
    fun onRevoked() = set(false)
    @Suppress("UNUSED_PARAMETER")
    fun onNativeExit(reason: String?) = set(false)

    private fun set(value: Boolean) {
        val changed = synchronized(this) {
            if (_running.value == value) false else { _running.value = value; true }
        }
        if (changed) onChange(value)
    }
}

object ProxyState {
    val instance = ProxyRunningState()
}

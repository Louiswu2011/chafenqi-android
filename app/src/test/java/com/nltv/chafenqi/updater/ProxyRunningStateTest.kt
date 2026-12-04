package com.nltv.chafenqi.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyRunningStateTest {
    private fun make(calls: MutableList<Boolean> = mutableListOf()) =
        ProxyRunningState { calls.add(it) } to calls

    @Test
    fun initiallyFalse() {
        assertFalse(make().first.running.value)
    }

    @Test
    fun startedThenStopped() {
        val (s, calls) = make()
        s.onStarted()
        assertTrue(s.running.value)
        s.onStopped()
        assertFalse(s.running.value)
        assertEquals(listOf(true, false), calls)
    }

    @Test
    fun revokedAndNativeExitStop() {
        val (s, _) = make()
        s.onStarted(); s.onRevoked()
        assertFalse(s.running.value)
        s.onStarted(); s.onNativeExit("boom")
        assertFalse(s.running.value)
    }

    @Test
    fun repeatedEventsDoNotRepeatCallback() {
        val (s, calls) = make()
        s.onStopped()
        s.onStarted(); s.onStarted()
        s.onStopped(); s.onRevoked(); s.onNativeExit(null)
        assertEquals(listOf(true, false), calls)
    }
}

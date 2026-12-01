package com.nltv.chafenqi.view.songlist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ByteRangeTest {
    private val total = 1000L

    @Test
    fun openEnded() = assertEquals(ByteRange(100, 999), ByteRangeParser.parse("bytes=100-", total))

    @Test
    fun bounded() = assertEquals(ByteRange(0, 99), ByteRangeParser.parse("bytes=0-99", total))

    @Test
    fun endClampedToTotal() = assertEquals(ByteRange(900, 999), ByteRangeParser.parse("bytes=900-5000", total))

    @Test
    fun suffix() = assertEquals(ByteRange(900, 999), ByteRangeParser.parse("bytes=-100", total))

    @Test
    fun suffixLargerThanFile() = assertEquals(ByteRange(0, 999), ByteRangeParser.parse("bytes=-5000", total))

    @Test
    fun startOutOfBounds() = assertEquals(ByteRangeParser.Unsatisfiable, ByteRangeParser.parse("bytes=1000-", total))

    @Test
    fun invalidIgnored() {
        assertNull(ByteRangeParser.parse("garbage", total))
        assertNull(ByteRangeParser.parse("bytes=a-b", total))
        assertNull(ByteRangeParser.parse("bytes=50-10", total))
        assertNull(ByteRangeParser.parse("bytes=-", total))
        assertNull(ByteRangeParser.parse("bytes=0-1,5-6", total))
        assertNull(ByteRangeParser.parse("bytes=-0", total))
    }

    @Test
    fun contentRangeHeader() = assertEquals("bytes 0-99/1000", ByteRange(0, 99).contentRange(total))
}

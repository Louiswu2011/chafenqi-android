package com.nltv.chafenqi.updater

import com.nltv.chafenqi.view.updater.ALTERNATIVE_PORTAL_ADDRESS
import com.nltv.chafenqi.view.updater.PORTAL_ADDRESS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UploadLinkTest {
    @Test
    fun chunithmPath() {
        assertEquals("${PORTAL_ADDRESS}upload/chunithm?jwt=abc", buildUploadLink(PORTAL_ADDRESS, 0, "abc"))
    }

    @Test
    fun maimaiPath() {
        assertEquals("${PORTAL_ADDRESS}upload/maimai?jwt=abc", buildUploadLink(PORTAL_ADDRESS, 1, "abc"))
    }

    @Test
    fun alternativePortal() {
        assertEquals(
            "${ALTERNATIVE_PORTAL_ADDRESS}upload/maimai?jwt=abc",
            buildUploadLink(ALTERNATIVE_PORTAL_ADDRESS, 1, "abc")
        )
    }

    @Test
    fun portalWithoutTrailingSlash() {
        assertEquals("http://h:1/upload/chunithm?jwt=a", buildUploadLink("http://h:1", 0, "a"))
    }

    @Test
    fun forwarding() {
        assertEquals(
            "${PORTAL_ADDRESS}upload/maimai?jwt=abc&forwarding=1",
            buildUploadLink(PORTAL_ADDRESS, 1, "abc", 1)
        )
        assertEquals(
            "${PORTAL_ADDRESS}upload/maimai?jwt=abc&forwarding=0",
            buildUploadLink(PORTAL_ADDRESS, 1, "abc", 0)
        )
    }

    @Test
    fun tokenIsEncoded() {
        assertEquals("http://h/upload/maimai?jwt=a%2Bb%26c", buildUploadLink("http://h/", 1, "a+b&c"))
    }

    @Test
    fun blankTokenReturnsNull() {
        assertNull(buildUploadLink(PORTAL_ADDRESS, 0, null))
        assertNull(buildUploadLink(PORTAL_ADDRESS, 0, ""))
        assertNull(buildUploadLink(PORTAL_ADDRESS, 0, "  "))
    }
}

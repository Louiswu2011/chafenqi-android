import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class AppVersionOverrideTest {
    @Test
    fun noPropertiesMeansNoOverride() {
        assertNull(parseVersionOverride(null, null))
    }

    @Test
    fun bothPropertiesProduceOverride() {
        val o = parseVersionOverride("1.2.12", "1801")!!
        assertEquals("1.2.12", o.name)
        assertEquals(1801, o.build)
        assertEquals("1.2.12 (1801)", o.displayName)
    }

    @Test
    fun onlyOnePropertyFails() {
        assertThrows(IllegalArgumentException::class.java) { parseVersionOverride("1.2.12", null) }
        assertThrows(IllegalArgumentException::class.java) { parseVersionOverride(null, "1801") }
    }

    @Test
    fun invalidNameFails() {
        for (bad in listOf("1.2", "v1.2.3", "1.2.3-beta", "1.2.3.4", "", " 1.2.3", "1.2.3\n")) {
            assertThrows(bad, IllegalArgumentException::class.java) { parseVersionOverride(bad, "10") }
        }
    }

    @Test
    fun invalidBuildFails() {
        for (bad in listOf("0", "-1", "abc", "", "1.5", "007x", "99999999999")) {
            assertThrows(bad, IllegalArgumentException::class.java) { parseVersionOverride("1.2.3", bad) }
        }
    }
}

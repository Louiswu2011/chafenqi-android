package com.nltv.chafenqi.storage

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class BackupRulesXmlTest {
    private val expectedExcludes = setOf(
        "file" to "datastore/cacheStore.preferences_pb",
        "database" to "chafenqi_songlist.db",
        "database" to "chafenqi_songlist.db-shm",
        "database" to "chafenqi_songlist.db-wal",
    )

    private fun resolveXmlFile(relativeFromApp: String): File {
        val candidates = listOf(
            File(relativeFromApp),
            File("app", relativeFromApp),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $relativeFromApp from ${File(".").absolutePath}")
    }

    private fun parseExcludes(element: Element): Set<Pair<String, String>> {
        val excludes = element.getElementsByTagName("exclude")
        val pairs = mutableSetOf<Pair<String, String>>()
        for (i in 0 until excludes.length) {
            val node = excludes.item(i) as? Element ?: continue
            pairs += node.getAttribute("domain") to node.getAttribute("path")
        }
        return pairs
    }

    @Test
    fun `data_extraction_rules excludes sensitive cacheStore and room database in both sections`() {
        val file = resolveXmlFile("src/main/res/xml/data_extraction_rules.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        doc.documentElement.normalize()

        val cloudBackupNodes = doc.getElementsByTagName("cloud-backup")
        assertTrue("Expected <cloud-backup> element", cloudBackupNodes.length == 1)
        val cloudExcludes = parseExcludes(cloudBackupNodes.item(0) as Element)
        assertTrue(
            "cloud-backup missing expected excludes: ${expectedExcludes - cloudExcludes}",
            cloudExcludes.containsAll(expectedExcludes),
        )

        val deviceTransferNodes = doc.getElementsByTagName("device-transfer")
        assertTrue("Expected <device-transfer> element", deviceTransferNodes.length == 1)
        val transferExcludes = parseExcludes(deviceTransferNodes.item(0) as Element)
        assertTrue(
            "device-transfer missing expected excludes: ${expectedExcludes - transferExcludes}",
            transferExcludes.containsAll(expectedExcludes),
        )
    }

    @Test
    fun `backup_rules excludes sensitive cacheStore and room database`() {
        val file = resolveXmlFile("src/main/res/xml/backup_rules.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        doc.documentElement.normalize()

        val fullBackupNodes = doc.getElementsByTagName("full-backup-content")
        assertTrue("Expected <full-backup-content> element", fullBackupNodes.length == 1)
        val excludes = parseExcludes(fullBackupNodes.item(0) as Element)
        assertTrue(
            "full-backup-content missing expected excludes: ${expectedExcludes - excludes}",
            excludes.containsAll(expectedExcludes),
        )
    }
}

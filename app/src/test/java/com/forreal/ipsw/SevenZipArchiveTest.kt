package com.forreal.ipsw

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SevenZipArchiveTest {

    private fun createArchive(directory: File, payload: ByteArray): File {
        val archive = File(directory, "sample.ipsw")
        ZipOutputStream(archive.outputStream().buffered()).use { output ->
            output.putNextEntry(ZipEntry("Firmware/"))
            output.closeEntry()
            output.putNextEntry(ZipEntry("Firmware/test.dmg"))
            output.write(payload)
            output.closeEntry()
        }
        return archive
    }

    @Test
    fun centralDirectoryListsNestedEntries() {
        val directory = Files.createTempDirectory("ipsw-list-test").toFile()
        try {
            val archive = createArchive(directory, byteArrayOf(1, 2, 3, 4))
            val engine = SevenZip(File(directory, "native").path)

            val entries = engine.zipCentralDirectory(archive)

            assertEquals(2, entries.size)
            assertTrue(entries.any { it.path == "Firmware" && it.isDir })
            assertTrue(entries.any { it.path == "Firmware/test.dmg" && !it.isDir && it.size == 4L })
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun archivePathGuardRejectsTraversalAndAbsolutePaths() {
        val engine = SevenZip("/unused/native")

        assertFalse(engine.isSafeEntry("../outside.txt"))
        assertFalse(engine.isSafeEntry("Firmware/../../outside.txt"))
        assertFalse(engine.isSafeEntry("/absolute/path"))
        assertFalse(engine.isSafeEntry("C:\\outside.txt"))
        assertTrue(engine.isSafeEntry("Firmware/BuildManifest.plist"))
    }

    @Test
    fun bestEffortExtractionRecoversFullPayloadAndReportsCrcMismatch() {
        val directory = Files.createTempDirectory("ipsw-crc-test").toFile()
        try {
            val payload = ByteArray(96 * 1024) { index -> ((index * 31) % 251).toByte() }
            val archive = createArchive(directory, payload)
            val damagedDirectory = archive.readBytes()
            val centralOffset = damagedDirectory.indices.firstOrNull { index ->
                index + 4 <= damagedDirectory.size &&
                    damagedDirectory[index] == 0x50.toByte() &&
                    damagedDirectory[index + 1] == 0x4b.toByte() &&
                    damagedDirectory[index + 2] == 0x01.toByte() &&
                    damagedDirectory[index + 3] == 0x02.toByte()
            }
            assertNotNull("ZIP central-directory record should exist", centralOffset)

            val crcOffset = centralOffset!! + 16
            damagedDirectory[crcOffset] = (damagedDirectory[crcOffset].toInt() xor 0x01).toByte()
            archive.writeBytes(damagedDirectory)

            val destination = File(directory, "recovered").apply { mkdirs() }
            val engine = SevenZip(File(directory, "native").path)

            val recovered = engine.extractZipBestEffort(
                archive = archive,
                entry = "Firmware/test.dmg",
                dest = destination,
                keepPaths = false
            )

            assertTrue("Complete payload should be recoverable from the ZIP entry", recovered)
            assertArrayEquals(payload, File(destination, "test.dmg").readBytes())
            assertTrue(
                "Recovered content must never be reported as CRC-verified",
                engine.lastWarning?.contains("CRC", ignoreCase = true) == true
            )
        } finally {
            directory.deleteRecursively()
        }
    }
}

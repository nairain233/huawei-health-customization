package love.nairain.huawei.watchface

import java.io.File
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WatchFaceExportTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun exportedFilenamePreservesNameAndOriginalIdentityForReimport() {
        val identity = checkNotNull(ExportedFaceIdentity.fromTask("2185558133_2.1.3"))
        val name = ExportedFaceIdentity.filename("白境全能时屏", 1, identity, "1234abcd")
        assertTrue(name.startsWith("白境全能时屏--"))
        assertEquals(identity, ExportedFaceIdentity.fromFilename(name))
        assertEquals(identity, ExportedFaceIdentity.fromFilename(name.removeSuffix(".hwt") + " (1).hwt"))
        assertEquals(identity, ExportedFaceIdentity.fromFilename("watchface-install-2185558133-2.1.3-1234abcd.hwt"))
        assertNull(ExportedFaceIdentity.fromFilename("watchface-trial-2a82ae9e.hwt"))
        assertNull(ExportedFaceIdentity.fromTask("../2185558133_2.1.3"))
    }

    @Test fun filenamesRemoveReservedCharactersAndLimitNamesWithoutSplittingUnicode() {
        val identity = ExportedFaceIdentity("2185558133", "2.1.3")
        val filename = ExportedFaceIdentity.filename("名称/带:*?特殊字符" + "😀".repeat(70), 2, identity, "1234abcd")
        assertFalse(filename.any { it in "/\\:*?\"<>|" })
        assertEquals(identity, ExportedFaceIdentity.fromFilename(filename))
        assertFalse(filename.contains('\uFFFD'))
    }

    @Test fun bothHostInstallationKindsRequireCompletedDownloads() {
        for (kind in listOf(1, 2)) {
            assertTrue(WatchFaceExportPolicy.accepts(kind, 1))
            for (status in listOf(-100, -15, -12, -11, -10, -6, 0, 3, 4, 5, 6, 7)) {
                assertFalse("kind=$kind, status=$status", WatchFaceExportPolicy.accepts(kind, status))
            }
        }
        for (kind in listOf(-1, 0, 3, Int.MAX_VALUE)) assertFalse(WatchFaceExportPolicy.accepts(kind, 1))
    }

    @Test fun emptyFailedAndEncryptedHostResultsAreNotHwtCandidates() {
        listOf(null, byteArrayOf(), byteArrayOf(0x50, 0x4b), "cipherV2".toByteArray(), byteArrayOf(0x50, 0x4b, 5, 6))
            .forEach { assertFalse(WatchFaceExportPolicy.isZip(it)) }
    }

    @Test fun completedHostPackageSurvivesSourceDeletionWithoutRepacking() {
        val bytes = ByteArrayOutputStream().also { stream ->
            ZipOutputStream(stream).use { zip ->
                zip.putNextEntry(ZipEntry("description.xml"))
                zip.write("<x><version>2.0</version><screen>HWHD09</screen><title>Original face</title><title-cn>原始表盘</title-cn></x>".toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry(HwtArchive.PAYLOAD))
                zip.write(byteArrayOf(7, 8, 9))
                zip.closeEntry()
            }
        }.toByteArray()
        assertTrue(WatchFaceExportPolicy.isZip(bytes))
        val source = temporary.newFile("download.tmp").apply { writeBytes(bytes) }
        val snapshot = temporary.newFile("export.hwt")
        source.inputStream().use { HwtArchive.copy(it, snapshot) }
        assertTrue(source.delete())
        assertEquals("HWHD09", HwtArchive.extract(snapshot, File(temporary.root, "verified")).screen)
        assertEquals("原始表盘", HwtArchive.extract(snapshot, File(temporary.root, "named")).title)
        assertArrayEquals(bytes, snapshot.readBytes())
    }

    @Test fun zipHeaderAloneDoesNotPassFullHwtValidation() {
        val file = temporary.newFile().apply { writeBytes(byteArrayOf(0x50, 0x4b, 3, 4)) }
        assertTrue(WatchFaceExportPolicy.isZip(file.readBytes()))
        assertThrows(java.util.zip.ZipException::class.java) {
            HwtArchive.extract(file, File(temporary.root, "invalid"))
        }
    }
}

package love.nairain.huawei.watchface

import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 用户提供的真实导出文件仅从外部路径读取，不把表盘内容加入仓库。 */
class ExportedHwtSampleTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun reportedSampleCanBeValidatedAndExtractedWithoutChangingPayload() {
        val path = System.getProperty("scan.hwt").orEmpty()
        assumeTrue("No external HWT sample supplied", path.isNotBlank())
        val source = File(path)
        val before = LocalSignatureEvidence.digest(source.readBytes())
        val directory = File(temporary.root, "extracted")
        val description = HwtArchive.extract(source, directory)
        assertEquals("HWHD09", description.screen)
        assertEquals("2.1.2", description.version)
        ZipFile(source).use { archive ->
            val expected = archive.getInputStream(archive.getEntry(HwtArchive.PAYLOAD)).use { it.readBytes() }
            val payload = File(directory, HwtArchive.PAYLOAD)
            assertArrayEquals(expected, payload.readBytes())
            ZipFile(payload).use { assertNotNull(it.getEntry("watchface.bin")) }
        }
        assertEquals(before, LocalSignatureEvidence.digest(source.readBytes()))
    }
}

package love.nairain.huawei.hook.util

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class BoundedDiagnosticLogTest {
    @Test fun retainsRecentRecordsAcrossInstancesAndBoundsStorage() {
        val directory = Files.createTempDirectory("face-diagnostics").toFile()
        try {
            val file = File(directory, "log")
            val journal = BoundedDiagnosticLog(file, 1024)
            repeat(200) { journal.append("event-$it " + "x".repeat(100)) }
            BoundedDiagnosticLog(file, 1024).append("new-process\nready")
            assertTrue(file.readText().endsWith("new-process ready\n"))
            assertTrue(directory.listFiles()!!.all { it.length() <= 1024 })
            assertEquals(2, directory.listFiles()!!.size)
            assertFalse(File(directory, "log.1").readText().contains("event-0 "))
        } finally { directory.deleteRecursively() }
    }
}

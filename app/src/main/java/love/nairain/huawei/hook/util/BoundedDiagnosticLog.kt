package love.nairain.huawei.hook.util

import java.io.File

/** Two bounded, private files retain diagnostics when the framework log sink is unavailable. */
internal class BoundedDiagnosticLog(private val file: File, private val limit: Long = 64 * 1024) {
    @Synchronized fun append(message: String) {
        file.parentFile?.let { check(it.isDirectory || it.mkdirs()) }
        val line = message.replace('\n', ' ').replace('\r', ' ').take(512) + "\n"
        val bytes = line.toByteArray(Charsets.UTF_8)
        require(bytes.size <= limit)
        if (file.length() + bytes.size > limit) {
            val previous = File(file.path + ".1")
            check(!previous.exists() || previous.delete())
            check(file.renameTo(previous))
        }
        file.appendBytes(bytes)
    }
}

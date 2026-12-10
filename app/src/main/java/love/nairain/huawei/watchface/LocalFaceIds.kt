package love.nairain.huawei.watchface

import java.io.File

/** 本地表盘使用新的 9 位 ID；磁盘保留记录，防止重启后复用迟到回调的身份。 */
internal class LocalFaceIds(private val directory: File) {
    @Synchronized fun reserve(existing: Set<String>, next: () -> Int = { java.security.SecureRandom().nextInt(900_000_000) + 100_000_000 }): String {
        check(directory.isDirectory || directory.mkdirs())
        repeat(128) {
            val value = next().toString()
            require(value.matches(Regex("[1-9][0-9]{8}")))
            if (value !in existing && File(directory, "$value.reserved").createNewFile()) return value
        }
        error("Local identity allocation failed")
    }

    fun legacyIds(): Set<String> = directory.listFiles().orEmpty()
        .filter { it.isFile && it.name.matches(Regex("[1-9][0-9]{8}\\.reserved")) }
        .map { it.name.removeSuffix(".reserved") }.toSet()
}

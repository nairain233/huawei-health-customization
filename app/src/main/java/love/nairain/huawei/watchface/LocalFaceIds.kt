package love.nairain.huawei.watchface

import java.io.File

/** 本地表盘使用新的 9 位 ID；磁盘保留记录，防止重启后复用迟到回调的身份。 */
internal class LocalFaceIds(private val directory: File) {
    @Synchronized fun retainOriginal(id: String): String {
        require(id.matches(Regex("[1-9][0-9]{8,11}")))
        check(directory.isDirectory || directory.mkdirs())
        val marker = File(directory, "$id.reserved")
        check(marker.createNewFile() || marker.isFile)
        return id
    }

    @Synchronized fun reserve(existing: Set<String>, next: () -> Int = { java.security.SecureRandom().nextInt(400_000_000) + 100_000_000 }): String {
        check(directory.isDirectory || directory.mkdirs())
        repeat(128) {
            val value = next().toString()
            // 宿主将 6~9 开头的编号减去 5 亿作为会员表盘身份；本地 ID 必须保持往返不变。
            require(value.matches(Regex("[1-4][0-9]{8}")))
            val memberAlias = (value.toInt() + 500_000_000).toString()
            if (value !in existing && memberAlias !in existing && !File(directory, "$memberAlias.reserved").exists() &&
                File(directory, "$value.reserved").createNewFile()) return value
        }
        error("Local identity allocation failed")
    }

    fun legacyIds(): Set<String> = directory.listFiles().orEmpty()
        .filter { it.isFile && it.name.matches(Regex("[1-9][0-9]{8,11}\\.reserved")) }
        .map { it.name.removeSuffix(".reserved") }.toSet()
}

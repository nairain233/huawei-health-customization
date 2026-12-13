package love.nairain.huawei.watchface

/** 版本仍来自宿主；防止新任务复用迟到回调的身份。 */
internal object LocalInstallIdentity {
    const val ID = "000000001"

    fun version(current: String?, retired: Set<String>, original: String? = null, next: () -> String): String {
        if (original != null) {
            require(original.matches(Regex("[0-9]+(?:\\.[0-9]+){1,3}")))
            check(original !in retired) { "Restart required before reusing original installation identity" }
            return original
        }
        repeat(128) {
            val value = next()
            require(value.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+")))
            if (value != current && value !in retired) return value
        }
        error("Native version allocation failed")
    }
}

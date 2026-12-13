package love.nairain.huawei.watchface

/** Carries the host download identity in the filename while preserving every HWT byte. */
internal data class ExportedFaceIdentity(val id: String, val version: String) {
    companion object {
        private const val ID = "[1-9][0-9]{8,11}"
        private const val VERSION = "[0-9]+(?:\\.[0-9]+){1,3}"
        private val task = Regex("^($ID)_($VERSION)$")
        private val file = Regex("^(?:.+--)?watchface-(?:trial|install)-($ID)-($VERSION)-[a-f0-9]{8}(?: \\([0-9]+\\))?\\.hwt$")

        fun filename(title: String, installationType: Int, identity: ExportedFaceIdentity?, suffix: String): String {
            require(installationType in 1..2 && suffix.matches(Regex("[a-f0-9]{8}")))
            val cleaned = title.replace(Regex("[\\x00-\\x1f\\x7f\\\\/:*?\"<>|]"), "_").trim(' ', '.')
            val points = cleaned.codePoints().limit(60).toArray()
            val name = String(points, 0, points.size).ifBlank { "watchface" }
            val kind = if (installationType == 1) "trial" else "install"
            val original = identity?.let { "-${it.id}-${it.version}" }.orEmpty()
            return "$name--watchface-$kind$original-$suffix.hwt"
        }

        fun fromTask(value: String?): ExportedFaceIdentity? = value?.let(task::matchEntire)?.let {
            ExportedFaceIdentity(it.groupValues[1], it.groupValues[2])
        }

        fun fromFilename(value: String): ExportedFaceIdentity? = file.matchEntire(value)?.let {
            ExportedFaceIdentity(it.groupValues[1], it.groupValues[2])
        }
    }
}

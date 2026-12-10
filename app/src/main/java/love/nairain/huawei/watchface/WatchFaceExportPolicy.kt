package love.nairain.huawei.watchface

/** 来自 17.0.11.300 的 InstallWatchFaceBean 赋值与 PullResult 状态常量。 */
internal object WatchFaceExportPolicy {
    fun accepts(installationType: Int, status: Int): Boolean =
        installationType in 1..2 && status == 1

    fun isZip(bytes: ByteArray?): Boolean = bytes != null && bytes.size >= 4 &&
        bytes[0] == 0x50.toByte() && bytes[1] == 0x4b.toByte() &&
        bytes[2] == 3.toByte() && bytes[3] == 4.toByte()
}

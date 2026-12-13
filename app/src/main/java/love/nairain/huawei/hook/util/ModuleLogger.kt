package love.nairain.huawei.hook.util

import android.util.Log
import android.content.Context
import io.github.libxposed.api.XposedInterface
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * 统一诊断日志入口，不记录签名正文、账号或设备标识。
 */
class ModuleLogger(
    private val framework: XposedInterface,
) {
    private val tag: String = "HuaweiTrim"
    @Volatile private var journal: BoundedDiagnosticLog? = null
    private val writer by lazy {
        ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(128),
            { task -> Thread(task, "WatchFaceDiagnostics").apply { isDaemon = true } },
            ThreadPoolExecutor.DiscardOldestPolicy())
    }

    internal fun enableWatchFaceDiagnostics(context: Context) {
        journal = BoundedDiagnosticLog(File(context.noBackupFilesDir, "huawei_trim/watchface-diagnostics.log"))
        info("Watch face diagnostics ready: module=${love.nairain.huawei.BuildConfig.VERSION_NAME}, pid=${android.os.Process.myPid()}")
    }

    private fun retain(level: String, message: String) {
        val target = journal ?: return
        val stamp = System.currentTimeMillis()
        writer.execute { runCatching { target.append("$stamp $level $message") } }
    }

    fun info(message: String) {
        retain("I", message)
        framework.log(Log.INFO, tag, message)
    }

    fun warn(message: String) {
        retain("W", message)
        framework.log(Log.WARN, tag, message)
    }

    fun warn(message: String, error: Throwable) {
        retain("W", "$message: ${error.javaClass.simpleName}")
        framework.log(Log.WARN, tag, message, error)
    }
}

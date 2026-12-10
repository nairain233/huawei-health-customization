package love.nairain.huawei.hook.feature

import io.github.libxposed.api.XposedInterface
import love.nairain.huawei.hook.TransactionalHooks
import love.nairain.huawei.hook.util.ModuleLogger
import love.nairain.huawei.watchface.HwtArchive
import java.io.File
import java.util.zip.ZipFile

/** Read-only diagnostics for the verified 17.0.11.300 APK. No trial data is copied or changed. */
internal object TrialWatchFaceDiagnostics {
    fun install(framework: XposedInterface, loader: ClassLoader, logger: ModuleLogger) {
        try {
            val base = "com.huawei.watchface."
            fun resolve(name: String) = Class.forName(base + name, false, loader)
            val js = resolve("mvp.model.webview.JSInterface")
            val bean = resolve("mvp.model.datatype.TryoutBean")
            val pull = resolve("mvp.model.filedownload.PullResult")
            val task = resolve("mvp.model.filedownload.PullTask")
            val start = js.getDeclaredMethod("sendStartTryoutDownload", String::class.java)
            val install = resolve("n3").getDeclaredMethod("installTryoutWatchFace", bean)
            val result = task.getDeclaredMethod("informResult", pull)
            val status = pull.getDeclaredMethod("fetchStatus")
            val code = pull.getDeclaredMethod("fetchResultCode")
            val path = pull.getDeclaredMethod("fetchPathName")
            val type = pull.getDeclaredMethod("getInstallationType")
            val succeeded = pull.getField("PULL_SUCCEEDED").getInt(null)
            val hooks = TransactionalHooks(framework, logger)
            hooks.install("watchface.trial.diagnostics") {
                fun observe(method: java.lang.reflect.Method, id: String, action: (List<Any?>) -> Unit) {
                    hooks.hook(method).setId("watchface.trial.diagnostics:$id")
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                            runCatching { action(chain.args.toList()) }
                            chain.proceed()
                        }
                }
                observe(start, "start") { logger.info("Watch face trial: official download requested") }
                observe(install, "install") { logger.info("Watch face trial: official install requested") }
                observe(result, "download") { args ->
                    val value = args.firstOrNull()
                    if (value != null && (status.invoke(value) == succeeded || code.invoke(value) == succeeded)) {
                        val kind = type.invoke(value)
                        val filename = path.invoke(value) as? String
                        val format = classify(filename)
                        logger.info("Watch face download: installationType=$kind, format=$format")
                    }
                }
                3
            }
        } catch (error: Throwable) {
            logger.warn("Watch face trial diagnostics unavailable: ${error.javaClass.simpleName}")
        }
    }

    private fun classify(path: String?): String {
        if (path.isNullOrBlank()) return "no-path"
        val file = File(path)
        if (!file.isFile) return if (file.isDirectory) "directory" else "unavailable"
        if (file.length() !in 1..HwtArchive.MAX_ARCHIVE) return "size-out-of-range"
        return runCatching {
            ZipFile(file).use { zip ->
                val description = zip.getEntry("description.xml")
                val payload = zip.getEntry(HwtArchive.PAYLOAD)
                if (description != null && !description.isDirectory && payload != null && !payload.isDirectory)
                    "hwt-layout" else "other-zip"
            }
        }.getOrDefault("not-zip")
    }
}

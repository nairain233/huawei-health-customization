package love.nairain.huawei.hook.feature

import io.github.libxposed.api.XposedInterface
import love.nairain.huawei.hook.TransactionalHooks
import love.nairain.huawei.hook.util.ModuleLogger
import java.io.File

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
            val lastLog = java.util.concurrent.atomic.AtomicLong(-1000L)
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
                hooks.hook(result).setId("watchface.trial.diagnostics:download")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                        val value = chain.args.firstOrNull()
                        val progress = runCatching { status.invoke(value) == 0 && code.invoke(value) == 0 }.getOrDefault(false)
                        if (progress) {
                            val now = android.os.SystemClock.elapsedRealtime()
                            val previous = lastLog.get()
                            if (now - previous < 1000L || !lastLog.compareAndSet(previous, now)) {
                                return@intercept chain.proceed()
                            }
                        }
                        fun report(stage: String) {
                            runCatching {
                                if (value != null) {
                                    val state = status.invoke(value)
                                    val resultCode = code.invoke(value)
                                    val kind = type.invoke(value)
                                    val filename = path.invoke(value) as? String
                                    val format = "not-checked"
                                    logger.info("Watch face download: stage=$stage, installationType=$kind, status=$state, resultCode=$resultCode, pathType=${pathType(filename)}, format=$format")
                                }
                            }
                        }
                        report("before")
                        val original = chain.proceed()
                        report("after")
                        original
                    }
                3
            }
        } catch (error: Throwable) {
            logger.warn("Watch face trial diagnostics unavailable: ${error.javaClass.simpleName}")
        }
    }

    // Do not log path names, inspect trial cache contents, or resolve private paths.
    private fun pathType(path: String?): String {
        if (path.isNullOrBlank()) return "empty"
        if (path.startsWith("content:", ignoreCase = true)) return "content-uri"
        if (path.startsWith("file:", ignoreCase = true)) return "file-uri"
        if (path.contains("://")) return "other-uri"
        val file = File(path)
        if (!file.isAbsolute) return "relative"
        return when {
            file.isDirectory -> "absolute-directory"
            file.isFile && file.canRead() -> "absolute-readable-file"
            file.isFile -> "absolute-unreadable-file"
            file.exists() -> "absolute-other"
            else -> "absolute-missing-or-inaccessible"
        }
    }
}

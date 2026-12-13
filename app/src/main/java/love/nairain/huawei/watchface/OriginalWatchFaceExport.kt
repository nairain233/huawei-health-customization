package love.nairain.huawei.watchface

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import android.widget.Toast
import io.github.libxposed.api.XposedInterface
import love.nairain.huawei.R
import love.nairain.huawei.hook.TransactionalHooks
import love.nairain.huawei.hook.util.ModuleLogger
import java.io.File
import java.io.InputStream
import java.lang.ref.WeakReference
import java.lang.reflect.Modifier
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** 导出宿主正常安装/试用流程产出的完整 HWT，不重新调用解密或改动安装结果。 */
internal class OriginalWatchFaceExport private constructor(
    private val app: Context, private val logger: ModuleLogger, private val resources: Resources,
) {
    private data class Destination(val tree: Uri, val expires: Long)
    private data class Source(val destination: Destination, val path: File, val installationType: Int,
        val identity: ExportedFaceIdentity?)
    private val armed = AtomicReference<Destination?>(null)
    private val exporting = AtomicBoolean(false)
    // 当前 APK 的 doUnzip -> o0.a(String) 调用链是同步的。
    private val processing = ThreadLocal<Source>()
    private var pending = WeakReference<Activity>(null)
    private var confirmation = WeakReference<AlertDialog>(null)
    @Volatile private var closed = false
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "WatchFaceExport").apply { isDaemon = true } }
    var onStateChanged: () -> Unit = {}

    fun isChoosing(): Boolean = pending.get() != null || exporting.get()

    fun choose(activity: Activity) {
        if (closed || isChoosing() || activity.isFinishing || activity.isDestroyed) return
        armed.set(null)
        pending = WeakReference(activity)
        var picking = false
        val dialog = AlertDialog.Builder(LocalImportFeedback.themed(activity))
            .setTitle(resources.getString(R.string.wf_export_original))
            .setMessage(resources.getString(R.string.wf_export_confirm))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                try {
                    activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    }, REQUEST)
                    picking = true
                } catch (_: Exception) { notify(R.string.wf_export_error) }
            }.create()
        dialog.setOnDismissListener {
            confirmation.clear()
            if (!picking) pending.clear()
            onStateChanged()
        }
        confirmation = WeakReference(dialog)
        dialog.show()
        onStateChanged()
    }

    fun result(activity: Activity, request: Int, result: Int, intent: Intent?): Boolean {
        if (request != REQUEST || pending.get() !== activity) return false
        pending.clear()
        val uri = intent?.data
        if (!closed && result == Activity.RESULT_OK && uri?.scheme == "content" && DocumentsContract.isTreeUri(uri) &&
            (intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0) {
            armed.set(Destination(uri, SystemClock.elapsedRealtime() + 300_000))
            notify(R.string.wf_export_armed)
        }
        onStateChanged()
        return true
    }

    fun detach(activity: Activity) {
        if (pending.get() === activity) {
            confirmation.get()?.dismiss()
            pending.clear()
        }
    }

    fun close() {
        closed = true
        armed.set(null)
        confirmation.get()?.dismiss()
        pending.clear()
        onStateChanged = {}
        worker.shutdown() // 已排队任务仍负责清理自己的暂存文件。
    }

    private fun notify(id: Int) {
        main.post { if (!closed) Toast.makeText(app, resources.getString(id), Toast.LENGTH_LONG).show() }
    }

    private fun source(path: String?, installationType: Int, status: Int, taskId: String?): Source? {
        val destination = armed.get() ?: return null
        if (closed || !WatchFaceExportPolicy.accepts(installationType, status)) return null
        if (SystemClock.elapsedRealtime() >= destination.expires) {
            armed.compareAndSet(destination, null)
            return null
        }
        require(!path.isNullOrBlank())
        val file = File(path).canonicalFile
        val roots = listOf(app.dataDir) + app.getExternalFilesDirs(null).filterNotNull() + app.externalCacheDirs.filterNotNull()
        require(roots.any { file.toPath().startsWith(it.canonicalFile.toPath()) })
        require(file.isFile && file.canRead() && file.length() in 1..HwtArchive.MAX_ARCHIVE)
        return Source(destination, file, installationType, ExportedFaceIdentity.fromTask(taskId))
    }

    private fun snapshot(source: Source, input: InputStream) {
        if (closed || SystemClock.elapsedRealtime() >= source.destination.expires ||
            !armed.compareAndSet(source.destination, null)) return
        exporting.set(true)
        main.post { onStateChanged() }
        var stage: File? = null
        try {
            // 同步快照避免宿主删除文件或复用内存；SAF 写入和完整校验放到后台。
            val copy = File.createTempFile("watchface-export-", ".hwt", app.cacheDir)
            stage = copy
            HwtArchive.copy(input, copy)
            worker.execute { validateAndWrite(source, copy) }
            stage = null
        } catch (error: Exception) {
            stage?.delete()
            failed(error)
            finished()
        }
    }

    private fun validateAndWrite(source: Source, stage: File) {
        var scratch: File? = null
        var document: Uri? = null
        try {
            if (closed) return
            val root = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "watchface-verify-").toFile()
            scratch = root
            val description = HwtArchive.extract(stage, File(root, "contents"))
            if (closed) return
            val resolver = app.contentResolver
            val tree = source.destination.tree
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val filename = ExportedFaceIdentity.filename(description.title, source.installationType,
                source.identity, UUID.randomUUID().toString().take(8))
            document = checkNotNull(DocumentsContract.createDocument(resolver, parent, "application/octet-stream",
                filename))
            checkNotNull(resolver.openOutputStream(document, "w")).use { output -> stage.inputStream().use { it.copyTo(output) } }
            notify(R.string.wf_export_saved)
            logger.info("Watch face HWT exported: installationType=${source.installationType}")
        } catch (error: Exception) {
            document?.let { runCatching { DocumentsContract.deleteDocument(app.contentResolver, it) } }
            failed(error)
        } finally {
            scratch?.deleteRecursively()
            stage.delete()
            finished()
        }
    }

    private fun failed(error: Exception) {
        logger.warn("Watch face export failed: ${error.javaClass.simpleName}")
        notify(R.string.wf_export_error)
    }

    private fun finished() {
        exporting.set(false)
        main.post { onStateChanged() }
    }

    companion object {
        private const val REQUEST = 0x5847
        fun install(framework: XposedInterface, loader: ClassLoader, app: Context, logger: ModuleLogger,
            resources: Resources): OriginalWatchFaceExport? {
            return try {
                val base = "com.huawei.watchface."
                val task = Class.forName(base + "mvp.model.filedownload.PullTask", false, loader)
                val result = Class.forName(base + "mvp.model.filedownload.PullResult", false, loader)
                val puller = Class.forName(base + "mvp.model.filedownload.FilePuller", false, loader)
                val unzip = puller.getDeclaredMethod("doUnzip", task, result)
                val decoded = Class.forName(base + "o0", false, loader).getDeclaredMethod("a", String::class.java)
                val type = task.getDeclaredMethod("getInstallationType")
                val option = task.getDeclaredMethod("fetchOption")
                val path = result.getDeclaredMethod("fetchPathName")
                val status = result.getDeclaredMethod("fetchStatus")
                val uuid = result.getDeclaredMethod("fetchUuid")
                require(unzip.returnType == Void.TYPE && !Modifier.isStatic(unzip.modifiers))
                require(decoded.returnType == ByteArray::class.java && Modifier.isStatic(decoded.modifiers))
                require(listOf(type, option, status).all { it.returnType == Integer.TYPE && !Modifier.isStatic(it.modifiers) })
                require(path.returnType == String::class.java && !Modifier.isStatic(path.modifiers))
                require(uuid.returnType == String::class.java && !Modifier.isStatic(uuid.modifiers))
                val exporter = OriginalWatchFaceExport(app, logger, resources)
                val hooks = TransactionalHooks(framework, logger)
                val count = hooks.install("watchface.export") {
                    hooks.hook(unzip).setId("watchface.export:processing")
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                            val previous = exporter.processing.get()
                            val source = runCatching {
                                exporter.source(path.invoke(chain.args[1]) as? String,
                                    type.invoke(chain.args[0]) as Int, status.invoke(chain.args[1]) as Int,
                                    uuid.invoke(chain.args[1]) as? String)
                            }.getOrNull()
                            try {
                                exporter.processing.set(source)
                                // 未解包分支会移动原文件，必须在移动前快照。
                                if (source != null) runCatching {
                                    if ((option.invoke(chain.args[0]) as Int and 4) == 0) {
                                        source.path.inputStream().use { exporter.snapshot(source, it) }
                                    }
                                }
                                chain.proceed()
                            } finally {
                                if (previous == null) exporter.processing.remove() else exporter.processing.set(previous)
                            }
                        }
                    hooks.hook(decoded).setId("watchface.export:decoded")
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                            val value = chain.proceed()
                            exporter.processing.get()?.let { source ->
                                runCatching {
                                    val bytes = value as? ByteArray
                                    if (WatchFaceExportPolicy.isZip(bytes) && File(chain.args[0] as String).canonicalFile == source.path) {
                                        bytes!!.inputStream().use { exporter.snapshot(source, it) }
                                    }
                                }
                            }
                            value
                        }
                    2
                }
                if (count == 2) exporter else { exporter.close(); null }
            } catch (error: Throwable) {
                logger.warn("Watch face export unavailable: ${error.javaClass.simpleName}")
                null
            }
        }
    }
}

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
import java.lang.ref.WeakReference
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipFile

/** One-shot, opt-in export of an unchanged original HWT. Never invoke host decryption or import. */
internal class OriginalWatchFaceExport private constructor(
    private val app: Context, private val logger: ModuleLogger, private val resources: Resources,
) {
    private data class Destination(val tree: Uri, val expires: Long, val allowRawBackup: Boolean)
    private val armed = AtomicReference<Destination?>(null)
    private var pending = WeakReference<Activity>(null)
    private var allowRawBackup = false
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "OriginalWatchFaceExport").apply { isDaemon = true } }

    fun isChoosing(): Boolean = pending.get() != null

    fun choose(activity: Activity) {
        if (isChoosing() || activity.isFinishing || activity.isDestroyed) return
        AlertDialog.Builder(LocalImportFeedback.themed(activity))
            .setTitle(resources.getString(R.string.wf_export_original))
            .setMessage(resources.getString(R.string.wf_export_confirm))
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(resources.getString(R.string.wf_export_raw_option)) { _, _ -> pickFolder(activity, true) }
            .setPositiveButton(android.R.string.ok) { _, _ -> pickFolder(activity, false) }
            .show()
    }

    private fun pickFolder(activity: Activity, rawBackup: Boolean) {
        if (isChoosing() || activity.isFinishing || activity.isDestroyed) return
        armed.set(null)
        allowRawBackup = rawBackup
        pending = WeakReference(activity)
        try {
            activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }, REQUEST)
        } catch (_: Exception) { pending.clear(); notify(R.string.wf_export_error) }
    }

    fun result(activity: Activity, request: Int, result: Int, intent: Intent?): Boolean {
        if (request != REQUEST || pending.get() !== activity) return false
        pending.clear()
        val uri = intent?.data
        if (result == Activity.RESULT_OK && uri?.scheme == "content" && DocumentsContract.isTreeUri(uri) &&
            ((intent?.flags ?: 0) and Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0) {
            armed.set(Destination(uri, SystemClock.elapsedRealtime() + 300_000, allowRawBackup))
            notify(R.string.wf_export_armed)
        }
        return true
    }

    fun detach(activity: Activity) { if (pending.get() === activity) pending.clear() }
    fun close() { pending.clear(); armed.set(null) }

    private fun notify(id: Int, reason: String? = null) {
        main.post {
            val message = resources.getString(id) + (reason?.let { " ($it)" } ?: "")
            Toast.makeText(app, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun snapshot(path: String?, expected: String?) {
        val destination = armed.get() ?: return
        if (SystemClock.elapsedRealtime() > destination.expires) { armed.compareAndSet(destination, null); return }
        if (!armed.compareAndSet(destination, null)) return
        var temporary: File? = null
        var reason = "PATH_MISSING"
        try {
            require(!path.isNullOrBlank())
            reason = "DIGEST_FORMAT"
            require(!expected.isNullOrBlank() && expected.matches(Regex("[a-fA-F0-9]{64}")))
            reason = "PATH_INVALID"
            val original = File(path).canonicalFile
            val roots = listOf(app.dataDir) + app.getExternalFilesDirs(null).filterNotNull() + app.externalCacheDirs.filterNotNull()
            require(roots.any { original.toPath().startsWith(it.canonicalFile.toPath()) })
            reason = "FILE_UNAVAILABLE"
            require(original.isFile && original.canRead())
            reason = "FILE_SIZE"
            require(original.length() in 1..HwtArchive.MAX_ARCHIVE)
            reason = "COPY_FAILED"
            val stage = File.createTempFile("original-face-", ".tmp", app.cacheDir)
            temporary = stage
            val digest = MessageDigest.getInstance("SHA-256")
            java.security.DigestInputStream(original.inputStream(), digest).use { HwtArchive.copy(it, stage) }
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            reason = "DIGEST_MISMATCH"
            require(actual.equals(expected, ignoreCase = true))
            var isHwt = true
            try {
                reason = "ZIP_INVALID"
                ZipFile(stage).use { zip ->
                    reason = "DESCRIPTION_INVALID"
                    val desc = zip.getEntry("description.xml")
                    require(desc != null && !desc.isDirectory && desc.size in 1..262144L)
                    reason = "PAYLOAD_INVALID"
                    val payload = zip.getEntry(HwtArchive.PAYLOAD)
                    require(payload != null && !payload.isDirectory && payload.size in 1..HwtArchive.MAX_ARCHIVE)
                }
            } catch (error: Exception) {
                if (!destination.allowRawBackup) throw error
                isHwt = false
                logger.info("Original watch face raw backup: reason=$reason")
            }
            reason = "EXPORT_QUEUE"
            val extension = if (isHwt) "hwt" else "bin"
            worker.execute { validateAndWrite(destination, stage, extension) }
            temporary = null
        } catch (error: Exception) {
            logger.warn("Original watch face export skipped: reason=$reason, error=${error.javaClass.simpleName}")
            notify(R.string.wf_export_skip, reason)
        } finally { temporary?.delete() }
    }

    private fun validateAndWrite(destination: Destination, stage: File, extension: String) {
        if (extension != "hwt") {
            write(destination, stage, extension)
            return
        }
        var scratch: File? = null
        try {
            // Use the same archive checks as local import without changing the original bytes.
            val root = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "watchface-verify-").toFile()
            scratch = root
            HwtArchive.extract(stage, File(root, "contents"))
        } catch (error: Exception) {
            logger.warn("Original watch face import check failed: ${error.javaClass.simpleName}")
            if (!destination.allowRawBackup) {
                stage.delete()
                notify(R.string.wf_export_skip, "IMPORT_VALIDATION_FAILED")
                return
            }
            write(destination, stage, "bin")
            return
        } finally {
            scratch?.deleteRecursively()
        }
        write(destination, stage, "hwt")
    }

    private fun write(destination: Destination, stage: File, extension: String) {
        var document: Uri? = null
        try {
            val resolver = app.contentResolver
            val parent = DocumentsContract.buildDocumentUriUsingTree(destination.tree, DocumentsContract.getTreeDocumentId(destination.tree))
            document = checkNotNull(DocumentsContract.createDocument(resolver, parent, "application/octet-stream",
                "watchface-${UUID.randomUUID().toString().take(8)}.$extension"))
            checkNotNull(resolver.openOutputStream(document, "w")).use { output -> stage.inputStream().use { it.copyTo(output) } }
            notify(if (extension == "hwt") R.string.wf_export_saved else R.string.wf_export_raw_saved)
            logger.info("Original watch face exported without transformation")
        } catch (error: Exception) {
            document?.let { runCatching { DocumentsContract.deleteDocument(app.contentResolver, it) } }
            logger.warn("Original watch face export failed: ${error.javaClass.simpleName}")
            notify(R.string.wf_export_error)
        } finally { stage.delete() }
    }

    companion object {
        private const val REQUEST = 0x5847
        fun install(framework: XposedInterface, loader: ClassLoader, app: Context, logger: ModuleLogger,
            resources: Resources): OriginalWatchFaceExport? {
            return try {
                val prefix = "com.huawei.watchface.mvp.model.filedownload."
                val puller = Class.forName(prefix + "FilePuller", false, loader)
                val task = Class.forName(prefix + "PullTask", false, loader)
                val result = Class.forName(prefix + "PullResult", false, loader)
                val hash = puller.getDeclaredMethod("hashCodeCheck", task, result)
                require(hash.returnType == java.lang.Boolean.TYPE)
                val type = task.getDeclaredMethod("getInstallationType")
                val digest = task.getDeclaredMethod("fetchDigest")
                val path = result.getDeclaredMethod("fetchPathName")
                val exporter = OriginalWatchFaceExport(app, logger, resources)
                val hooks = TransactionalHooks(framework, logger)
                val count = hooks.install("watchface.original.export") {
                    hooks.hook(hash).setId("watchface.original.export:verified")
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                            val verified = chain.proceed()
                            if (verified == true && exporter.armed.get() != null) {
                                runCatching {
                                    // Never copy trial downloads. Preserve the original bytes, even if the host later transforms them.
                                    if (type.invoke(chain.args[0]) == 2) {
                                        exporter.snapshot(path.invoke(chain.args[1]) as? String, digest.invoke(chain.args[0]) as? String)
                                    }
                                }
                            }
                            verified
                        }
                    1
                }
                if (count == 1) exporter else null
            } catch (error: Throwable) {
                logger.warn("Original watch face export unavailable: ${error.javaClass.simpleName}")
                null
            }
        }
    }
}

package love.nairain.huawei.hook.feature

import android.app.Activity
import android.content.Context
import android.content.Intent
import io.github.libxposed.api.XposedInterface
import love.nairain.huawei.hook.TransactionalHooks
import love.nairain.huawei.hook.resolver.LocalWatchFaceTargets
import love.nairain.huawei.hook.util.ModuleLogger
import love.nairain.huawei.watchface.LocalWatchFaceRuntime
import love.nairain.huawei.watchface.ModuleResources
import love.nairain.huawei.watchface.OriginalWatchFaceExport
import love.nairain.huawei.settings.HostRestarter

/** 仅主进程 attach 后调用，默认关闭；精确版本及全部契约通过后才安装入口。 */
internal object LocalWatchFaceFeature {
    fun install(framework: XposedInterface, loader: ClassLoader, app: Context,
        version: String?, code: Long, enableImport: Boolean, enableExport: Boolean, enableTrial: Boolean,
        serviceConflict: Boolean, logger: ModuleLogger, restarter: HostRestarter) {
        val importEnabled = LocalWatchFaceTargets.accepts(version, code, enableImport)
        val current = version == "17.0.11.300" && code == 1700011300L
        val exportEnabled = current && enableExport
        val trialEnabled = current && enableTrial
        if (!importEnabled && !exportEnabled && !trialEnabled) return
        logger.enableWatchFaceDiagnostics(app)
        logger.info("Watch face features: import=$importEnabled, export=$exportEnabled, trial=$trialEnabled")
        // 资源加载可能读取 APK；不在 Application.attach 的主线程执行。
        Thread({
            try {
                val resources = ModuleResources.load(app.packageManager, framework.moduleApplicationInfo)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    installReady(framework, loader, app, version, code, importEnabled, exportEnabled, trialEnabled,
                        serviceConflict, logger, resources, restarter)
                }
            } catch (error: Throwable) {
                logger.warn("Local watch face resources unavailable: ${error.javaClass.simpleName}")
            }
        }, "LocalWatchFaceResources").apply { isDaemon = true }.start()
    }

    private fun installReady(framework: XposedInterface, loader: ClassLoader, app: Context,
        version: String?, code: Long, importEnabled: Boolean, exportEnabled: Boolean, trialEnabled: Boolean,
        serviceConflict: Boolean, logger: ModuleLogger,
        resources: android.content.res.Resources, restarter: HostRestarter) {
        try {
            if (trialEnabled) {
                TrialWatchFaceDiagnostics.install(framework, loader, logger)
                TrialWatchFacePromotion.install(framework, loader, app, resources, logger)
            }
            if (!importEnabled && !exportEnabled) return
            val targets = LocalWatchFaceTargets(loader, version, code)
            val exporter = if (exportEnabled) OriginalWatchFaceExport.install(framework, loader, app, logger, resources) else null
            if (!importEnabled && exporter == null) return
            val runtime = LocalWatchFaceRuntime(app, targets, logger, serviceConflict, resources, restarter::watchFaceStateChanged, exporter,
                legacyLocalImport = version == "17.0.11.300" && code == 1700011300L, importEnabled = importEnabled)
            restarter.setWatchFaceBusyCheck(runtime::isRestartBlocked)
            if (importEnabled && version == "17.0.11.300" && code == 1700011300L) {
                love.nairain.huawei.watchface.LocalWatchFaceManagement.install(
                    framework, loader, resources, logger, runtime::ownsLocalFace,
                )
            }
            val hooks = TransactionalHooks(framework, logger)
            hooks.install("watchface.local") {
                val scope = hooks.callbacks()
                scope.onClose { runtime.close() }
                // 后台资源准备期间页面可能已经打开，只回放已核验的表盘 Activity。
                love.nairain.huawei.hook.util.ActivePageObserver.observe(scope) { activity ->
                    if (targets.webClass.isInstance(activity)) runtime.attach(activity)
                }
                var installed = 0
                fun hook(key: String, action: XposedInterface.Hooker) {
                    hooks.hook(targets.method(key)).setId("watchface.local:$key")
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(action)
                    installed++
                }
                hook("page") { chain ->
                    val result = chain.proceed()
                    scope.run { runtime.attach(chain.thisObject as Activity) }
                    result
                }
                hook("destroy") { chain ->
                    scope.run { runtime.detach(chain.thisObject as Activity) }
                    chain.proceed()
                }
                hook("pageLoaded") { chain ->
                    val result = chain.proceed()
                    scope.run { runtime.pageLoaded(chain.args[0] as android.webkit.WebView) }
                    result
                }
                hook("navigate") { chain ->
                    var consumed = false
                    runtime.guarded { consumed = runtime.navigate(chain.args[0] as android.webkit.WebView, chain.args[1] as? String) }
                    if (consumed) true else chain.proceed()
                }
                hook("result") { chain ->
                    var consumed = false
                    runtime.guarded { consumed = runtime.result(chain.thisObject as Activity,
                        chain.args[0] as Int, chain.args[1] as Int, chain.args[2] as? Intent) }
                    if (consumed) null else chain.proceed()
                }
                scope.afterActivation { runtime.initialize(scope::close) }
                if (!importEnabled) return@install installed
                hook("listed") { chain ->
                    runtime.guarded { runtime.listed() }
                    chain.proceed()
                }
                hook("btResponse") { chain ->
                    runtime.nativeBtResponse(chain.thisObject, chain.args[0] as Int, chain.args[1]) { chain.proceed() }
                }
                hook("report") { chain ->
                    runtime.guarded { runtime.missingIdentityError(chain.args[1] as Int, chain.args[2] as? String) }
                    chain.proceed()
                }
                hook("blockApply") { chain ->
                    if (runtime.blockOtherApply(chain.thisObject, chain.args)) null else chain.proceed()
                }
                hook("operate") { chain ->
                    if (runtime.blockOtherOperation(chain.thisObject, chain.args)) null else chain.proceed()
                }
                hook("nativeCommand") { chain ->
                    runtime.guarded { runtime.nativeCommand(chain.thisObject, chain.args) }
                    chain.proceed()
                }
                hook("apiTransfer") { chain ->
                    runtime.guarded { runtime.apiTransfer(chain.args) }
                    chain.proceed()
                }
                hook("stopDispatch") { chain ->
                    runtime.guarded { runtime.nativeStopDispatch(chain.thisObject, chain.args) }
                    chain.proceed()
                }
                hook("nativeSignatureStep") { chain ->
                    runtime.nativeStep(chain.thisObject, chain.args, true) { chain.proceed() }
                }
                hook("nativeContinue") { chain ->
                    runtime.nativeStep(chain.thisObject, chain.args, false) { chain.proceed() }
                }
                hook("putCache") { chain ->
                    if (runtime.cachePayload(chain.args[0] as? String, chain.args[1])) chain.proceed() else null
                }
                hook("requestSignature") { chain ->
                    val result = chain.proceed()
                    runtime.guarded { runtime.signatureResponse(chain.args[0] as? String, chain.args[1] as? String) }
                    result
                }
                hook("managerTransfer") { chain ->
                    runtime.nativeTransfer(chain.thisObject, chain.args) { args -> chain.proceed(args.toTypedArray()) }
                }
                hook("transfer") { chain ->
                    runtime.nativeFileTransfer(chain.thisObject, chain.args) { chain.proceed() }
                }
                hook("installResponse") { chain ->
                    runtime.nativeInstallResponse(chain.thisObject, chain.args[0] as Int, chain.args[1]) { chain.proceed() }
                }
                listOf("fileProgressHandler", "fileResultHandler", "fileFailureHandler").forEach { key ->
                    hook(key) { chain ->
                        runtime.guarded { runtime.fileEvent(chain.thisObject, key, chain.args[0] as Int) }
                        chain.proceed()
                    }
                }
                hook("stopResponse") { chain ->
                    runtime.nativeStopResponse(chain.thisObject, chain.args[0] as Int, chain.args[1]) { chain.proceed() }
                }
                hook("names") { chain ->
                    runtime.guarded { runtime.fillNames(chain.args[0]) }
                    chain.proceed()
                }
                installed
            }
            logger.info("Local watch face hooks installed; device validation pending")
        } catch (error: Throwable) {
            logger.warn("Local watch face unavailable: ${error.javaClass.simpleName}")
        }
    }
}

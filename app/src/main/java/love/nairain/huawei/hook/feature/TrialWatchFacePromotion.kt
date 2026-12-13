package love.nairain.huawei.hook.feature

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import io.github.libxposed.api.XposedInterface
import love.nairain.huawei.R
import love.nairain.huawei.hook.TransactionalHooks
import love.nairain.huawei.hook.util.ModuleLogger
import love.nairain.huawei.watchface.TrialPromotionSession
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap

/** Reuse the host completion entry and its original device callback on the verified host version. */
internal object TrialWatchFacePromotion {
    fun install(framework: XposedInterface, loader: ClassLoader, app: Context, resources: Resources, logger: ModuleLogger) {
        try {
            val base = "com.huawei.watchface."
            val trial = Class.forName(base + "l2", false, loader)
            val bean = Class.forName(base + "mvp.model.datatype.TryoutBean", false, loader)
            val start = trial.getDeclaredMethod("d", bean)
            val id = bean.getDeclaredMethod("getTryOutHiTopId")
            val version = bean.getDeclaredMethod("getVersion")
            val current = trial.getDeclaredField("d").apply {
                require(type == String::class.java)
                isAccessible = true
            }
            val complete = trial.getDeclaredMethod("e", String::class.java, String::class.java)
            val cancel = trial.getDeclaredMethod("a", bean, String::class.java,
                java.lang.Boolean.TYPE, java.lang.Boolean.TYPE)
            val report = trial.getDeclaredMethod("b", Integer.TYPE, Any::class.java).apply { isAccessible = true }
            val service = Class.forName(base + "mvp.ui.service.TryOutWatchFaceService", false, loader)
            val serviceStart = service.getDeclaredMethod("onStartCommand", Intent::class.java, Integer.TYPE, Integer.TYPE)
            val bluetooth = Class.forName(base + "api.HwWatchFaceBtManager", false, loader)
            val info = Class.forName(base + "mvp.model.datatype.WatchResourcesInfo", false, loader)
            val callback = Class.forName(base + "utils.callback.IBaseResponseCallback", false, loader)
            val infoId = info.getDeclaredMethod("getWatchInfoId")
            val infoVersion = info.getDeclaredMethod("getWatchInfoVersion")
            val operate = bluetooth.getDeclaredMethod("operateDevice", info, Integer.TYPE, callback,
                java.lang.Boolean.TYPE, java.lang.Boolean.TYPE)
            require(operate.returnType == Void.TYPE && infoId.returnType == String::class.java &&
                infoVersion.returnType == String::class.java && callback.isInterface)
            require(serviceStart.returnType == Integer.TYPE)
            require(listOf(start, complete, report, cancel).all { it.returnType == Void.TYPE && !Modifier.isStatic(it.modifiers) })
            require(listOf(id, version).all { it.returnType == String::class.java })
            val main = Handler(Looper.getMainLooper())
            val pending = ConcurrentHashMap<String, TrialPromotionSession>()
            val completions = ConcurrentHashMap<String, () -> Unit>()
            fun safeIdentity(value: Any?): String = (value as? String)?.takeIf {
                love.nairain.huawei.watchface.ExportedFaceIdentity.fromTask(it) != null
            } ?: "unknown"
            fun notice(message: String) {
                main.post { Toast.makeText(app, message, Toast.LENGTH_LONG).show() }
            }
            val hooks = TransactionalHooks(framework, logger)
            hooks.install("watchface.trial.promotion") {
                hooks.hook(cancel).setId("watchface.trial.promotion:cancel-observer")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                        val value = chain.args[0]
                        val identity = safeIdentity("${id.invoke(value)}_${version.invoke(value)}")
                        logger.info("Trial cancellation observed: identity=$identity, fromDevice=${chain.args[2]}")
                        chain.proceed()
                    }
                hooks.hook(operate).setId("watchface.trial.promotion:legacy-command")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                        val value = chain.args[0]
                        val identity = "${infoId.invoke(value)}_${infoVersion.invoke(value)}"
                        val session = pending[identity]
                        if (chain.args[1] == 7) {
                            logger.info("Trial operation 7: identity=${safeIdentity(identity)}, pending=${session != null}, signature=${chain.args[4]}")
                        }
                        if (chain.args[4] == true &&
                            session?.claimLegacyCommand(chain.args[1] as Int, identity) == true) {
                            val args = chain.args.toMutableList()
                            args[4] = false
                            logger.info("Trial completion: using v14 command format for the matching session")
                            chain.proceed(args.toTypedArray())
                        } else chain.proceed()
                    }
                hooks.hook(serviceStart).setId("watchface.trial.promotion:service-ready")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                        // onStartCommand must finish startForeground before completion can stop the service.
                        val original = chain.proceed()
                        runCatching {
                            val intent = chain.args[0] as? Intent
                            @Suppress("DEPRECATION")
                            val value = intent?.getParcelableExtra<android.os.Parcelable>("key_try_out_bean")
                            if (value != null && bean.isInstance(value)) {
                                val taskId = "${id.invoke(value)}_${version.invoke(value)}"
                                logger.info("Trial service ready: identity=${safeIdentity(taskId)}, queued=${completions.containsKey(taskId)}")
                                main.post {
                                    completions.remove(taskId)?.invoke()
                                }
                            }
                        }.onFailure { logger.warn("Trial service readiness check failed: ${it.javaClass.simpleName}") }
                        original
                    }
                hooks.hook(report).setId("watchface.trial.promotion:reply")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                        // Always execute the original callback, including signature-cache and UI updates.
                        val original = chain.proceed()
                        val identity = chain.args[1] as? String
                        logger.info("Trial device reply: code=${chain.args[0]}, identity=${safeIdentity(identity)}")
                        val session = identity?.let(pending::get)
                        if (identity != null && session != null) {
                            val code = chain.args[0] as Int
                            when (session.response(code, identity)) {
                                TrialPromotionSession.Result.SUCCESS -> {
                                    pending.remove(identity, session)
                                    logger.info("Host trial completion received matching device reply; retention unverified")
                                    notice(resources.getString(R.string.wf_trial_reply_received))
                                }
                                TrialPromotionSession.Result.FAILURE -> {
                                    pending.remove(identity, session)
                                    logger.warn("Host trial completion rejected: code=$code")
                                    notice(resources.getString(R.string.wf_trial_promotion_failed, code))
                                }
                                else -> Unit
                            }
                        }
                        original
                    }
                hooks.hook(start).setId("watchface.trial.promotion:installed")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                        val original = chain.proceed()
                        runCatching {
                            val receiver = chain.thisObject
                            val value = chain.args[0]
                            val faceId = id.invoke(value) as? String
                            val faceVersion = version.invoke(value) as? String
                            if (!faceId.isNullOrBlank() && !faceVersion.isNullOrBlank()) {
                                val taskId = "${faceId}_${faceVersion}"
                                logger.info("Trial start observed: identity=${safeIdentity(taskId)}, activeMatches=${current.get(receiver) == taskId}")
                                if (current.get(receiver) == taskId) {
                                    val session = TrialPromotionSession(taskId)
                                    if (pending.putIfAbsent(taskId, session) == null) {
                                        main.postDelayed({
                                            if (session.fail()) {
                                                pending.remove(taskId, session)
                                                completions.remove(taskId)
                                                logger.warn("Host trial completion reply timed out")
                                                notice(resources.getString(R.string.wf_trial_promotion_failed, -1))
                                            }
                                        }, 45_000)
                                        completions[taskId] = completion@{
                                            if (pending[taskId] !== session || current.get(receiver) != taskId) {
                                                pending.remove(taskId, session)
                                                session.fail()
                                                return@completion
                                            }
                                            try {
                                                // The host clears waiting records and active state, stops its service,
                                                // notifies the page, and sends the command with its original callback.
                                                complete.invoke(receiver, faceId, faceVersion)
                                                logger.info("Host trial completion entry invoked after trial service became ready")
                                            } catch (error: Exception) {
                                                if (session.fail()) {
                                                    pending.remove(taskId, session)
                                                    logger.warn("Host trial completion invocation failed: ${error.javaClass.simpleName}")
                                                    notice(resources.getString(R.string.wf_trial_promotion_cleanup_failed))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }.onFailure { logger.warn("Trial completion skipped: ${it.javaClass.simpleName}") }
                        original
                    }
                5
            }
        } catch (error: Throwable) {
            logger.warn("Trial completion unavailable: ${error.javaClass.simpleName}")
        }
    }
}

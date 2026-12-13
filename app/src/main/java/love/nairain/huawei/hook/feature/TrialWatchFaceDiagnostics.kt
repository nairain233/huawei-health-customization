package love.nairain.huawei.hook.feature

import io.github.libxposed.api.XposedInterface
import love.nairain.huawei.hook.TransactionalHooks
import love.nairain.huawei.hook.util.ModuleLogger
import love.nairain.huawei.watchface.ExportedFaceIdentity
import love.nairain.huawei.watchface.LocalImportFailure
import love.nairain.huawei.watchface.LocalSignatureEvidence

/** Observes original callbacks and device lists; never requests signatures or changes arguments. */
internal object TrialWatchFaceDiagnostics {
    fun install(framework: XposedInterface, loader: ClassLoader, logger: ModuleLogger) {
        runCatching {
            val base = "com.huawei.watchface."
            val trial = Class.forName(base + "l2", false, loader)
            val bean = Class.forName(base + "mvp.model.datatype.TryoutBean", false, loader)
            val start = trial.getDeclaredMethod("d", bean)
            val report = trial.getDeclaredMethod("b", Integer.TYPE, Any::class.java).apply { isAccessible = true }
            val beanId = bean.getDeclaredMethod("getTryOutHiTopId")
            val beanVersion = bean.getDeclaredMethod("getVersion")
            val bt = Class.forName(base + "api.HwWatchFaceBtManager", false, loader)
            val listed = bt.getDeclaredMethod("reportSuccessFaceInfo").apply { isAccessible = true }
            val faces = bt.getDeclaredMethod("getWatchFaces").apply { isAccessible = true }
            val info = Class.forName(base + "mvp.model.datatype.WatchResourcesInfo", false, loader)
            val id = info.getDeclaredMethod("getWatchInfoId")
            val version = info.getDeclaredMethod("getWatchInfoVersion")
            val type = info.getDeclaredMethod("getWatchInfoType")
            val signature = Class.forName(base + "m2", false, loader)
            val signatureInstance = signature.getDeclaredMethod("a")
            val readSignature = signature.getDeclaredMethod("a", String::class.java, String::class.java)
            require(listOf(start, report, listed).all { it.returnType == Void.TYPE })
            require(Collection::class.java.isAssignableFrom(faces.returnType) && type.returnType == Integer.TYPE)
            require(listOf(id, version, beanId, beanVersion, readSignature).all { it.returnType == String::class.java })
            val tracked = LinkedHashMap<String, String>()
            fun observed(action: () -> Unit) {
                runCatching(action).onFailure { logger.warn("Trial observation unavailable: ${it.javaClass.simpleName}") }
            }
            val hooks = TransactionalHooks(framework, logger)
            val count = hooks.install("watchface.trial.observation") {
                hooks.hook(start).setId("watchface.trial.observation:start")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                        observed {
                            val key = "${beanId.invoke(chain.args[0])}_${beanVersion.invoke(chain.args[0])}"
                            if (ExportedFaceIdentity.fromTask(key) != null) synchronized(tracked) {
                                tracked[key] = ""
                                while (tracked.size > 8) tracked.remove(tracked.keys.first())
                            }
                        }
                        chain.proceed()
                    }
                hooks.hook(report).setId("watchface.trial.observation:signature-before-cleanup")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                        observed {
                            val key = chain.args[1] as? String
                            val identity = ExportedFaceIdentity.fromTask(key)
                            if (identity != null && synchronized(tracked) { tracked.containsKey(key) }) {
                                val raw = readSignature.invoke(signatureInstance.invoke(null), identity.id, identity.version) as? String
                                val evidence = LocalSignatureEvidence.inspect(raw, identity.id, identity.version, null)
                                logger.info("Trial signature before callback: identity=$key, callback=${chain.args[0]}, present=${!raw.isNullOrBlank()}, result=${LocalImportFailure.signatureResult(raw)}, identityMatch=${evidence.identity}, contentStatus=${evidence.status}")
                            }
                        }
                        chain.proceed()
                    }
                hooks.hook(listed).setId("watchface.trial.observation:fresh-device-list")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                        val result = chain.proceed()
                        observed {
                            val keys = synchronized(tracked) { tracked.keys.toList() }
                            val snapshot = if (keys.isEmpty()) emptyList() else
                                (faces.invoke(chain.thisObject) as? Collection<*>)?.filterNotNull().orEmpty()
                            for (key in keys) {
                                val expected = ExportedFaceIdentity.fromTask(key) ?: continue
                                val face = snapshot.firstOrNull { id.invoke(it) == expected.id }
                                val state = if (face == null) "present=false" else {
                                    val kind = type.invoke(face) as Int
                                    "present=true, versionMatch=${version.invoke(face) == expected.version}, type=$kind, onTrial=${kind and 64 != 0}, current=${kind and 1 != 0}"
                                }
                                val changed = synchronized(tracked) {
                                    if (tracked.containsKey(key) && tracked[key] != state) {
                                        tracked[key] = state
                                        true
                                    } else false
                                }
                                if (changed) logger.info("Trial fresh device state: identity=$key, $state")
                            }
                        }
                        result
                    }
                3
            }
            if (count == 3) logger.info("Read-only trial signature and device-state observations installed")
            else logger.warn("Read-only trial observations were not installed")
        }.onFailure { logger.warn("Trial observation installation unavailable: ${it.javaClass.simpleName}") }
    }
}

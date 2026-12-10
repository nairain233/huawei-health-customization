package love.nairain.huawei.watchface

import java.lang.ref.WeakReference

/** 原生异步任务的身份与许可。锁内只更新内存，不调用宿主、磁盘或界面。 */
internal class NativeLocalInstallSession(val state: LocalInstallState, val payloadPath: String) {
    enum class TransferRoute { ORIGINAL, LOCAL, SKIP }
    enum class CompletionRoute { ACCEPT, DEFER, IGNORE }
    val taskId = "${state.id}_${state.version}"
    private var payloadRunning = true
    private var cacheReady = false
    private var signaturePending = false
    private var signatureRunning = false
    private var continuationPending = false
    private var continuationRunning = false
    private var firstApply = false
    private var legacyPrepared = false
    private var secondApply = false
    private var transferPending = false
    private var transferScheduled = false
    private var transferStarted = false
    private var transferDispatchRunning = false
    private var transferEnded = false
    private var transportComplete = false
    private var anonymousCompletionPending = false
    private var anonymousReplayScheduled = false
    private var stopped = false
    private var stopRequested = false
    private var stopReturned = false
    private var stopCallback = WeakReference<Any>(null)
    private var stopCallbackBound = false
    private var callbacksRunning = 0
    @Volatile var cancelled = false
        private set
    @Volatile var hostReused = false
        private set
    @get:Synchronized val commandIssued get() = firstApply || transferStarted
    @get:Synchronized val observesFileCallbacks get() = transferStarted && !transferEnded && !cancelled

    fun matches(id: String?, version: String?) = id == state.id && version == state.version

    @Synchronized fun transferRoute(active: Boolean, fromLocalCallback: Boolean, path: Any?): TransferRoute = when {
        active -> if (cancelled) TransferRoute.SKIP else TransferRoute.LOCAL
        fromLocalCallback || path == payloadPath -> TransferRoute.SKIP
        else -> TransferRoute.ORIGINAL
    }

    /** 用户重新通过普通宿主流程操作同一 ID 后，其原生回调不再归属于旧本地会话。 */
    @Synchronized fun reuseByHost() {
        if (cancelled && canRelease()) hostReused = true
    }

    @Synchronized fun cache(payload: Any?): Boolean {
        if (cancelled || cacheReady || payload !is ByteArray || payload.isEmpty()) return false
        cacheReady = true
        signaturePending = true
        return true
    }

    @Synchronized fun payloadReturned() { payloadRunning = false }

    @Synchronized fun beginSignature(): Boolean {
        if (!signaturePending) return false
        signaturePending = false
        if (cancelled || !cacheReady) return false
        signatureRunning = true
        continuationPending = true
        return true
    }

    /** 本地载荷就绪后先声明安装身份，等待设备 105 请求接收文件。 */
    @Synchronized fun beginLegacyInstall(): Boolean {
        if (!signaturePending) return false
        signaturePending = false
        if (cancelled || !cacheReady || firstApply || legacyPrepared) return false
        legacyPrepared = true
        return true
    }

    @Synchronized fun signatureReturned() { signatureRunning = false }

    @Synchronized fun beginContinuation(): Boolean {
        if (!continuationPending) return false
        continuationPending = false
        if (cancelled || !cacheReady) return false
        continuationRunning = true
        return true
    }

    @Synchronized fun continuationReturned() { continuationRunning = false }

    @Synchronized fun apply(signed: Boolean): Boolean {
        if (cancelled || !cacheReady) return false
        if (signed) {
            if (!continuationRunning || firstApply) return false
            firstApply = true
        } else {
            if (legacyPrepared && !firstApply && state.phase == LocalInstallState.Phase.APPLYING) {
                firstApply = true
                return true
            }
            if (!transferEnded || secondApply || state.phase != LocalInstallState.Phase.APPLYING_TRANSFERRED) return false
            secondApply = true
        }
        return true
    }

    @Synchronized fun permitsOperation(signed: Boolean): Boolean = !cancelled &&
        if (signed) !legacyPrepared && firstApply && !secondApply
        else secondApply || (legacyPrepared && firstApply && !transferEnded)

    /** 设计师入口与可能重复的 105 分支共享同一个传输许可。 */
    @Synchronized fun scheduleTransfer(): Boolean {
        if (cancelled || !firstApply || transferScheduled) return false
        transferScheduled = true
        transferPending = true
        return state.readyToTransfer()
    }

    @Synchronized fun beginTransfer(): Boolean {
        if (!transferPending) return false
        transferPending = false
        if (cancelled || transferStarted) return false
        transferStarted = true
        transferDispatchRunning = true
        return true
    }

    @Synchronized fun transferReturned() { transferDispatchRunning = false }

    /** 下层文件回调与 107 可以乱序；进度 100% 只作为传输证据，不推进安装状态。 */
    @Synchronized fun observeTransportComplete(): Boolean {
        if (cancelled || !transferStarted || transferEnded) return false
        transportComplete = true
        if (!anonymousCompletionPending || anonymousReplayScheduled) return false
        anonymousReplayScheduled = true
        return true
    }

    @Synchronized fun anonymousTransferCompletion(): CompletionRoute {
        if (cancelled || !transferStarted || transferEnded) return CompletionRoute.IGNORE
        if (transportComplete) {
            anonymousCompletionPending = false
            return CompletionRoute.ACCEPT
        }
        anonymousCompletionPending = true
        return CompletionRoute.DEFER
    }

    // 停止命令必须晚于正在进入的原生传输调用，否则停止成功后仍可能启动传输。
    @Synchronized fun canRequestStop(): Boolean = !transferDispatchRunning && !continuationRunning && callbacksRunning == 0

    @Synchronized fun callbackStarted() { callbacksRunning++ }
    @Synchronized fun callbackReturned() { check(callbacksRunning > 0); callbacksRunning-- }

    /** 即使已收到 107，发出的停止命令仍可能在稍后重置宿主状态，必须等其回调执行完。 */
    @Synchronized fun requestStop() { stopRequested = true }
    @Synchronized fun bindStopCallback(callback: Any): Boolean {
        if (stopCallbackBound) return false
        stopCallbackBound = true
        stopCallback = WeakReference(callback)
        return true
    }
    @Synchronized fun ownsStopCallback(callback: Any?): Boolean = callback != null && stopCallback.get() === callback
    @Synchronized fun acceptsStopResponse(callback: Any?, identity: String?): Boolean =
        ownsStopCallback(callback) && !stopped && (!stopReturned || !transferEnded) && identity == taskId

    @Synchronized fun transferred(): Boolean {
        if (!transferStarted || transferEnded) return false
        transferEnded = true
        return !cancelled && state.transferred()
    }

    /** 新宿主的文件结果 1 是传输成功确认；部分设备不再另发 107。进度不能代替此确认。 */
    @Synchronized fun fileTransferResult(code: Int): Boolean = code == 1 && transferred()

    @Synchronized fun applied(): Boolean = !cancelled && secondApply &&
        state.applied(LocalInstallState.Phase.APPLYING_TRANSFERRED)

    @Synchronized fun cancel() { cancelled = true; state.fail() }

    @Synchronized fun stopResponse(code: Int, identity: String?) {
        if (cancelled && identity == taskId) {
            stopReturned = true
            if (code == 20003) stopped = true
        }
    }

    /** 停止确认之外，还必须等原生排队续接退出，防止清理后重新写缓存或读文件。 */
    @Synchronized fun canRelease(): Boolean = !payloadRunning && !signaturePending && !signatureRunning &&
        !continuationPending && !continuationRunning && !transferPending && !transferDispatchRunning && callbacksRunning == 0 &&
        (!stopRequested || stopped || (transferEnded && stopReturned)) &&
        (!(firstApply || transferStarted) || transferEnded || stopped)
}

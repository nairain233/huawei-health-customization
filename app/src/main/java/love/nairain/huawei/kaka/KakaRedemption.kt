package love.nairain.huawei.kaka

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.app.Dialog
import android.content.ContextWrapper
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.core.net.toUri
import io.github.libxposed.api.XposedInterface
import org.json.JSONArray
import org.json.JSONTokener
import java.lang.ref.WeakReference

/** Explicitly armed UI attempts, one in-flight confirmation at a time. Leaving disarms them. */
internal class KakaRedemption : Application.ActivityLifecycleCallbacks {
    private companion object {
        const val ACTIVITY = "com.huawei.pluginachievement.ui.AchieveKaKaActivity"
        const val RESULT_WAIT_MS = 5_000L
    }

    private val officialDomains = setOf("huawei.com", "hicloud.com", "vmall.com", "dbankcloud.cn", "dbankcdn.cn")
    private val main = Handler(Looper.getMainLooper())
    private var current: Attempt? = null
    private var boundTitle = WeakReference<View>(null)

    private data class Product(val title: String, val cost: Int, val remainingMillis: Long, val precise: Boolean)

    private class Attempt(
        val activity: Activity,
        val web: WebView,
        val origin: String,
        val product: Product,
        var due: Long,
    ) {
        val keepScreenOn = web.keepScreenOn
        var opening = false
        var confirmBy = 0L
        var confirmation: Dialog? = null
        var generation = 0
        var awaitingResult = false
        var resultBy = 0L
        var submissions = 0
    }

    fun register(application: Application, framework: XposedInterface) {
        framework.hook(Dialog::class.java.getMethod("show"))
            .setId("kaka.redemption.dialog")
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .intercept { chain ->
                val result = chain.proceed()
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    (chain.thisObject as? Dialog)?.let(::recordConfirmation)
                }
                result
            }
        application.registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityResumed(activity: Activity) {
        if (activity.javaClass.name != ACTIVITY) return
        activity.window.decorView.post {
            val title = activity.namedView("action_bar_title") ?: return@post
            if (boundTitle.get() === title || title.isLongClickable) return@post
            title.setOnLongClickListener {
                chooseProduct(activity)
                true
            }
            boundTitle = WeakReference(title)
        }
    }

    private fun chooseProduct(activity: Activity) {
        current?.let { attempt ->
            AlertDialog.Builder(activity)
                .setTitle("定时兑换")
                .setMessage("等待兑换：${attempt.product.title} · ${attempt.product.cost} 卡卡")
                .setNegativeButton("继续等待", null)
                .setPositiveButton("取消定时") { _, _ -> finish(attempt, "已取消定时兑换") }
                .show()
            return
        }
        val web = activity.namedView("kaka_h5_pro_web_view")?.let(::findWebView)
        val origin = web?.let(::officialOrigin)
        if (web == null || origin == null) {
            notify(activity, "请等卡卡商城加载完成")
            return
        }
        web.evaluateJavascript(KakaMallPage.script(origin, "list")) { raw ->
            if (!activity.hasWindowFocus() || officialOrigin(web) != origin) return@evaluateJavascript
            val products = runCatching {
                val rows = JSONArray(raw)
                List(rows.length()) { index ->
                    val item = rows.getJSONObject(index)
                    Product(item.getString("title"), item.getInt("cost"), item.getLong("remainingMillis"), item.getBoolean("precise"))
                }
            }.getOrDefault(emptyList()).groupBy { it.title to it.cost }.values.mapNotNull { it.singleOrNull() }
            if (products.isEmpty()) {
                notify(activity, "没有识别到正在倒计时的商品")
                return@evaluateJavascript
            }
            val capturedAt = SystemClock.elapsedRealtime()
            AlertDialog.Builder(activity)
                .setTitle("定时兑换")
                .setItems(products.map { "${it.title} · ${it.cost} 卡卡" }.toTypedArray()) { _, index ->
                    val product = products[index]
                    if (!product.precise) {
                        notify(activity, "未识别到商城的毫秒级开兑时间，已停止")
                        return@setItems
                    }
                    AlertDialog.Builder(activity)
                        .setTitle(product.title)
                        .setMessage("开兑前 500 毫秒至开兑后 100 毫秒，每 10 毫秒检查商城页面。仅确认本商品，每次使用 ${product.cost} 卡卡；明确失败后才重试，成功、售罄、余额不足或限流时停止。请保持本页在前台。检测频率不代表提交频率。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("开始等待") { _, _ ->
                            if (current == null && !activity.isFinishing && !activity.isDestroyed) {
                                val attempt = Attempt(activity, web, origin, product, capturedAt + product.remainingMillis)
                                current = attempt
                                web.keepScreenOn = true
                                notify(activity, "已开始等待，长按「我的卡卡」可取消")
                                schedule(attempt, 400)
                            }
                        }
                        .show()
                }
                .setNegativeButton("关闭", null)
                .show()
        }
    }

    private fun schedule(attempt: Attempt, delay: Long) {
        main.removeCallbacksAndMessages(attempt)
        main.postAtTime({ checkPage(attempt) }, attempt, SystemClock.uptimeMillis() + delay)
    }

    private fun checkPage(attempt: Attempt) {
        if (current !== attempt) return
        val activity = attempt.activity
        val web = attempt.web
        val origin = attempt.origin
        val product = attempt.product
        val due = attempt.due
        val now = SystemClock.elapsedRealtime()
        if (attempt.awaitingResult) {
            if (now >= attempt.resultBy) finish(attempt, "兑换结果尚未确认，已停止重试，请查看页面")
            else schedule(attempt, 100)
            return
        }
        if (attempt.confirmBy != 0L) {
            confirm(attempt)
            return
        }
        if (!activity.hasWindowFocus() || !web.isShown || officialOrigin(web) != origin) {
            // The module's own dialog can briefly take focus while the activity remains resumed.
            if (officialOrigin(web) == origin && web.isShown &&
                SystemClock.elapsedRealtime() < due) {
                schedule(attempt, 500)
            } else finish(attempt, "兑换页面已离开，已停止")
            return
        }
        if (now > due + KakaRedemptionPolicy.AFTER_MS) {
            finish(attempt, "开抢窗口已结束，请查看页面")
            return
        }
        val generation = attempt.generation
        web.evaluateJavascript(KakaMallPage.script(origin, "read", product.title, product.cost)) { raw ->
            if (current !== attempt || attempt.generation != generation) return@evaluateJavascript
            when (val result = runCatching { JSONTokener(raw).nextValue() }.getOrNull()) {
                is Number -> {
                    val remaining = result.toLong()
                    if (remaining <= 0 || remaining > 99 * 3_600_000L ||
                        kotlin.math.abs(now + remaining - due) > 5_000L) {
                        finish(attempt, "商品倒计时已变化，请重新选择")
                    } else {
                        attempt.due = now + remaining
                        schedule(attempt, KakaRedemptionPolicy.nextCheck(now, attempt.due))
                    }
                }
                "ready" -> open(attempt)
                "waiting", "missing" -> {
                    if (now >= due - KakaRedemptionPolicy.PREPARE_MS) schedule(attempt, KakaRedemptionPolicy.CHECK_MS)
                    else finish(attempt, "目标商品已变化，请重新选择")
                }
                "sold-out", "ended" -> finish(attempt, "商品已抢光或兑换已结束，已停止")
                "imprecise" -> finish(attempt, "无法核对毫秒级开兑时间，已停止")
                else -> finish(attempt, "无法核对兑换页面，已停止")
            }
        }
    }

    private fun open(attempt: Attempt) {
        val now = SystemClock.elapsedRealtime()
        if (!KakaRedemptionPolicy.inWindow(now, attempt.due)) {
            if (now < attempt.due) schedule(attempt, KakaRedemptionPolicy.nextCheck(now, attempt.due))
            else finish(attempt, "开兑尝试窗口已结束")
            return
        }
        if (balance(attempt.activity)?.let { it >= attempt.product.cost } != true) {
            finish(attempt, "余额不足或无法核对余额，已停止")
            return
        }
        val generation = ++attempt.generation
        attempt.opening = true
        attempt.confirmBy = now + 2_500L
        attempt.web.evaluateJavascript(KakaMallPage.script(attempt.origin, "open", attempt.product.title, attempt.product.cost)) { raw ->
            if (current !== attempt || generation != attempt.generation) return@evaluateJavascript
            attempt.opening = false
            if (raw == "\"opened\"") schedule(attempt, KakaRedemptionPolicy.CHECK_MS)
            else {
                attempt.confirmBy = 0
                attempt.confirmation = null
                if (raw == "\"waiting\"" || raw.toLongOrNull() != null) schedule(attempt, KakaRedemptionPolicy.CHECK_MS)
                else finish(attempt, "商品或页面状态已变化，已停止")
            }
        }
    }

    private fun recordConfirmation(dialog: Dialog) {
        val attempt = current ?: return
        if (!attempt.opening && attempt.confirmBy == 0L && !attempt.awaitingResult) return
        val activity = attempt.activity
        val contexts = generateSequence(dialog.context) { context ->
            (context as? ContextWrapper)?.baseContext?.takeUnless { it === context }
        }
        if (dialog.ownerActivity !== activity && contexts.none { it === activity }) return
        val message = dialog.findViewById<TextView>(activity.hostId("dialog_no_title_tv_message"))?.text?.toString() ?: return
        val positive = dialog.findViewById<Button>(activity.hostId("dialog_btn_positive")) ?: return
        if (!attempt.web.isShown || officialOrigin(attempt.web) != attempt.origin) {
            finish(attempt, "兑换页面已变化，已停止")
            return
        }
        val title = if (hasText(dialog.window?.decorView, "兑换成功")) "兑换成功" else ""
        when (KakaRedemptionPolicy.prompt(title, message, positive.text.toString(), attempt.product.cost)) {
            KakaRedemptionPolicy.Prompt.CONFIRM -> {
                if (attempt.awaitingResult) { finish(attempt, "检测到重复确认弹窗，已停止"); return }
            }
            KakaRedemptionPolicy.Prompt.NOT_STARTED, KakaRedemptionPolicy.Prompt.RETRYABLE_FAILURE -> {
                attempt.generation++
                attempt.opening = false
                attempt.confirmBy = 0
                attempt.confirmation = null
                attempt.awaitingResult = false
                attempt.web.evaluateJavascript(KakaMallPage.script(attempt.origin, "stop"), null)
                if (!positive.isEnabled || !positive.performClick()) finish(attempt, "无法关闭本次提示，已停止")
                else if (!KakaRedemptionPolicy.inWindow(SystemClock.elapsedRealtime(), attempt.due))
                    finish(attempt, "提示已关闭，开兑尝试窗口已结束")
                else schedule(attempt, KakaRedemptionPolicy.CHECK_MS)
                return
            }
            KakaRedemptionPolicy.Prompt.PROCESSING -> {
                attempt.generation++
                attempt.opening = false
                attempt.confirmBy = 0
                attempt.confirmation = null
                attempt.awaitingResult = true
                attempt.resultBy = SystemClock.elapsedRealtime() + RESULT_WAIT_MS
                positive.performClick()
                schedule(attempt, 100)
                return
            }
            KakaRedemptionPolicy.Prompt.SUCCESS -> {
                val claim = KakaRedemptionPolicy.isSelectedPhysicalClaim(title, message, positive.text.toString(), attempt.product.title)
                finish(attempt, "兑换成功，已停止抢兑")
                if (claim && dialog.isShowing && positive.isShown && positive.isEnabled) {
                    if (positive.performClick()) notify(activity, "已打开领奖页面，请填写收货信息")
                    else notify(activity, "请在成功弹窗中手动领奖")
                }
                return
            }
            KakaRedemptionPolicy.Prompt.STOP -> {
                finish(attempt, "商城已停止本次兑换，请查看提示")
                if (positive.isEnabled && KakaRedemptionPolicy.isAcknowledgement(positive.text.toString())) positive.performClick()
                return
            }
            KakaRedemptionPolicy.Prompt.UNKNOWN -> {
                finish(attempt, "检测到未识别提示，已停止，请手动查看")
                return
            }
        }
        val previous = attempt.confirmation
        if (previous != null && previous !== dialog) finish(attempt, "检测到多个确认弹窗，已停止")
        else { attempt.confirmation = dialog; schedule(attempt, KakaRedemptionPolicy.CHECK_MS) }
    }

    private fun confirm(attempt: Attempt) {
        val activity = attempt.activity
        val web = attempt.web
        val origin = attempt.origin
        val product = attempt.product
        if (SystemClock.elapsedRealtime() > attempt.confirmBy || !web.isShown || officialOrigin(web) != origin) {
            finish(attempt, "未核对到本次兑换的确认弹窗，已停止")
            return
        }
        val dialog = attempt.confirmation
        if (dialog == null || dialog.window?.decorView?.hasWindowFocus() != true) {
            schedule(attempt, KakaRedemptionPolicy.CHECK_MS)
            return
        }
        if (confirmationButton(attempt, dialog) == null) {
            finish(attempt, "弹窗金额或余额不一致，已停止")
            return
        }
        val generation = attempt.generation
        web.evaluateJavascript(KakaMallPage.script(origin, "verify", product.title, product.cost)) { raw ->
            if (current !== attempt || attempt.generation != generation || attempt.awaitingResult) return@evaluateJavascript
            val button = if (raw == "\"verified\"" && SystemClock.elapsedRealtime() <= attempt.confirmBy &&
                officialOrigin(web) == origin && attempt.confirmation === dialog) confirmationButton(attempt, dialog)
            else null
            if (button == null) { finish(attempt, "确认状态已变化，已停止兑换"); return@evaluateJavascript }
            attempt.confirmBy = 0
            attempt.confirmation = null
            attempt.awaitingResult = true
            attempt.resultBy = SystemClock.elapsedRealtime() + RESULT_WAIT_MS
            attempt.submissions++
            if (!button.performClick()) finish(attempt, "未提交兑换，已停止")
            else if (current === attempt && attempt.generation == generation) {
                notify(activity, "已提交第 ${attempt.submissions} 次兑换，等待明确结果")
                schedule(attempt, 100)
            }
        }
    }

    private fun confirmationButton(attempt: Attempt, dialog: Dialog): Button? {
        val activity = attempt.activity
        if (!dialog.isShowing || dialog.window?.decorView?.hasWindowFocus() != true ||
            balance(activity)?.let { it >= attempt.product.cost } != true) return null
        val message = dialog.findViewById<TextView>(activity.hostId("dialog_no_title_tv_message"))?.text
        val amount = message?.let { confirmationAmount.matchEntire(it.trim()) }
            ?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
        if (amount != attempt.product.cost) return null
        return dialog.findViewById<Button>(activity.hostId("dialog_btn_positive"))?.takeIf {
            it.isShown && it.isEnabled && it.isClickable && it.text.toString().trim() == "确认兑换"
        }
    }

    private val confirmationAmount = Regex("使用\\s*([0-9,]+)\\s*卡卡兑换")

    private fun hasText(view: View?, expected: String): Boolean {
        if (view is TextView && view.text?.toString()?.trim() == expected) return true
        return view is ViewGroup && (0 until view.childCount).any { hasText(view.getChildAt(it), expected) }
    }

    private fun finish(attempt: Attempt, message: String? = null) {
        if (current !== attempt) return
        current = null
        main.removeCallbacksAndMessages(attempt)
        if (officialOrigin(attempt.web) == attempt.origin) {
            attempt.web.evaluateJavascript(KakaMallPage.script(attempt.origin, "stop"), null)
        }
        attempt.web.keepScreenOn = attempt.keepScreenOn
        message?.let { notify(attempt.activity, it) }
    }

    private fun balance(activity: Activity): Int? =
        (activity.namedView("cur_kaka_value") as? TextView)?.text?.toString()?.trim()
            ?.replace(",", "")?.toIntOrNull()

    private fun officialOrigin(web: WebView): String? {
        val uri = web.url?.toUri() ?: return null
        val host = uri.host ?: return null
        if (uri.scheme != "https" || uri.port !in setOf(-1, 443) ||
            officialDomains.none { host == it || host.endsWith(".${it}") }) return null
        return "https://${host}"
    }

    @SuppressLint("DiscouragedApi")
    private fun Activity.hostId(name: String): Int = resources.getIdentifier(name, "id", packageName)

    private fun Activity.namedView(name: String): View? =
        findViewById(hostId(name))

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view !is ViewGroup) return null
        return (0 until view.childCount).firstNotNullOfOrNull { findWebView(view.getChildAt(it)) }
    }

    private fun notify(activity: Activity, message: String) =
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show()

    override fun onActivityPaused(activity: Activity) {
        current?.takeIf { it.activity === activity }?.let { finish(it) }
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

package love.nairain.huawei.kaka

/** Timing applies to starting a new UI attempt; an in-flight result is awaited separately. */
internal object KakaRedemptionPolicy {
    const val PREPARE_MS = 500L
    const val AFTER_MS = 100L
    const val CHECK_MS = 10L

    fun inWindow(now: Long, due: Long): Boolean = now >= due - PREPARE_MS && now <= due + AFTER_MS
    fun nextCheck(now: Long, due: Long): Long = (due - PREPARE_MS - now).coerceIn(CHECK_MS, 60_000L)

    enum class Prompt { CONFIRM, NOT_STARTED, RETRYABLE_FAILURE, PROCESSING, SUCCESS, STOP, UNKNOWN }

    private val amount = Regex("使用\\s*([1-9][0-9]*|[1-9][0-9]{0,2}(?:,[0-9]{3})+)\\s*卡卡兑换")
    private val acknowledgements = setOf("知道了", "确定", "我知道了", "好的")
    private val stopMessages = setOf(
        "抱歉，此礼品已经下架", "抱歉，此礼品数量不足", "抱歉，此礼品今日兑换已达上限",
        "抱歉，您的兑换次数已达上限", "抱歉，此礼品兑换已结束", "抱歉，您今日兑换参与次数已达上限",
        "抱歉，此礼品兑换已过期", "抱歉，您的卡卡余额不足，暂时无法兑换",
    )

    fun prompt(title: String, message: String, button: String, expectedCost: Int): Prompt {
        val text = message.trim()
        if (title.trim() == "兑换成功") return Prompt.SUCCESS
        if (button.trim() == "确认兑换") {
            val cost = amount.matchEntire(text)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
            return if (cost != null && cost == expectedCost) Prompt.CONFIRM else Prompt.UNKNOWN
        }
        if (text in stopMessages || text.startsWith("您的操作频繁")) return Prompt.STOP
        if (button.trim() !in acknowledgements) return Prompt.UNKNOWN
        return when {
            text == "活动未开始" -> Prompt.NOT_STARTED
            text == "兑换失败，请重试" -> Prompt.RETRYABLE_FAILURE
            text == "请求处理中" -> Prompt.PROCESSING
            else -> Prompt.UNKNOWN
        }
    }

    fun isAcknowledgement(label: String): Boolean = label.trim() in acknowledgements

    fun isSelectedPhysicalClaim(title: String, message: String, button: String, expectedProduct: String): Boolean {
        if (title.trim() != "兑换成功" || button.trim() != "立即领奖" || expectedProduct.isBlank()) return false
        val product = Regex("恭喜您获得\\s*(.*?)\\s*[，,]\\s*请及时填写收货信息[。！!]?")
            .matchEntire(message.trim())?.groupValues?.get(1)?.trim()
        return product == expectedProduct.trim()
    }
}

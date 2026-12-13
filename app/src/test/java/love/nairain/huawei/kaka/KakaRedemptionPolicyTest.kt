package love.nairain.huawei.kaka

import org.junit.Assert.*
import org.junit.Test

class KakaRedemptionPolicyTest {
    @Test fun onlyStartsNewAttemptsInsideTheRequestedWindow() {
        val due = 10_000L
        assertFalse(KakaRedemptionPolicy.inWindow(due - 501, due))
        assertTrue(KakaRedemptionPolicy.inWindow(due - 500, due))
        assertTrue(KakaRedemptionPolicy.inWindow(due, due))
        assertTrue(KakaRedemptionPolicy.inWindow(due + 100, due))
        assertFalse(KakaRedemptionPolicy.inWindow(due + 101, due))
        assertEquals(10L, KakaRedemptionPolicy.nextCheck(due - 200, due))
        assertEquals(500L, KakaRedemptionPolicy.nextCheck(due - 1000, due))
    }

    @Test fun identicalButtonPositionsDoNotMakeTheActionsEquivalent() {
        val p = KakaRedemptionPolicy
        assertEquals(KakaRedemptionPolicy.Prompt.CONFIRM, p.prompt("", "使用 12,900 卡卡兑换", "确认兑换", 12900))
        assertEquals(KakaRedemptionPolicy.Prompt.UNKNOWN, p.prompt("", "使用 45 卡卡兑换", "确认兑换", 12900))
        assertEquals(KakaRedemptionPolicy.Prompt.UNKNOWN, p.prompt("", "使用 1,2,900 卡卡兑换", "确认兑换", 12900))
        assertEquals(KakaRedemptionPolicy.Prompt.NOT_STARTED, p.prompt("", "活动未开始", "知道了", 12900))
        assertEquals(KakaRedemptionPolicy.Prompt.RETRYABLE_FAILURE, p.prompt("", "兑换失败，请重试", "知道了", 12900))
        assertEquals(KakaRedemptionPolicy.Prompt.PROCESSING, p.prompt("", "请求处理中", "知道了", 12900))
        assertEquals(KakaRedemptionPolicy.Prompt.UNKNOWN, p.prompt("", "未知错误 1234", "确定", 12900))
    }

    @Test fun successAndTerminalFailuresNeverStartAnotherSubmission() {
        val p = KakaRedemptionPolicy
        assertEquals(KakaRedemptionPolicy.Prompt.SUCCESS, p.prompt("兑换成功", "恭喜您获得体脂秤", "立即领奖", 12900))
        assertFalse(p.isAcknowledgement("立即领奖"))
        assertFalse(p.isAcknowledgement("领取更多卡卡"))
        for (message in listOf("抱歉，此礼品数量不足", "抱歉，此礼品已经下架",
            "抱歉，您的兑换次数已达上限", "您的操作频繁，请稍后再试")) {
            assertEquals(KakaRedemptionPolicy.Prompt.STOP, p.prompt("", message, "知道了", 12900))
        }
        assertEquals(KakaRedemptionPolicy.Prompt.STOP, p.prompt("", "抱歉，您的卡卡余额不足，暂时无法兑换", "领取更多卡卡", 12900))
    }

    @Test fun onlyOpensTheClaimPageForTheSelectedPhysicalProduct() {
        val p = KakaRedemptionPolicy
        assertTrue(p.isSelectedPhysicalClaim("兑换成功", "恭喜您获得 华为智能体脂秤， 请及时填写收货信息", "立即领奖", "华为智能体脂秤"))
        assertFalse(p.isSelectedPhysicalClaim("兑换成功", "恭喜您获得 华为智能体脂秤 Pro，请及时填写收货信息", "立即领奖", "华为智能体脂秤"))
        assertFalse(p.isSelectedPhysicalClaim("兑换成功", "恭喜获得优惠券", "立即使用", "优惠券"))
        assertFalse(p.isSelectedPhysicalClaim("提示", "恭喜您获得 华为智能体脂秤，请及时填写收货信息", "立即领奖", "华为智能体脂秤"))
    }
}

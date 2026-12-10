package love.nairain.huawei.watchface

/** 105 只表示接收命令；只有身份匹配的 103 才能确认设备已转正。 */
internal class TrialPromotionSession(val taskId: String) {
    enum class Result { WAITING, SUCCESS, FAILURE, IGNORE }
    private var finished = false

    @Synchronized fun response(code: Int, identity: Any?): Result {
        if (finished) return Result.IGNORE
        if (code == 105) return Result.WAITING
        finished = true
        return if (code == 103 && identity == taskId) Result.SUCCESS else Result.FAILURE
    }

    @Synchronized fun fail(): Boolean {
        if (finished) return false
        finished = true
        return true
    }
}

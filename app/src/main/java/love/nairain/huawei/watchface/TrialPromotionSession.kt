package love.nairain.huawei.watchface

/** 105 为等待，身份匹配的 103 仅确认指令回复，不能证明试用到期后仍会保留。 */
internal class TrialPromotionSession(val taskId: String) {
    enum class Result { WAITING, SUCCESS, FAILURE, IGNORE }
    private var finished = false
    private var legacyCommandClaimed = false

    @Synchronized fun claimLegacyCommand(operation: Int, identity: String): Boolean {
        if (finished || legacyCommandClaimed || operation != 7 || identity != taskId) return false
        legacyCommandClaimed = true
        return true
    }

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

package love.nairain.huawei.watchface

import love.nairain.huawei.watchface.TrialPromotionSession.Result
import org.junit.Assert.*
import org.junit.Test

class TrialPromotionSessionTest {
    @Test fun receivingCommandDoesNotConfirmPermanentInstallation() {
        val session = TrialPromotionSession("123_2.0")
        assertEquals(Result.WAITING, session.response(105, "123_2.0"))
        assertEquals(Result.SUCCESS, session.response(103, "123_2.0"))
        assertEquals(Result.IGNORE, session.response(103, "123_2.0"))
        assertFalse(session.fail())
    }

    @Test fun unrelatedOrMissingIdentityCannotConfirmConversion() {
        for (identity in listOf("456_2.0", "123_3.0", null)) {
            val session = TrialPromotionSession("123_2.0")
            assertEquals(Result.FAILURE, session.response(103, identity))
            assertEquals(Result.IGNORE, session.response(103, "123_2.0"))
        }
    }

    @Test fun rejectionAndTimeoutCannotBeOverwrittenByLateSuccess() {
        for (code in listOf(-1, 1, 104, 100014)) {
            val session = TrialPromotionSession("123_2.0")
            assertEquals(Result.FAILURE, session.response(code, "123_2.0"))
            assertEquals(Result.IGNORE, session.response(103, "123_2.0"))
        }
        val session = TrialPromotionSession("123_2.0")
        assertTrue(session.fail())
        assertEquals(Result.IGNORE, session.response(103, "123_2.0"))
    }
}

package love.nairain.huawei

import love.nairain.huawei.hook.HookInstallPolicy
import love.nairain.huawei.hook.HookInstallGate
import love.nairain.huawei.hook.HookRegistryRunner
import love.nairain.huawei.hook.InstallResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HookOrchestrationTest {
    @Test
    fun onlyTargetMainProcessCanLoadModule() {
        val host = "com.huawei.health"
        assertTrue(HookInstallPolicy.acceptsPackage(host, host, true))
        assertFalse(HookInstallPolicy.acceptsPackage("other.app", host, true))
        assertFalse(HookInstallPolicy.acceptsPackage(host, "$host:remote", true))
        assertFalse(HookInstallPolicy.acceptsPackage(host, host, false))
    }

    @Test
    fun registryReportsRealResultAndIsolatesFailures() {
        val results = HookRegistryRunner.run(listOf("boom", "ok", "disabled"), { it }) {
            when (it) {
                "ok" -> InstallResult.Installed(2)
                "disabled" -> InstallResult.Disabled
                else -> error("broken")
            }
        }
        assertEquals(InstallResult.Installed(2), results["ok"])
        assertEquals(InstallResult.Disabled, results["disabled"])
        assertTrue(results["boom"] is InstallResult.Failed)
    }

    @Test
    fun repeatedAttachAndRuntimeCallbacksAreIdempotent() {
        val gate = HookInstallGate()
        assertTrue(gate.claimAttach())
        assertFalse(gate.claimAttach())
        assertTrue(gate.claimRuntime())
        assertFalse(gate.claimRuntime())
    }
}

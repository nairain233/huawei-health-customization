package love.nairain.huawei

import love.nairain.huawei.app.ServiceCatalog
import love.nairain.huawei.config.SettingsKeys
import love.nairain.huawei.settings.HostConfiguration
import love.nairain.huawei.settings.HostConfigStorage
import love.nairain.huawei.settings.HostConfigStore
import love.nairain.huawei.settings.HostSettingsController
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.ScheduledThreadPoolExecutor

class HostSettingsControllerTest {
    private class Memory(var raw: String? = null) : HostConfigStorage {
        override fun read() = raw
        override fun write(raw: String) { this.raw = raw }
    }

    // 同步执行启动和保存，验证下一次启动实际拿到的配置。
    private fun controller(disk: Memory): HostSettingsController {
        val worker = object : ScheduledThreadPoolExecutor(1) {
            override fun execute(command: Runnable) = command.run()
        }
        return HostSettingsController({ HostConfigStore(disk) }, worker, { it() }, { ServiceCatalog() }, {})
    }

    @Test fun firstLaunchSavesDefaultsAndNextLaunchAppliesSavedSettings() {
        val disk = Memory()
        val client = controller(disk)
        val snapshots = mutableListOf<HostConfiguration>()
        client.initialize(snapshots::add)
        assertEquals(listOf(HostConfiguration()), snapshots)
        assertEquals(HostConfiguration(), HostConfiguration.decode(requireNotNull(disk.raw)))

        client.start {}
        client.saveLayout(SettingsKeys.ENABLED, true)
        assertTrue(client.canRestart)
        val next = controller(disk)
        var loaded: HostConfiguration? = null
        next.initialize { loaded = it }
        assertTrue(requireNotNull(loaded).layout.getValue(SettingsKeys.ENABLED))
    }

    @Test fun corruptConfigurationBlocksStartupUntilRecovered() {
        val disk = Memory("{broken")
        val client = controller(disk)
        val snapshots = mutableListOf<HostConfiguration>()
        client.initialize(snapshots::add)
        assertTrue(snapshots.isEmpty())
        assertEquals("{broken", disk.raw)

        disk.raw = HostConfiguration().encode()
        client.refresh()
        assertEquals(listOf(HostConfiguration()), snapshots)
    }
}

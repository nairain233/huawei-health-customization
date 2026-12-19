package love.nairain.huawei

import android.content.ContextWrapper
import android.widget.LinearLayout
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.longClick
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import love.nairain.huawei.hook.feature.HomeMoreLongPress
import love.nairain.huawei.settings.HostRestarter
import love.nairain.huawei.settings.HostSettingsController
import love.nairain.huawei.settings.HostSettingsDialog
import love.nairain.huawei.settings.HostSettingsPageState
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class HomeMoreEntryTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun longPressOpensSettings() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val base = instrumentation.targetContext
        val directory = File(base.cacheDir, "settings-" + UUID.randomUUID())
        val context = object : ContextWrapper(base) { override fun getNoBackupFilesDir() = directory }
        val client = HostSettingsController(context) { fail(it) }
        val loaded = CountDownLatch(1)
        instrumentation.runOnMainSync { client.initialize { loaded.countDown() } }
        assertTrue(loaded.await(5, TimeUnit.SECONDS))
        val restarter = HostRestarter("com.huawei.health", { "com.huawei.health" }, { client.canRestart },
            { error("测试不应启动宿主") }, { error("测试不应结束进程") }, { fail(it) })

        ActivityScenario.launch(TestHostActivity::class.java).use { scenario ->
            val binding = HomeMoreLongPress()
            val buttonId = android.view.View.generateViewId()
            lateinit var dialog: HostSettingsDialog
            scenario.onActivity { activity ->
                val button = LinearLayout(activity).apply { id = buttonId }
                activity.setContentView(button)
                dialog = HostSettingsDialog(activity, base.resources, client, HostSettingsPageState(), restarter,
                    failed = { throw AssertionError(it) })
                binding.bind(button) { dialog.show() }
            }
            try {
                onView(withId(buttonId)).perform(longClick())
                compose.onNodeWithText(base.getString(R.string.settings_title)).assertIsDisplayed()
            } finally {
                scenario.onActivity { binding.close(); dialog.dispose() }
            }
        }
    }
}

package me.rerere.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Profiles startup, a streamed reply from [MockOpenAIServer] and chat scrolling.
 * Requires androidx.benchmark 1.2.0+ and API 33+ (API 28+ on rooted devices).
 *
 * Apply `git apply app/baselineprofile/mock-provider.patch` before a fresh install.
 * Run `./gradlew :app:generateReleaseBaselineProfile`, then undo the patch with
 * `git apply -R app/baselineprofile/mock-provider.patch`. Commit only the profiles.
 * Compare cold starts with [StartupBenchmarks].
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() {
        val server = MockOpenAIServer().apply { start() }
        try {
            collect()
        } finally {
            server.stop()
        }
    }

    private fun collect() {
        var sentCount = 0
        rule.collect(
            packageName = InstrumentationRegistry.getArguments().getString("targetAppId")
                ?: throw Exception("targetAppId not passed as instrumentation runner arg"),

            // See: https://d.android.com/topic/performance/baselineprofiles/dex-layout-optimizations
            includeInStartupProfile = true
        ) {
            pressHome()
            startActivityAndWait()

            // 等待聊天输入框出现（testTag 通过 testTagsAsResourceId 暴露为 resource-id）
            val input = checkNotNull(device.wait(Until.findObject(By.res("chat_input")), 5_000)) {
                "chat input not found"
            }

            // 点击输入框并输入一条 Markdown 文本（覆盖 Markdown / 代码块渲染路径）
            input.click()
            input.text = """
                # Hello RikkaHub

                这是一段 **Markdown** 文本，包含 *斜体*、`行内代码` 和列表：

                - 第一项
                - 第二项
                - [链接](https://github.com)

                > 引用块示例

                ```kotlin
                fun main() {
                    println("Hello, world!")
                }
                ```
            """.trimIndent()
            device.waitForIdle()

            // 发送后等 mock 接口的回复流式渲染完，覆盖生成、思考块、Markdown、表格、公式和代码高亮路径
            checkNotNull(device.wait(Until.findObject(By.res("chat_send_button")), 3_000)) {
                "send button not found"
            }.click()
            sentCount++
            checkNotNull(
                device.wait(Until.findObject(By.textContains("${MockOpenAIServer.REPLY_MARKER} $sentCount")), 20_000)
            ) {
                "reply $sentCount not rendered, check that mock-provider.patch is applied"
            }
            device.waitForIdle()

            // 在消息列表上来回滑动，覆盖长列表滚动
            device.findObject(By.scrollable(true))?.let { list ->
                list.fling(Direction.UP)
                device.waitForIdle()
                list.fling(Direction.DOWN)
                device.waitForIdle()
            }
        }
    }
}

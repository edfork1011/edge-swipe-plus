package me.edfork.ohoplus.core.shell

import me.edfork.ohoplus.core.model.ShellCommandPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellFluidFormatterTest {

    @Test
    fun formatRunningAppliesDefaultsSubstitutesNameAndStaysUntilFinished() {
        val preset = ShellCommandPreset(
            id = "clip_push",
            name = "推送剪贴板",
            command = "\n  /data/adb/workspace/bin/workspaced clip push --peer desktop\n",
            useRoot = true,
            timeoutMs = 8_000,
            fluidCloudEnabled = true,
        )

        val defaultModel = ShellFluidFormatter.formatRunning(preset)
        assertEquals(ShellFluidPhase.PROGRESS, defaultModel.phase)
        assertEquals("执行中", defaultModel.capsuleText)
        assertEquals("正在执行 推送剪贴板", defaultModel.title)
        assertTrue(defaultModel.detail.contains("workspaced clip push"))
        assertEquals(0L, defaultModel.autoDismissMs)
        assertEquals(30_000L, defaultModel.staleTimeoutMs)

        val customPreset = preset.copy(
            timeoutMs = 40_000,
            fluidRunningCapsule = "推送中",
            fluidRunningTitle = "{name} 进行中",
            fluidRunningDetail = "正在发送手机剪贴板到电脑…",
        )
        val customModel = ShellFluidFormatter.formatRunning(customPreset)
        assertEquals("推送中", customModel.capsuleText)
        assertEquals("推送剪贴板 进行中", customModel.title)
        assertEquals("正在发送手机剪贴板到电脑…", customModel.detail)
        assertEquals(0L, customModel.autoDismissMs)
        assertEquals(55_000L, customModel.staleTimeoutMs)
    }

    @Test
    fun formatResultExpandsOutputVariablesHandlesTimeoutAndSetsThreeSecondDismiss() {
        assertEquals(3_000L, ShellFluidFormatter.DONE_DISMISS_MS)
        assertEquals(3_000L, ShellFluidFormatter.ERROR_DISMISS_MS)

        val preset = ShellCommandPreset(
            id = "clip_pull",
            name = "拉取剪贴板",
            command = "workspaced clip pull",
            useRoot = true,
            fluidCloudEnabled = true,
            fluidDoneCapsule = "已拉取",
            fluidDoneTitle = "{name}完成 ({durationMs}ms)",
            fluidDoneDetail = "内容：{output}",
            fluidErrorCapsule = "拉取失败",
            fluidErrorTitle = "{name}失败 (exit={exitCode})",
            fluidErrorDetail = "{error}",
        )

        val doneModel = ShellFluidFormatter.formatResult(
            preset = preset,
            exitCode = 0,
            stdout = "Line 1\nLine 2\tOK",
            stderr = "",
            timedOut = false,
            durationMs = 142L,
        )
        assertEquals(ShellFluidPhase.DONE, doneModel.phase)
        assertEquals("已拉取", doneModel.capsuleText)
        assertEquals("拉取剪贴板完成 (142ms)", doneModel.title)
        assertEquals("内容：Line 1 Line 2 OK", doneModel.detail)
        assertEquals(3_000L, doneModel.autoDismissMs)

        val errModel = ShellFluidFormatter.formatResult(
            preset = preset,
            exitCode = 1,
            stdout = "",
            stderr = "peer offline\nretry later",
            timedOut = false,
            durationMs = 89L,
        )
        assertEquals(ShellFluidPhase.ERROR, errModel.phase)
        assertEquals("拉取失败", errModel.capsuleText)
        assertEquals("拉取剪贴板失败 (exit=1)", errModel.title)
        assertEquals("peer offline retry later", errModel.detail)
        assertEquals(3_000L, errModel.autoDismissMs)

        val timeoutDefault = ShellFluidFormatter.formatResult(
            preset = ShellCommandPreset(id = "t", name = "同步脚本", command = "sleep 30", fluidCloudEnabled = true),
            exitCode = -1,
            stdout = "",
            stderr = "",
            timedOut = true,
            durationMs = 10_000L,
        )
        assertEquals(ShellFluidPhase.ERROR, timeoutDefault.phase)
        assertEquals("执行超时", timeoutDefault.capsuleText)
        assertEquals("同步脚本 执行超时", timeoutDefault.title)
        assertEquals(3_000L, timeoutDefault.autoDismissMs)

        val longCapsule = ShellFluidFormatter.formatResult(
            preset = preset.copy(fluidDoneCapsule = "这是一个超级无敌长的胶囊标题测试"),
            exitCode = 0,
            stdout = "ok",
            stderr = "",
            timedOut = false,
            durationMs = 12L,
        )
        assertTrue(longCapsule.capsuleText.length <= ShellFluidFormatter.MAX_CAPSULE_CHARS)
        assertTrue(longCapsule.capsuleText.endsWith("…"))
    }
}

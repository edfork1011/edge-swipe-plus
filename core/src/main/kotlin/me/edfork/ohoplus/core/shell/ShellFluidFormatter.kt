package me.edfork.ohoplus.core.shell

import me.edfork.ohoplus.core.model.ShellCommandPreset

enum class ShellFluidPhase {
    PROGRESS,
    DONE,
    ERROR,
    ;

    companion object {
        fun fromName(raw: String?): ShellFluidPhase =
            entries.firstOrNull { it.name == raw } ?: PROGRESS
    }
}

data class ShellFluidRenderModel(
    val phase: ShellFluidPhase,
    val capsuleText: String,
    val title: String,
    val detail: String,
    val autoDismissMs: Long,
    val staleTimeoutMs: Long = 0L,
)

object ShellFluidContract {
    const val AUTHORITY = "me.edfork.ohoplus.fluidcloud"
    const val METHOD_POST = "post"
    const val METHOD_DISMISS = "dismiss"
    const val METHOD_STATUS = "status"

    const val KEY_PHASE = "phase"
    const val KEY_CAPSULE = "capsule"
    const val KEY_TITLE = "title"
    const val KEY_DETAIL = "detail"
    const val KEY_AUTO_DISMISS_MS = "auto_dismiss_ms"
    const val KEY_STALE_TIMEOUT_MS = "stale_timeout_ms"
    const val KEY_TOKEN = "token"
}

object ShellFluidFormatter {
    const val DONE_DISMISS_MS = 3_000L
    const val ERROR_DISMISS_MS = 3_000L
    const val MAX_CAPSULE_CHARS = 12
    const val MAX_TITLE_CHARS = 60
    const val MAX_DETAIL_CHARS = 160

    fun formatRunning(preset: ShellCommandPreset): ShellFluidRenderModel {
        val replacements = mapOf("{name}" to preset.name)
        val defaultDetail = preset.command
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?: "正在执行自定义指令…"

        val capsule = resolveText(
            template = preset.fluidRunningCapsule,
            replacements = replacements,
            fallback = "执行中",
            maxChars = MAX_CAPSULE_CHARS,
        )
        val title = resolveText(
            template = preset.fluidRunningTitle,
            replacements = replacements,
            fallback = "正在执行 ${preset.name}",
            maxChars = MAX_TITLE_CHARS,
        )
        val detail = resolveText(
            template = preset.fluidRunningDetail,
            replacements = replacements,
            fallback = defaultDetail,
            maxChars = MAX_DETAIL_CHARS,
        )
        val staleTimeoutMs = (preset.timeoutMs.coerceIn(500, 60_000).toLong() + 15_000L)
            .coerceAtLeast(30_000L)

        return ShellFluidRenderModel(
            phase = ShellFluidPhase.PROGRESS,
            capsuleText = capsule,
            title = title,
            detail = detail,
            autoDismissMs = 0L,
            staleTimeoutMs = staleTimeoutMs,
        )
    }

    fun formatResult(
        preset: ShellCommandPreset,
        exitCode: Int,
        stdout: String,
        stderr: String,
        timedOut: Boolean,
        durationMs: Long,
    ): ShellFluidRenderModel {
        val succeeded = !timedOut && exitCode == 0
        val cleanStdout = sanitizeLine(stdout)
        val cleanStderr = sanitizeLine(stderr)
        val primaryOutput = cleanStdout
            .ifEmpty { cleanStderr }
            .ifEmpty { if (succeeded) "执行成功 (${durationMs}ms)" else "exit=$exitCode" }
        val primaryError = when {
            timedOut -> cleanStderr.ifEmpty { "执行超时 (${durationMs}ms)" }
            cleanStderr.isNotEmpty() -> cleanStderr
            cleanStdout.isNotEmpty() -> cleanStdout
            else -> "退出码 $exitCode (${durationMs}ms)"
        }

        val replacements = mapOf(
            "{name}" to preset.name,
            "{stdout}" to cleanStdout,
            "{stderr}" to cleanStderr,
            "{output}" to primaryOutput,
            "{error}" to primaryError,
            "{exitCode}" to exitCode.toString(),
            "{durationMs}" to durationMs.toString(),
        )

        val capsuleTemplate = if (succeeded) preset.fluidDoneCapsule else preset.fluidErrorCapsule
        val titleTemplate = if (succeeded) preset.fluidDoneTitle else preset.fluidErrorTitle
        val detailTemplate = if (succeeded) preset.fluidDoneDetail else preset.fluidErrorDetail

        val fallbackCapsule = when {
            succeeded -> "已完成"
            timedOut -> "执行超时"
            else -> "执行失败"
        }
        val fallbackTitle = when {
            succeeded -> "${preset.name} 已完成"
            timedOut -> "${preset.name} 执行超时"
            else -> "${preset.name} 执行失败"
        }
        val fallbackDetail = if (succeeded) primaryOutput else primaryError

        return ShellFluidRenderModel(
            phase = if (succeeded) ShellFluidPhase.DONE else ShellFluidPhase.ERROR,
            capsuleText = resolveText(capsuleTemplate, replacements, fallbackCapsule, MAX_CAPSULE_CHARS),
            title = resolveText(titleTemplate, replacements, fallbackTitle, MAX_TITLE_CHARS),
            detail = resolveText(detailTemplate, replacements, fallbackDetail, MAX_DETAIL_CHARS),
            autoDismissMs = if (succeeded) DONE_DISMISS_MS else ERROR_DISMISS_MS,
            staleTimeoutMs = 0L,
        )
    }

    private fun resolveText(
        template: String,
        replacements: Map<String, String>,
        fallback: String,
        maxChars: Int,
    ): String {
        val expanded = sanitizeLine(expandTemplate(template, replacements))
        val effective = expanded.ifBlank { sanitizeLine(fallback) }
        return clip(effective, maxChars)
    }

    private fun expandTemplate(template: String, replacements: Map<String, String>): String {
        if (template.isEmpty()) return ""
        var out = template
        for ((key, value) in replacements) {
            if (key in out) {
                out = out.replace(key, value)
            }
        }
        return out
    }

    private fun sanitizeLine(raw: String): String =
        raw.replace('\r', ' ')
            .replace('\n', ' ')
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()

    private fun clip(raw: String, maxChars: Int): String {
        if (raw.length <= maxChars) return raw
        return raw.take((maxChars - 1).coerceAtLeast(1)) + "…"
    }

    private val MULTI_SPACE_REGEX = Regex("\\s+")
}

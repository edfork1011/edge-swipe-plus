package me.edfork.ohoplus.service

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import com.topjohnwu.superuser.Shell
import me.edfork.ohoplus.ipc.IShellExecService
import java.io.InputStream
import java.util.Collections
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class ShellExecService : Service() {

    private val workerPool: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "OhoShellExec").apply { isDaemon = true }
    }

    private val binder = object : IShellExecService.Stub() {
        override fun execute(command: String, useRoot: Boolean, timeoutMs: Int): Bundle {
            if (!isAuthorizedCaller()) {
                throw SecurityException("Unauthorized caller UID=${Binder.getCallingUid()}")
            }
            val safeTimeoutMs = timeoutMs.coerceIn(500, 60_000)
            val startMs = SystemClock.elapsedRealtime()
            val result = if (useRoot) {
                executeRoot(command, safeTimeoutMs)
            } else {
                executeUnprivileged(command, safeTimeoutMs)
            }
            result.putLong("durationMs", SystemClock.elapsedRealtime() - startMs)
            return result
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        workerPool.shutdownNow()
        super.onDestroy()
    }

    private fun isAuthorizedCaller(): Boolean {
        val callingUid = Binder.getCallingUid()
        if (callingUid == Process.myUid() || callingUid == Process.SYSTEM_UID) {
            return true
        }
        val sysUiUid = runCatching {
            packageManager.getPackageUid("com.android.systemui", 0)
        }.getOrDefault(-1)
        return sysUiUid != -1 && callingUid == sysUiUid
    }

    private fun executeRoot(command: String, timeoutMs: Int): Bundle {
        var shell: Shell? = null
        return try {
            val builtShell = runCatching {
                Shell.Builder.create()
                    .setFlags(Shell.FLAG_MOUNT_MASTER)
                    .setTimeout(5)
                    .build()
            }.getOrElse { tr ->
                return resultBundle(
                    exitCode = 126,
                    stdout = "",
                    stderr = "Root shell unavailable: ${tr.message ?: tr.javaClass.simpleName}",
                    timedOut = false,
                )
            }
            shell = builtShell
            if (!builtShell.isRoot) {
                return resultBundle(
                    exitCode = 126,
                    stdout = "",
                    stderr = "Root access not granted",
                    timedOut = false,
                )
            }

            val stdout = Collections.synchronizedList(mutableListOf<String>())
            val stderr = Collections.synchronizedList(mutableListOf<String>())
            val future = workerPool.submit(
                Callable {
                    builtShell.newJob()
                        .add(command)
                        .to(stdout, stderr)
                        .exec()
                },
            )
            try {
                val res = future.get(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                resultBundle(
                    exitCode = res.code,
                    stdout = truncateOutput(stdout.joinToString("\n")),
                    stderr = truncateOutput(stderr.joinToString("\n")),
                    timedOut = false,
                )
            } catch (_: TimeoutException) {
                future.cancel(true)
                runCatching { builtShell.close() }
                resultBundle(
                    exitCode = -1,
                    stdout = truncateOutput(stdout.joinToString("\n")),
                    stderr = "Root command timed out after ${timeoutMs}ms",
                    timedOut = true,
                )
            } catch (tr: Throwable) {
                resultBundle(
                    exitCode = -1,
                    stdout = truncateOutput(stdout.joinToString("\n")),
                    stderr = truncateOutput(tr.cause?.message ?: tr.message ?: tr.javaClass.simpleName),
                    timedOut = false,
                )
            }
        } finally {
            runCatching { shell?.close() }
        }
    }

    private fun executeUnprivileged(command: String, timeoutMs: Int): Bundle {
        val process = runCatching {
            ProcessBuilder("/system/bin/sh", "-c", command).start()
        }.getOrElse { tr ->
            return resultBundle(
                exitCode = -1,
                stdout = "",
                stderr = "Failed to start shell: ${tr.message ?: tr.javaClass.simpleName}",
                timedOut = false,
            )
        }

        val outFuture = workerPool.submit(Callable { readBoundedStream(process.inputStream) })
        val errFuture = workerPool.submit(Callable { readBoundedStream(process.errorStream) })

        val finished = process.waitFor(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
        if (!finished) {
            process.destroyForcibly()
            val partialOut = runCatching { outFuture.get(200, TimeUnit.MILLISECONDS) }.getOrDefault("")
            return resultBundle(
                exitCode = -1,
                stdout = truncateOutput(partialOut),
                stderr = "Command timed out after ${timeoutMs}ms",
                timedOut = true,
            )
        }

        val stdout = runCatching { outFuture.get(1_000, TimeUnit.MILLISECONDS) }.getOrDefault("")
        val stderr = runCatching { errFuture.get(1_000, TimeUnit.MILLISECONDS) }.getOrDefault("")
        return resultBundle(
            exitCode = process.exitValue(),
            stdout = truncateOutput(stdout.trimEnd()),
            stderr = truncateOutput(stderr.trimEnd()),
            timedOut = false,
        )
    }

    private fun readBoundedStream(stream: InputStream): String {
        val sb = StringBuilder()
        val buf = CharArray(1024)
        stream.bufferedReader().use { reader ->
            while (true) {
                val n = reader.read(buf)
                if (n < 0) break
                val remaining = (MAX_OUTPUT_CHARS + 256) - sb.length
                if (remaining > 0) {
                    sb.append(buf, 0, minOf(n, remaining))
                }
            }
        }
        return sb.toString()
    }

    private fun truncateOutput(raw: String): String {
        if (raw.length <= MAX_OUTPUT_CHARS) return raw
        return raw.take(MAX_OUTPUT_CHARS) + "\n...(truncated)"
    }

    private fun resultBundle(
        exitCode: Int,
        stdout: String,
        stderr: String,
        timedOut: Boolean,
    ): Bundle = Bundle().apply {
        putInt("exitCode", exitCode)
        putString("stdout", stdout)
        putString("stderr", stderr)
        putBoolean("timedOut", timedOut)
    }

    companion object {
        private const val MAX_OUTPUT_CHARS = 4096
    }
}

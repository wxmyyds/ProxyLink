package io.github.wxmyyds.proxylink

import android.content.Context
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class ModuleController(context: Context) {
    private val apk = context.applicationInfo.sourceDir

    companion object {
        private const val SU = "/system/bin/su"
        private const val ART = "/system/bin/app_process"

        // KernelSU sucompat exposes the exact virtual path only to allowlisted UIDs. A real su
        // (including managers which might prompt) also resolves at the equivalent path: reject it.
        val preauthorized: Boolean by lazy {
            try {
                val info = Os.stat(SU)
                if (info.st_uid != 0 || !OsConstants.S_ISREG(info.st_mode) || !Os.access(SU, OsConstants.X_OK)) false
                else try {
                    Os.stat("/system/bin/./su")
                    false
                } catch (e: ErrnoException) { e.errno == OsConstants.ENOENT }
            } catch (_: Exception) { false }
        }
    }

    suspend fun readRules(port: Int): RuleFile = rules(port, null)

    suspend fun writeRules(port: Int, revision: String, lines: List<String>): RuleFile =
        rules(port, RuleFile(revision, lines))

    private suspend fun rules(port: Int, draft: RuleFile?): RuleFile = withContext(Dispatchers.IO) {
        val body = exchange(RuleProtocol.request(port, draft), rules = true)
        val result = RuleProtocol.decode(body, 26)
        if (draft != null && result.lines != draft.lines) throw WriteRejected(26)
        result
    }

    private suspend fun exchange(request: ByteArray, rules: Boolean): String {
        if (!preauthorized) throw WriteRejected(23)
        // KernelSU forwards argv after the UID. Select ART as the fallback executable too:
        // older implementations must never interpret the request on stdin as shell commands.
        val process = try {
            ProcessBuilder(SU, "-s", ART, "0", ART, "/system/bin", SubscriptionWriter::class.java.name)
                .apply { environment()["CLASSPATH"] = apk }.start()
        } catch (_: IOException) {
            throw WriteRejected(23)
        } catch (_: SecurityException) {
            throw WriteRejected(23)
        }
        return moduleExchange(process, request, rules)
    }

    suspend fun addSubscription(draft: SubscriptionDraft, port: Int): String? = withContext(Dispatchers.IO) {
        val request = SubscriptionRequest.from(draft, port) ?: return@withContext "请检查订阅名称和地址"
        val code = try {
            exchange(request.encode(), rules = false)
            0
        } catch (e: WriteRejected) { e.status }
        when (code) {
            0 -> null
            20 -> "订阅名称与代理组或已有订阅重复，或地址已存在"
            21 -> "现有配置不兼容，未写入"
            22 -> "配置已更改，请重新核对后再保存"
            23 -> "模块不可用或配置文件无法安全写入"
            24 -> "请检查订阅名称和地址"
            25 -> "模块控制器地址与当前后端不匹配"
            else -> "写入未确认，请核对 KernelSU 授权与模块配置，勿重复提交"
        }
    }
}

// Drain both pipes while writing and waiting. Destroy *before* joining blocked pipe workers
// on timeout/cancellation; thread interruption alone cannot unblock native pipe reads/writes.
internal suspend fun moduleExchange(process: Process, request: ByteArray, rules: Boolean): String = try {
    coroutineScope {
        try {
            val output = async(Dispatchers.IO) {
                process.inputStream.readBounded(if (rules) RULE_WIRE_LIMIT else 64, 26)
            }
            val errors = async(Dispatchers.IO) {
                val buffer = ByteArray(8192)
                var remaining = CONFIG_LIMIT
                while (true) {
                    val n = process.errorStream.read(buffer)
                    if (n < 0) break
                    remaining -= n
                    if (remaining < 0) throw WriteRejected(26)
                }
            }
            val input = async(Dispatchers.IO) { process.outputStream.use { it.write(request) } }
            withTimeoutOrNull(10_000) {
                val code = runInterruptible(Dispatchers.IO) { process.waitFor() }
                input.await()
                errors.await()
                val reply = output.await()
                val receipt = "proxylink:$code\n"
                if (!reply.startsWith(receipt) || ((!rules || code != 0) && reply != receipt)) throw WriteRejected(26)
                if (code != 0) {
                    val expected = code in 21..26 || (!rules && code == 20)
                    throw WriteRejected(if (expected) code else 26)
                }
                reply.removePrefix(receipt)
            } ?: throw WriteRejected(26)
        } finally {
            if (process.isAlive) process.destroyForcibly()
            runCatching { process.outputStream.close() }
            runCatching { process.inputStream.close() }
            runCatching { process.errorStream.close() }
        }
    }
} catch (_: IOException) {
    throw WriteRejected(26)
}

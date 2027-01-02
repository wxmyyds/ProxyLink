package io.github.wxmyyds.proxylink

import android.content.Context
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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

    suspend fun addSubscription(draft: SubscriptionDraft, port: Int): String? = withContext(Dispatchers.IO) {
        val request = SubscriptionRequest.from(draft, port) ?: return@withContext "请检查订阅名称和地址"
        val code = try {
            // KernelSU forwards argv after the UID. Select ART as the fallback executable too:
            // older implementations must never interpret the request on stdin as shell commands.
            val process = ProcessBuilder(SU, "-s", ART, "0", ART, "/system/bin", SubscriptionWriter::class.java.name)
                .apply { environment()["CLASSPATH"] = apk }.start()
            try {
                process.outputStream.use { it.write(request.encode()) }
                if (!process.waitFor(10, TimeUnit.SECONDS)) null
                else process.exitValue().takeUnless { code ->
                    process.inputStream.bufferedReader().readLine() != "proxylink:$code"
                }
            } finally {
                if (process.isAlive) process.destroyForcibly()
                process.inputStream.close()
                process.errorStream.close()
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        }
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

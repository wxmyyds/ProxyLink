package io.github.wxmyyds.proxylink

import android.content.Context
import android.os.Process
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

// Resolve only the executable installed by PackageManager from this APK. Never accept
// an endpoint from an Intent, a module directory, or writable application storage.
internal class ModuleController(context: Context) {
    private val nativeDir = context.applicationInfo.nativeLibraryDir
    private val endpoint: String? by lazy {
        nativeDir?.let { dir ->
            val file = File(dir, "libproxylink_subscription.so")
            try {
                val info = Os.lstat(file.absolutePath)
                file.absolutePath.takeIf {
                    file.isAbsolute && OsConstants.S_ISREG(info.st_mode) &&
                        (info.st_uid == 0 || info.st_uid == Process.SYSTEM_UID) &&
                        (info.st_mode and (OsConstants.S_IWGRP or OsConstants.S_IWOTH)) == 0 &&
                        file.canExecute() && !file.canWrite()
                }
            } catch (_: ErrnoException) { null } catch (_: SecurityException) { null }
        }
    }
    val installed get() = endpoint != null

    companion object {
        private const val SU = "/system/bin/su"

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

    // Use KernelSU's executable selector, not -c or an interactive shell. The only input to
    // this one-shot native controller is bounded JSON on stdin, never argv or environment.
    suspend fun addSubscription(draft: SubscriptionDraft, port: Int): String? = withContext(Dispatchers.IO) {
        val executable = endpoint ?: return@withContext "当前安装包未提供可用的 ARM64 订阅控制器"
        val address = draft.address ?: return@withContext "请检查订阅地址"
        val request = JSONObject().put("name", draft.name).put("url", address.toString())
            .put("port", port).toString().encodeToByteArray()
        if (request.size > 16384) return@withContext "订阅地址过长"
        val code = try {
            val process = ProcessBuilder(SU, "-s", executable).start()
            try {
                process.outputStream.use { it.write(request) }
                if (!process.waitFor(10, TimeUnit.SECONDS)) null
                else process.exitValue().takeUnless { code ->
                    code == 0 && process.inputStream.bufferedReader().readLine() != "proxylink:added"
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
            20 -> "订阅名称或地址已存在"
            21 -> "现有配置不兼容，未写入"
            22 -> "模块正忙或配置已更改，请稍后核对"
            23 -> "模块不可用或配置文件无法安全写入"
            24 -> "请检查订阅名称和地址"
            25 -> "模块控制器地址与当前后端不匹配"
            else -> "写入未确认，请核对 KernelSU 授权与模块配置，勿重复提交"
        }
    }
}

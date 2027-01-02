package io.github.wxmyyds.proxylink

import android.system.Os
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Paths
import kotlin.system.exitProcess

internal class WriteRejected(val status: Int) : Exception()

// Three newline-free UTF-8 fields, no path, command, or arbitrary configuration payload.
internal class SubscriptionRequest private constructor(val name: String, val url: String, val port: Int) {
    fun encode() = "$port\n$name\n$url".encodeToByteArray()

    companion object {
        fun from(draft: SubscriptionDraft, port: Int): SubscriptionRequest? {
            if (port !in 1..65535 || !draft.validName) return null
            val url = draft.address?.toString() ?: return null
            if (url.encodeToByteArray().size > 4096 || url.contains(PLACEHOLDER) ||
                draft.name.codePoints().anyMatch { Character.getType(it) == Character.FORMAT.toInt() ||
                    Character.getType(it) == Character.SURROGATE.toInt() }) return null
            return SubscriptionRequest(draft.name, url, port)
        }

        fun read(input: InputStream): SubscriptionRequest {
            val buffer = ByteArray(8193)
            var n = 0
            while (n < buffer.size) {
                val count = input.read(buffer, n, buffer.size - n)
                if (count < 0) break
                n += count
            }
            if (n == buffer.size) throw WriteRejected(24)
            val fields = buffer.decodeToString(0, n).split('\n', limit = 4)
            if (fields.size != 3) throw WriteRejected(24)
            val port = fields[0].toIntOrNull() ?: throw WriteRejected(24)
            return from(SubscriptionDraft(fields[1], fields[2]), port)?.takeIf {
                it.url == fields[2] && it.port.toString() == fields[0]
            } ?: throw WriteRejected(24)
        }
    }
}

// Not a manifest component or a service. Only a root process can perform this fixed operation.
internal object SubscriptionWriter {
    @JvmStatic fun main(args: Array<String>) {
        val status = try {
            if (args.isNotEmpty() || Os.geteuid() != 0) throw WriteRejected(23)
            val request = SubscriptionRequest.read(FileInputStream(FileDescriptor.`in`))
            SubscriptionStore(Paths.get("/data/adb"), 0).add(request)
            0
        } catch (e: WriteRejected) {
            e.status
        } catch (_: Throwable) {
            // Never print YAML parser diagnostics, filesystem paths or input data.
            23
        }
        FileOutputStream(FileDescriptor.out).write("proxylink:$status\n".encodeToByteArray())
        exitProcess(status)
    }
}

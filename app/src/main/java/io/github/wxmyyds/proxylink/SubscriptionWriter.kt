package io.github.wxmyyds.proxylink

import android.system.Os
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Paths
import kotlin.system.exitProcess

internal class WriteRejected(val status: Int) : Exception()

internal const val RULE_WIRE_LIMIT = CONFIG_LIMIT + 128 // Receipt, port, digest and count.

internal fun InputStream.readBounded(limit: Int, status: Int): String {
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        if (bytes.size() + count > limit) throw WriteRejected(status)
        bytes.write(buffer, 0, count)
    }
    return try { bytes.toByteArray().decodeToString(throwOnInvalidSequence = true) }
        catch (_: java.nio.charset.CharacterCodingException) { throw WriteRejected(status) }
}

// Three newline-free UTF-8 fields, no path, command, or arbitrary configuration payload.
internal class SubscriptionRequest private constructor(val name: String, val url: String, val port: Int) {
    fun encode() = "$port\n$name\n$url".encodeToByteArray()

    companion object {
        fun from(draft: SubscriptionDraft, port: Int): SubscriptionRequest? {
            if (port !in 1..65535 || !draft.validName) return null
            val url = draft.address?.toString() ?: return null
            if (url.encodeToByteArray().size > 4096) return null
            return SubscriptionRequest(draft.name, url, port)
        }

        fun read(input: InputStream): SubscriptionRequest {
            val fields = input.readBounded(8192, 24).split('\n', limit = 4)
            if (fields.size != 3) throw WriteRejected(24)
            val port = fields[0].toIntOrNull() ?: throw WriteRejected(24)
            return from(SubscriptionDraft(fields[1], fields[2]), port)?.takeIf {
                it.url == fields[2] && it.port.toString() == fields[0]
            } ?: throw WriteRejected(24)
        }
    }
}

// A nonnumeric operation distinguishes rules from the legacy port prefix. Require both
// an exact count (including zero) and a final LF: never accept a truncated last rule.
internal object RuleProtocol {
    private val digest = Regex("[0-9a-f]{64}")

    fun request(port: Int, draft: RuleFile?): ByteArray {
        if (port !in 1..65535) throw WriteRejected(24)
        if (draft == null) return "R\n$port".encodeToByteArray()
        if (!digest.matches(draft.revision)) throw WriteRejected(24)
        checkRuleLines(draft.lines, 24)
        return "W\n$port\n${payload(draft)}".encodeToByteArray()
    }

    private fun payload(file: RuleFile) = buildString {
        append(file.revision).append('\n').append(file.lines.size)
        for (line in file.lines) append('\n').append(line)
        append('\n')
    }

    fun decode(body: String, status: Int): RuleFile {
        if (!body.endsWith('\n')) throw WriteRejected(status)
        val fields = body.dropLast(1).split('\n', limit = RULE_LIMIT + 3)
        if (fields.size < 2 || !digest.matches(fields[0]) || fields[1] != (fields.size - 2).toString()) {
            throw WriteRejected(status)
        }
        val lines = fields.drop(2)
        checkRuleLines(lines, status)
        return RuleFile(fields[0], lines)
    }

    fun execute(input: InputStream, store: SubscriptionStore): String {
        val stream = input.buffered()
        stream.mark(1)
        val first = stream.read()
        stream.reset()
        if (first != 'R'.code && first != 'W'.code) {
            store.add(SubscriptionRequest.read(stream))
            return ""
        }
        val fields = stream.readBounded(RULE_WIRE_LIMIT, 24).split('\n', limit = 3)
        val port = fields.getOrNull(1)?.toIntOrNull() ?: throw WriteRejected(24)
        if (port !in 1..65535 || fields[1] != port.toString()) throw WriteRejected(24)
        val result = when {
            fields[0] == "R" && fields.size == 2 -> store.readRules(port)
            fields[0] == "W" && fields.size == 3 -> store.writeRules(port, decode(fields[2], 24))
            else -> throw WriteRejected(24)
        }
        // A write may already be durable at this point.
        return try { payload(result) } catch (_: Throwable) { throw WriteRejected(26) }
    }
}

// Not a manifest component or a service. Only a root process can perform these fixed operations.
internal object SubscriptionWriter {
    @JvmStatic fun main(args: Array<String>) {
        var body = ""
        val status = try {
            if (args.isNotEmpty() || Os.geteuid() != 0) throw WriteRejected(23)
            body = RuleProtocol.execute(FileInputStream(FileDescriptor.`in`), SubscriptionStore(Paths.get("/data/adb"), 0))
            0
        } catch (e: WriteRejected) {
            e.status
        } catch (_: Throwable) {
            // Never print YAML parser diagnostics, filesystem paths or input data.
            23
        }
        try {
            FileOutputStream(FileDescriptor.out).write("proxylink:$status\n$body".encodeToByteArray())
        } catch (_: Throwable) { exitProcess(26) }
        exitProcess(status)
    }
}

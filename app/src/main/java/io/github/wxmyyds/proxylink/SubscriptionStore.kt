package io.github.wxmyyds.proxylink

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID

// Production supplies only /data/adb and UID 0. The request never chooses a path.
internal class SubscriptionStore(private val adb: Path, private val uid: Int) {
    private val modules = adb.resolve("modules")
    private val module = modules.resolve("proxylink")
    private val data = adb.resolve("proxylink")
    private val config = data.resolve("config.yaml")
    private val providers = data.resolve("proxy_providers")

    private fun attributes(path: Path) = Files.readAttributes(path,
        "unix:uid,mode,nlink,fileKey,size,lastModifiedTime,isRegularFile,isDirectory", NOFOLLOW_LINKS)

    private fun trusted(path: Path, directory: Boolean = false): Map<String, Any> {
        val info = attributes(path)
        val mode = info.getValue("mode") as Int
        // Neither group nor others may write. Reject links, special files and shared inodes.
        val correctType = if (directory) info["isDirectory"] == true
            else info["isRegularFile"] == true && info["nlink"] == 1
        if (!correctType || info["uid"] != uid || (mode and 0x12) != 0 || info["fileKey"] == null) {
            throw WriteRejected(23)
        }
        return info
    }

    private fun absent(path: Path): Boolean = try {
        attributes(path)
        false
    } catch (_: NoSuchFileException) { true }

    private fun snapshot(path: Path, limit: Int): Snapshot {
        val info = trusted(path)
        val size = info.getValue("size") as Long
        if (size !in 1L..limit.toLong()) throw WriteRejected(21)
        val bytes = ByteBuffer.allocate(size.toInt() + 1)
        FileChannel.open(path, READ, NOFOLLOW_LINKS).use { channel ->
            while (bytes.hasRemaining() && channel.read(bytes) > 0) { /* bounded read */ }
        }
        if (bytes.position().toLong() != size || trusted(path) != info) throw WriteRejected(22)
        val text = try { bytes.array().decodeToString(0, bytes.position(), throwOnInvalidSequence = true) }
            catch (_: java.nio.charset.CharacterCodingException) { throw WriteRejected(21) }
        return Snapshot(info, text)
    }

    private fun enabled(): Any {
        if (!Files.isDirectory(adb.parent, NOFOLLOW_LINKS)) throw WriteRejected(23)
        trusted(adb, true)
        trusted(modules, true)
        trusted(module, true)
        if (!absent(module.resolve("disable")) || !absent(module.resolve("remove"))) throw WriteRejected(23)
        val ids = snapshot(module.resolve("module.prop"), 16384).text.lineSequence()
            .filter { '=' in it && it.substringBefore('=').trim() == "id" }.map { it.substringAfter('=').trim() }
        if (ids.singleOrNull() != "proxylink") throw WriteRejected(23)
        val info = trusted(data, true)
        if (((info.getValue("mode") as Int) and 0x1ff) != 0x1c0) throw WriteRejected(23) // 0700
        return info.getValue("fileKey")
    }

    internal class Snapshot(val info: Map<String, Any>, val text: String)
    internal class Original(val directory: Any, val snapshot: Snapshot)

    internal fun load() = Original(enabled(), snapshot(config, CONFIG_LIMIT))

    fun add(request: SubscriptionRequest) = save(load(), request)

    internal fun save(original: Original, request: SubscriptionRequest) {
        val cache = "./proxy_providers/proxylink-${UUID.randomUUID()}.yaml"
        publish(original, addProvider(original.snapshot.text, request, cache), cache)
    }

    fun readRules(port: Int): RuleFile = RuleStorage(load().snapshot.text, port).file

    fun writeRules(port: Int, draft: RuleFile): RuleFile {
        val original = load()
        val source = original.snapshot.text
        if (ruleRevision(source) != draft.revision) throw WriteRejected(22)
        val result = RuleStorage(source, port).replace(draft.lines)
        val checked = RuleStorage(result, port).file
        compatible(checked.lines == draft.lines)
        publish(original, result)
        return checked
    }

    private fun publish(original: Original, text: String, cache: String? = null) {
        val privateMode = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
        if (enabled() != original.directory) throw WriteRejected(22)
        val stage = Files.createTempFile(data, ".subscription-", ".tmp", privateMode)
        var published = false
        try {
            FileChannel.open(stage, WRITE, NOFOLLOW_LINKS).use { file ->
                val bytes = ByteBuffer.wrap(text.encodeToByteArray())
                while (bytes.hasRemaining()) file.write(bytes)
                file.force(true)
            }
            val staged = snapshot(stage, CONFIG_LIMIT)
            if (staged.text != text || ((staged.info.getValue("mode") as Int) and 0x1ff) != 0x180) {
                throw WriteRejected(23) // 0600
            }
            if (enabled() != original.directory) throw WriteRejected(22)
            if (cache != null && !absent(providers)) {
                trusted(providers, true)
                if (!absent(data.resolve(cache))) throw WriteRejected(23)
            }
            // Optimistic check: atomic rename protects readers, not competing writers. No
            // delete/copy fallback, and never overwrite a later edit in an attempted rollback.
            val latest = snapshot(config, CONFIG_LIMIT)
            if (latest.info != original.snapshot.info || latest.text != original.snapshot.text) throw WriteRejected(22)
            Files.move(stage, config, ATOMIC_MOVE)
            published = true
            FileChannel.open(data, READ, NOFOLLOW_LINKS).use { it.force(true) }
            val committed = snapshot(config, CONFIG_LIMIT)
            check(committed.info == staged.info && committed.text == text)
        } catch (e: Exception) {
            if (published) throw WriteRejected(26) // Outcome uncertain, never re-submit automatically.
            throw e
        } finally {
            if (!published) Files.deleteIfExists(stage)
        }
    }
}

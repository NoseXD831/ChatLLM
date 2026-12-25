package me.rerere.ai.provider

import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private val metadataName = Regex("litert-([0-9a-f]{64})[.]model")

internal fun importedWeights(dir: File): List<LiteWeights> = dir.listFiles().orEmpty().mapNotNull { meta ->
    val sha = metadataName.matchEntire(meta.name)?.groupValues?.get(1) ?: return@mapNotNull null
    runCatching {
        val (length, label) = meta.readLines()
        externalWeight(label, length.toLong(), sha).takeIf { it.installed(dir) }
    }.getOrNull()
}.sortedBy { it.label }

private fun externalWeight(label: String, bytes: Long, sha: String) = LiteWeights(
    label, "", "", "$sha.litertlm", bytes, sha, heavy = bytes >= 2_000_000_000L
)

internal fun LiteWeights.metadata(dir: File) = File(dir, "litert-$sha.model")

internal suspend fun importWeight(
    dir: File,
    name: String,
    input: InputStream,
    progress: (Long) -> Unit,
    probe: suspend (File, LiteWeights) -> Unit,
): LiteWeights {
    require(name.endsWith(".litertlm", ignoreCase = true))
    val label = name.dropLast(9).replace(Regex("[^\\p{L}\\p{N} ._+-]"), "_").trim().take(80)
    require(label.isNotBlank())
    val stream = DataInputStream(input)
    val header = ByteArray(32)
    stream.readFully(header)
    require(header.copyOfRange(0, 8).decodeToString() == "LITERTLM")
    val headerEnd = java.lang.Long.reverseBytes(java.nio.ByteBuffer.wrap(header).getLong(24))
    val limit = dir.usableSpace - 64_000_000L
    require(headerEnd > 32)
    check(headerEnd < limit)
    val temp = File.createTempFile("import-", ".litertlm", dir)
    try {
        val digest = MessageDigest.getInstance("SHA-256")
        var length = 32L
        temp.outputStream().use { out ->
            out.write(header)
            digest.update(header)
            val buf = ByteArray(256 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = stream.read(buf)
                if (count < 0) break
                length += count
                check(length <= limit)
                out.write(buf, 0, count)
                digest.update(buf, 0, count)
                progress(length)
            }
        }
        require(headerEnd < length)
        val sha = digest.digest().toHexString()
        val existing = LiteWeights.all(dir).firstOrNull { it.sha == sha }
        if (existing != null && existing.installed(dir)) return existing
        val weight = existing ?: externalWeight(label, length, sha)
        require(weight.bytes == length)
        // The catalog reads the metadata file, so validate the temporary model first.
        probe(temp, weight)
        currentCoroutineContext().ensureActive()
        val target = weight.file(dir)
        check(temp.renameTo(target))
        if (weight.custom) {
            try {
                weight.metadata(dir).writeText("$length\n$label")
            } catch (e: Exception) {
                target.delete()
                throw e
            }
        }
        return weight
    } finally {
        temp.delete()
    }
}

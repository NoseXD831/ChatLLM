package me.rerere.ai.provider

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import kotlin.uuid.Uuid

val liteId = Uuid.parse("cf85762a-be31-484c-bf9c-7a29cc382d2c")

object LiteWeights {
    const val name = "Qwen3-0.6B · INT4 · LiteRT-LM"
    const val bytes = 343490560L
    const val url = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/8d42ab5f1db14cad987fac57aeb17d070f9e180d/Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm"
    private const val sha = "bf1aba9ce8d963124407353c6aa4cbf72eba78db21ae133de983eac672ce83e0"
    fun model() = Model(modelId=name, displayName=name, abilities=emptyList(), contextLength=4096)
    fun file(dir: File) = File(dir, "qwen3-$sha.litertlm")
    fun install(dir: File, input: InputStream, progress: (Int) -> Unit) {
        check(dir.usableSpace > bytes + 64_000_000)
        verifiedCopy(input, file(dir), bytes, sha, progress)
    }
}

internal fun verifiedCopy(input: InputStream, target: File, size: Long, sha: String, progress: (Int) -> Unit) {
    val temp = File.createTempFile("lite-", ".part", target.parentFile)
    try {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(128 * 1024)
        var count = 0L
        temp.outputStream().use { out ->
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                count += n
                require(count <= size)
                hash.update(buffer, 0, n)
                out.write(buffer, 0, n)
                progress((count * 100 / size).toInt())
            }
        }
        require(count == size && hash.digest().toHexString() == sha)
        check(!target.exists() && temp.renameTo(target))
    } finally {
        temp.delete()
    }
}

package me.rerere.ai.provider

import me.rerere.ai.core.ReasoningLevel
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import kotlin.uuid.Uuid

val liteId = Uuid.parse("cf85762a-be31-484c-bf9c-7a29cc382d2c")

enum class LiteThinking { NONE, OPTIONAL, ALWAYS }

data class LiteWeights(
    val label: String,
    val repo: String,
    val revision: String,
    val filename: String,
    val bytes: Long,
    val sha: String,
    val thinking: LiteThinking = LiteThinking.NONE,
    val gated: Boolean = false,
    val heavy: Boolean = false,
    val vision: Boolean = false,
) {
    companion object {
        val QWEN_SMALL = LiteWeights("Qwen3-0.6B · INT4", "Qwen3-0.6B", "8d42ab5f1db14cad987fac57aeb17d070f9e180d",
            "Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm", 343490560L,
            "bf1aba9ce8d963124407353c6aa4cbf72eba78db21ae133de983eac672ce83e0", LiteThinking.OPTIONAL)
        val QWEN_17_Q4 = LiteWeights("Qwen3-1.7B · INT4", "Qwen3-1.7B", "3e71fdc616e563401dead2e0992fbf39c79390f6",
            "Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm", 977184032L,
            "2a72330b504a6596d53a2c00923c57173b10f1b83e6a541213ffec08d1fc5de8", LiteThinking.OPTIONAL)
        val QWEN_17_Q8 = LiteWeights("Qwen3-1.7B · INT8", "Qwen3-1.7B", "3e71fdc616e563401dead2e0992fbf39c79390f6",
            "Qwen3_1.7B.litertlm", 1754890240L,
            "e40599625f3e446d6522674586a40566d6a3a117af608f6e9ea46ac86d326461", LiteThinking.OPTIONAL)
        val GEMMA_3 = LiteWeights("Gemma 3 1B · INT4", "Gemma3-1B-IT", "a9bd85643f05cdb1e5cd5af7ba4e74b0e8210ca0",
            "Gemma3-1B-IT_multi-prefill-seq_q4_ekv4096.litertlm", 584417280L,
            "1325ae366d31950f137c9c357b9fa89448b176d76998180c08ceaca78bba98be", gated = true)
        val MINI = LiteWeights("MiniCPM5-1B · INT4/8", "MiniCPM5-1B", "4f39a7a6864dd0cc1ed9361b4ae51e7acd46d86c",
            "minicpm_wi4b32_wi8_afp32.litertlm", 792619648L,
            "ee1b70697ef583c46d26df5772055946d4ca2a9a80b059149bb51f4ab9646863", LiteThinking.OPTIONAL)
        val QWEN_25 = LiteWeights("Qwen2.5-1.5B Instruct · INT8", "Qwen2.5-1.5B-Instruct", "60257f9f1d00ca1f24cc5ce3b829b4139be1ca2b",
            "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm", 1597922856L,
            "c4a9b7289365ab80fe599b844b77ad253eb3c53fb0e5d963d699146a6f01255e")
        val DEEPSEEK = LiteWeights("DeepSeek R1 Distill Qwen 1.5B · INT8", "DeepSeek-R1-Distill-Qwen-1.5B", "1e4af2ff557cbb7b7ff12ff4b0a7a1fac1f126a5",
            "DeepSeek-R1-Distill-Qwen-1.5B_multi-prefill-seq_q8_ekv4096.litertlm", 1833451520L,
            "69b35f01759eed765641ab4af589bbe98131fd2825662a086d9037409b8c1295", LiteThinking.ALWAYS)
        val QWEN_4B = LiteWeights("Qwen3-4B Thinking · INT4", "Qwen3-4B-Thinking-2507", "ac65bc03b1ad96f1a79bf5be013f4ab97b01ba44",
            "Qwen3_4b_thinking_dynamic_wi4b32_afp32.litertlm", 2274213888L,
            "7552c685cecd29145f92e7ba3b0f075eecdc5d2c5c15f45fda1e7bc9bda7d183", LiteThinking.ALWAYS, heavy = true)
        val GEMMA_4 = LiteWeights("Gemma 4 E2B", "gemma-4-E2B-it-litert-lm", "c6a1202a829ddd234650c1adaebfa7215c935c8b",
            "gemma-4-E2B-it.litertlm", 2481831936L,
            "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415", heavy = true, vision = true)
        val entries = listOf(QWEN_SMALL, QWEN_17_Q4, QWEN_17_Q8, GEMMA_3, MINI, QWEN_25, DEEPSEEK, QWEN_4B, GEMMA_4)
        fun all(dir: File) = (entries + importedWeights(dir)).map { entry ->
            val vision = entry.visionProfile(dir).tokens > 0
            if (vision == entry.vision) entry else entry.copy(vision = vision)
        }
    }

    val custom get() = repo.isEmpty()
    val id get() = if (custom) "litert-$sha" else "$label · LiteRT-LM"
    val page get() = "https://huggingface.co/litert-community/$repo"
    val url get() = "$page/resolve/$revision/$filename"
    val abilities get() = buildList {
        add(ModelAbility.TOOL)
        if (thinking == LiteThinking.OPTIONAL) add(ModelAbility.REASONING)
    }

    val inputs get() = if (vision) listOf(Modality.TEXT, Modality.IMAGE) else listOf(Modality.TEXT)

    fun model() = Model(
        inputModalities = inputs,
        modelId = id,
        displayName = if (custom) "$label · LiteRT-LM" else id,
        abilities = abilities,
        contextLength = 4096
    )

    fun file(dir: File) = File(dir, if (sha == QWEN_SMALL.sha) "qwen3-$sha.litertlm" else "$sha.litertlm")
    fun installed(dir: File) = file(dir).length() == bytes
    fun thinks(level: me.rerere.ai.core.ReasoningLevel) =
        thinking == LiteThinking.ALWAYS || (thinking == LiteThinking.OPTIONAL && level.isEnabled)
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

// LiteRT uses -1 for its default. Reserve at least a quarter of short outputs for the answer.
internal fun ReasoningLevel.liteBudget(outputLimit: Int): Int {
    val target = when (this) {
        ReasoningLevel.OFF, ReasoningLevel.AUTO -> return -1
        ReasoningLevel.LOW -> 128
        ReasoningLevel.MEDIUM -> 384
        ReasoningLevel.HIGH -> 768
        ReasoningLevel.XHIGH -> 1152
        ReasoningLevel.MAX -> 1536
    }
    return minOf(target, (outputLimit * 3 / 4).coerceAtLeast(1))
}

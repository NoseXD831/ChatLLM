package me.rerere.ai.provider

internal const val MIB = 1048576L

internal fun requiredRam(weight: LiteWeights, threshold: Long, gpu: Boolean, vision: Boolean): Long {
    // Gemma maps its embeddings on demand. The file size overstates the resident working set.
    val mapped = weight.sha == LiteWeights.GEMMA_4.sha && !gpu
    val workingSet = if (mapped) 1536L * MIB else weight.bytes
    val margin = if (gpu || weight.heavy && !mapped) 1024L else 512L
    return workingSet + maxOf(threshold, margin * MIB) + if (vision) 512L * MIB else 0L
}

internal fun memoryNotice(available: Long, required: Long, es: Boolean): String {
    val free = available / MIB
    val goal = (required + MIB - 1) / MIB
    return if (es) "RAM insuficiente. Android informa de $free MiB libres. Margen de carga de ChatLLM: $goal MiB. Cierra otras apps y vuelve a intentar."
    else "Insufficient RAM. Android reports $free MiB free. ChatLLM load target: $goal MiB. Close other apps and retry."
}

internal class LiteLoadFailure(message: String) : IllegalStateException(message)

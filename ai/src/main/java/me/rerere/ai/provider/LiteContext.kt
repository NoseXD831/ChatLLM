package me.rerere.ai.provider

import me.rerere.ai.core.MessageRole

// The Android Engine exposes token counts after ingestion only. Estimate conservatively,
// reserve template overhead, and never shorten the current request or a schema.
internal fun localCost(text: String): Int {
    var units = 0L
    for (c in text) units += when {
        c.code > 255 -> 6
        c.isLetter() || c == ' ' -> 2
        else -> 4
    }
    return (units / 5 + 12).toInt()
}

internal data class LocalWindow(val history: List<Pair<MessageRole, String>>, val output: Int)

internal fun localWindow(
    system: String, prompt: String, history: List<Pair<MessageRole, String>>, desired: Int, spanish: Boolean,
): LocalWindow {
    val remaining = 4096 - 192 - localCost(system) - localCost(prompt)
    require(remaining >= minOf(desired, 128)) {
        if (spanish) "Mensaje o instrucciones demasiado largos. Acorta el texto o reduce las herramientas."
        else "Message or instructions too long. Shorten the text or reduce the enabled tools."
    }
    val output = minOf(desired, remaining)
    var space = remaining - output
    val pairs = history.zipWithNext().filter {
        it.first.first == MessageRole.USER && it.second.first == MessageRole.ASSISTANT
    }
    val keys = Regex("[\\p{L}\\p{N}]{4,}").findAll(prompt.takeLast(1000).lowercase())
        .map { it.value }.distinct().take(24).toList()
    val selected = mutableListOf<Int>()
    val ranked = pairs.indices.sortedByDescending { i ->
        if (i == pairs.lastIndex) Int.MAX_VALUE else {
            val text = pairs[i].first.second.take(1200).lowercase()
            keys.count { it in text } * pairs.size + i
        }
    }
    for (i in ranked) {
        val (user, answer) = pairs[i]
        val cost = localCost(user.second) + localCost(answer.second)
        if (cost <= space) {
            selected.add(i)
            space -= cost
        }
    }
    return LocalWindow(selected.sorted().flatMap { listOf(pairs[it].first, pairs[it].second) }, output)
}

internal class LoopGuard {
    private var tail = ""
    fun repeats(chunk: String): Boolean {
        tail = (tail + chunk).takeLast(1536)
        if (tail.length < 144) return false
        for (n in 48..tail.length / 3) {
            val start = tail.length - n
            if (tail.regionMatches(start, tail, start - n, n) &&
                tail.regionMatches(start, tail, start - n * 2, n)) return true
        }
        return false
    }
}

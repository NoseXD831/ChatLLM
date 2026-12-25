package me.rerere.ai.provider

import me.rerere.ai.core.MessageRole

// LiteRT reports token counts after ingestion. Budget history before sending the full prompt.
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
    system: String,
    prompt: String,
    history: List<Pair<MessageRole, String>>,
    desired: Int,
    spanish: Boolean,
    imageTokens: Int = 0,
): LocalWindow {
    require(imageTokens in 0..4096)
    val remaining = 4096 - 192 - imageTokens - localCost(system) - localCost(prompt)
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

// A changing list index defeats the ordinary repeated-substring check.
internal class NumberedLoop {
    private val item = Regex("""\s*\d{1,5}[.)]\s+(.{10,})""")
    private var lastItem: String? = null
    private var copies = 0
    private var line = ""
    private var buffered = false
    var stopped = false
        private set

    fun append(chunk: String, end: Boolean = false): String = buildString {
        if (stopped) return@buildString
        var start = 0
        while (start < chunk.length || end && buffered) {
            val newline = chunk.indexOf('\n', start)
            val segment = if (newline < 0) chunk.substring(start) else chunk.substring(start, newline)
            line += segment
            if (!buffered) append(segment)
            if (line.length > 512) {
                if (buffered) append(line)
                buffered = false
                line = line.takeLast(512)
            }
            if (newline < 0 && !end) break
            val body = item.matchEntire(line.trim())?.groupValues?.get(1)
            if (body != null && body == lastItem) copies++ else copies = if (body == null) 0 else 1
            if (copies >= 3) {
                stopped = true
                break
            }
            if (buffered) append(line)
            if (newline >= 0) append('\n')
            line = ""
            lastItem = body
            buffered = copies == 2
            if (newline < 0) break
            start = newline + 1
        }
    }
}

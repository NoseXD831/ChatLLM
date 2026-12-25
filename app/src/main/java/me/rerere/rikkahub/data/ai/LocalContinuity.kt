package me.rerere.rikkahub.data.ai

import kotlinx.serialization.json.*
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.findForbiddenMemoryContent
import me.rerere.rikkahub.data.model.MemoryFile

// Rank passages from the existing memory scope. Don't copy documents into memory.
internal fun relevantMemory(files: List<MemoryFile>, question: String): List<String> {
    val keys = terms(question.takeLast(1200)).toSet()
    val pinned = setOf(MemoryFile.PROFILE_PATH, MemoryFile.PREFERENCES_PATH)
    return files.sortedByDescending { it.updatedAt }.mapNotNull { file ->
        // Screen the whole file before splitting. A credential can straddle two passages.
        if (findForbiddenMemoryContent(file.displayBody) != null) return@mapNotNull null
        val boost = terms(file.path + " " + file.description).count { it in keys } * 2
        val hit = file.displayBody.chunked(340).map { text ->
            text to (boost + terms(text).count { it in keys })
        }.filter { (text, score) ->
            text.isNotBlank() && (score > 0 || file.path in pinned)
        }.maxByOrNull { it.second } ?: return@mapNotNull null
        hit.first to (hit.second + if (file.path in pinned) 1 else 0)
    }.sortedByDescending { it.second }.distinctBy { it.first }.take(3).map { it.first }
}

internal fun UIMessagePart.Tool.successfulStep(): Boolean {
    if (!isExecuted || approvalState != ToolApprovalState.Approved) return false
    val text = output.filterIsInstance<UIMessagePart.Text>()
    if (text.isEmpty()) return false
    for (part in text) {
        val obj = runCatching { Json.parseToJsonElement(part.text) as? JsonObject }.getOrNull()
        if (obj?.containsKey("error") == true || obj?.get("isError") == JsonPrimitive(true)) return false
        if (toolName == "workspace_shell" &&
            (obj?.get("exitCode") != JsonPrimitive(0) || obj?.get("timedOut") != JsonPrimitive(false))) return false
    }
    return true
}

internal fun canContinueLocal(results: List<UIMessagePart.Tool>): Boolean =
    results.size < 4 && results.all { it.successfulStep() } &&
        results.distinctBy { it.toolName to it.inputAsJson() }.size == results.size

// Derive hints from approved history only. Never persist or replay a user's commands.
internal fun shellHints(steps: List<UIMessagePart.Tool>): String {
    val safe = setOf("pwd", "id -u", "command -v apt-get", "cat /etc/os-release",
        "apt-get update", "apt update", "python3 --version", "node --version", "git --version",
        "id -u && command -v apt-get")
    return steps.asReversed().asSequence().filter { it.toolName == "workspace_shell" && it.successfulStep() }
        .mapNotNull { ((it.inputAsJson() as? JsonObject)?.get("command") as? JsonPrimitive)?.content }
        .filter { it in safe }.distinct().take(3).joinToString(", ")
}

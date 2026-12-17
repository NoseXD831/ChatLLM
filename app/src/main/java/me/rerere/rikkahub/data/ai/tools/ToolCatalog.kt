package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.TaskPermission
import me.rerere.rikkahub.data.ai.tools.local.ASK_USER_TOOL_NAME
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

internal const val DISCOVER = "discover_mcp"
private val words = Regex("[\\p{L}\\p{N}]{3,}")
private fun terms(s: String) = words.findAll(s.lowercase()).map { it.value }.toSet()

private fun List<Tool>.rank(query: String): List<Tool> {
    firstOrNull { it.name == query.trim() }?.let { return listOf(it) }
    val requested = terms(query)
    return map { tool ->
        val name = terms(tool.name)
        val text = terms(tool.description)
        val score = if (tool.name.equals(query.trim(), true)) Int.MAX_VALUE else
            requested.sumOf { if (it in name) 8L else if (it in text) 1L else 0L }.toInt()
        tool to score
    }.filter { query.isBlank() || it.second > 0 }.sortedByDescending { it.second }.map { it.first }
}

// The catalog contains only tools granted to this assistant. Schema suppliers remain lazy.
internal fun discoveryTool(catalog: List<Tool>) = Tool(
    name = DISCOVER,
    description = "Search authorized MCP tools by keywords or exact name. Empty query lists names. " +
        "Use offset for the next page. Matching tools become callable on the next step. Search again to switch.",
    parameters = { InputSchema.Obj(buildJsonObject {
        putJsonObject("query") { put("type", "string") }
        putJsonObject("offset") { put("type", "integer"); put("minimum", 0) }
    }, listOf("query")) },
    execute = { args ->
        val (query, offset) = discoveryArgs(args.jsonObject)
        val matched = catalog.rank(query)
        val page = matched.drop(offset).take(8)
        listOf(UIMessagePart.Text(buildJsonObject {
            put("total", matched.size)
            putJsonArray("names") { page.forEach { add(it.name) } }
            if (offset + page.size < matched.size) put("next", offset + page.size)
        }.toString()))
    }
)

private fun discoveryArgs(args: JsonObject) = args["query"]?.jsonPrimitive?.content.orEmpty() to
    (args["offset"]?.jsonPrimitive?.intOrNull ?: 0).coerceAtLeast(0)

internal fun List<Tool>.forStep(messages: List<UIMessage>): List<Tool> {
    if (none { it.name == DISCOVER }) return this
    val catalog = filter { it.name.startsWith("mcp__") }
    val discovery = messages.lastOrNull()?.takeIf { it.role == MessageRole.ASSISTANT }?.getTools()
        ?.lastOrNull { it.toolName == DISCOVER && it.isExecuted }
    val (query, offset) = if (discovery != null) discoveryArgs(discovery.inputAsJson() as? JsonObject ?: JsonObject(emptyMap())) else {
        messages.lastOrNull { it.role == MessageRole.USER }?.parts?.filterIsInstance<UIMessagePart.Text>()
            ?.joinToString(" ") { it.text }.orEmpty() to 0
    }
    val matched = catalog.rank(query).drop(offset)
    val selected = when {
        discovery == null && query.isBlank() -> emptyList()
        discovery == null -> matched.take(1)
        query.isBlank() -> emptyList()
        else -> matched.take(8)
    }
    return filterNot { it.name.startsWith("mcp__") } + selected
}

internal fun me.rerere.rikkahub.data.model.Assistant.permits(name: String): Boolean = when {
    taskPermission == TaskPermission.NONE -> false
    name == DISCOVER || name.startsWith("mcp__") -> allowMcpCalls
    name == "search_documents" -> allowDocumentSearch
    name == "scrape_web" || name == "search_web" -> allowExternalSearch
    name == "workspace_read_file" -> allowWorkspaceRead
    name == "workspace_write_file" || name == "workspace_edit_file" -> allowWorkspaceWrite
    name.startsWith("workspace_") -> allowWorkspaceRead && allowWorkspaceWrite && allowWorkspaceShell
    else -> true
}

internal val Assistant.effectivePermission: TaskPermission?
    get() = taskPermission ?: TaskPermission.ASK.takeIf { confirmExternalTools }

internal fun Assistant.requiresReview(name: String, scheduled: Boolean, original: () -> Boolean): Boolean {
    // Discovery is local and only lists already permitted tools. Questions need a human answer.
    if (name == DISCOVER) return false
    if (scheduled || name == ASK_USER_TOOL_NAME) return true
    return when (effectivePermission) {
        TaskPermission.NONE, TaskPermission.ASK -> true
        TaskPermission.ALL -> false
        null -> name.startsWith("workspace_shell") || original()
    }
}

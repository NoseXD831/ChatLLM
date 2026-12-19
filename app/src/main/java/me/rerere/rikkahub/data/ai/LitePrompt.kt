package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool

internal fun List<Tool>.liteTools() = filter {
    it.name in setOf("workspace_shell", "workspace_read_file", "workspace_write_file", "workspace_edit_file", "search_web")
}.map { it.copy(needsApproval = { true }) }

internal fun liteReplyGuide(spanish: Boolean, tools: List<Tool> = emptyList(), afterTool: Boolean = false): String {
    val guide = if (spanish) {
        "Responde directamente en español salvo que te pidan otro idioma. " +
            "Habla con el usuario sin explicar cómo preparar la respuesta. Si te saluda, salúdalo brevemente. "
    } else {
        "Reply directly in English unless asked otherwise. Keep greetings brief."
    }
    if (afterTool) return guide + " Summarize only the tool result. Report refusals or errors honestly."
    if (tools.isEmpty()) return guide + if (spanish) {
        "No tienes acceso a archivos, terminal, internet ni herramientas. No afirmes haber ejecutado acciones."
    } else {
        " You have no access to files, a shell, the internet or tools. Never claim to have performed actions."
    }
    return buildString {
        appendLine(guide)
        appendLine("Only when needed, request one operation for user approval. Output ONLY this format:")
        appendLine("""<tool_call>{"name":"TOOL","arguments":{"PARAM":"VALUE"}}</tool_call>""")
        appendLine("Available tools with required string arguments (absolute paths):")
        tools.forEach { tool ->
            val schema = tool.parameters() as? InputSchema.Obj
            appendLine("${tool.name}(${schema?.required.orEmpty().joinToString()})")
        }
        appendLine("Otherwise answer normally. Never claim to have run a tool without a result.")
    }
}

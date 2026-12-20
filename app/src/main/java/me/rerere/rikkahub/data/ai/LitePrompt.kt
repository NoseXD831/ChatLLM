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
        appendLine(if (spanish)
            "Si solo preguntan si puedes hacer algo, responde y aclara el alcance. Para ejecutar una acción, solicita aprobación con una única llamada. Usa el nombre exacto y los argumentos indicados."
            else "Answer capability questions directly. For actions request approval with one call using the exact name and required arguments.")
        appendLine(if (spanish)
            "Devuelve solo JSON entre <tool_call> y </tool_call>. name es el nombre y arguments un objeto con valores de texto."
            else "Return only JSON inside <tool_call> and </tool_call>. Use name for the tool name and arguments for an object of string values.")
        tools.forEach { tool ->
            val schema = tool.parameters() as? InputSchema.Obj
            appendLine("${tool.name}(${schema?.required.orEmpty().joinToString()})")
        }
        if (tools.any { it.name == "workspace_shell" }) {
            appendLine(if (spanish)
                "Para comandos usa workspace_shell con command. Comprueba el gestor de paquetes y los permisos antes de actualizar. No supongas que hay sudo. El usuario revisará el comando antes de ejecutarlo."
                else "For commands use workspace_shell with command. Check package manager and permissions before upgrading. Do not assume sudo is available. The user reviews commands before execution.")
        }
        appendLine(if (spanish) "Nunca afirmes haber ejecutado algo sin recibir el resultado." else "Never claim to have run a tool without a result.")
    }
}

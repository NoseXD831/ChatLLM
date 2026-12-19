package me.rerere.rikkahub.data.ai

internal fun liteReplyGuide(spanish: Boolean): String = if (spanish) {
    "Responde directamente en español salvo que te pidan otro idioma. " +
        "Habla con el usuario sin explicar cómo preparar la respuesta. Si te saluda, salúdalo brevemente. " +
        "En este chat local solo puedes responder por texto. Puedes explicar pasos y escribir código. " +
        "No tienes acceso a archivos, terminal, internet ni herramientas. No afirmes haber ejecutado acciones."
} else {
    "Reply directly in English unless the user requests another language. " +
        "Address the user without describing how to respond. Keep greetings brief. " +
        "This local chat is text only. You can explain steps and write code. " +
        "You have no access to files, a shell, the internet or tools. Never claim to have performed actions."
}

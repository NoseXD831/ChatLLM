package me.rerere.ai.provider

// Only recognized APT commands get noninteractive flags. Other shell input passes through unchanged.
private val aptProgram = Regex("""(?:sudo[ \t]+)?((?:/usr/bin/)?apt(?:-get)?)[ \t]+(.+)""")
private val packageName = Regex("""[a-z0-9][a-z0-9+.-]*(?::[a-z0-9-]+)?""")
private val approvedFlags = setOf("-y", "--yes", "--assume-yes", "--no-remove", "--no-install-recommends")

internal fun prepareProotApt(command: String): String {
    val steps = command.trim().split("&&")
    if (steps.size !in 1..2) return command
    return steps.mapIndexed { index, step ->
        val match = aptProgram.matchEntire(step.trim()) ?: return command
        val (program, args) = match.destructured
        val tokens = args.split(Regex("[ \\t]+"))
        val words = tokens.filterNot { it in approvedFlags }
        val action = words.firstOrNull() ?: return command
        if (action == "update" && words.size == 1 && index == 0) return@mapIndexed "$program update"
        if (index != steps.lastIndex || action !in setOf("install", "upgrade")) return command
        val packages = words.drop(1)
        if (action == "install" && packages.isEmpty()) return command
        if (packages.any { !packageName.matches(it) || it.endsWith("-") }) return command
        val options = if ("--no-install-recommends" in tokens) " --no-install-recommends" else ""
        val suffix = if (packages.isEmpty()) "" else " " + packages.joinToString(" ")
        "DEBIAN_FRONTEND=noninteractive $program $action -y --no-remove$options$suffix"
    }.joinToString(" && ")
}

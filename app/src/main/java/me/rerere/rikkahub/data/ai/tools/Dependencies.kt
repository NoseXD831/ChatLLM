package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.WorkspaceRepository

internal val packages = mapOf(
    "python3" to ("python3 python3-venv python3-pip" to "Python interpreter, virtual environments and pip"),
    "node" to ("nodejs npm" to "JavaScript runtime and package manager"),
    "git" to ("git" to "Version control"),
    "cargo" to ("rustc cargo" to "Rust compiler and build system")
)
internal fun packagePlan(binary: String): String {
    val packagesToInstall = packages.getValue(binary).first
    // Do not add repositories, fetch remote installers or accept unauthenticated packages.
    return "set -eu; export PATH=/usr/bin:/bin; test -x /usr/bin/apt-get; " +
        "test -f /etc/debian_version; /usr/bin/apt-get -o Acquire::AllowInsecureRepositories=false update && " +
        "DEBIAN_FRONTEND=noninteractive /usr/bin/apt-get -o APT::Get::AllowUnauthenticated=false " +
        "install --no-install-recommends -y $packagesToInstall && $binary --version"
}

internal fun dependencyTools(repo: WorkspaceRepository, id: String, cwd: String) = packages.map { (binary, spec) ->
    val command = packagePlan(binary)
    Tool(
        name = "workspace_install_$binary",
        description = "Install ${spec.first} (${spec.second}) in this Debian workspace via configured APT repositories. " +
            "Only after a command-not-found result. Use the actual command and purpose below. " +
            "Check the result before retrying the original task. For Python create a project .venv.",
        parameters = { InputSchema.Obj(buildJsonObject {
            putJsonObject("purpose") { put("type", "string") }
            putJsonObject("installation") {
                put("type", "string")
                putJsonArray("enum") { add(command) }
            }
        }, listOf("purpose", "installation")) },
        needsApproval = { true },
        execute = { args ->
            require(args.jsonObject["installation"]?.jsonPrimitive?.content == command)
            require(!args.jsonObject["purpose"]?.jsonPrimitive?.content.isNullOrBlank())
            val result = repo.executeCommand(id, command, cwd, 300000L)
            listOf(UIMessagePart.Text(buildJsonObject {
                put("exitCode", result.exitCode)
                put("stdout", result.stdout)
                put("stderr", result.stderr)
                if (result.exitCode != 0 || result.timedOut) put("error", "Installation or verification failed")
            }.toString()))
        }
    )
}

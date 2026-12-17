package me.rerere.rikkahub.service

import me.rerere.ai.agent.AgentFinishReason

internal fun shouldNotifyCompletion(reason: AgentFinishReason?, active: Boolean) =
    active && reason == AgentFinishReason.Completed

package com.dzeck.ailocal.agent

import com.dzeck.ailocal.tools.AgentTool

/**
 * Single door for tool access: allow-listed registrations, JSON Schema
 * definitions, availability/policy filtering and exact-name lookup.
 * Tool names are matched exactly - no fuzzy or prefix matching, ever.
 */
class ToolRegistry(tools: List<AgentTool>) {

    private val toolsByName: Map<String, AgentTool> =
        tools.associateBy { it.definition.name }

    /** All registered tools, stably sorted by name. */
    val allTools: List<AgentTool> = tools.sortedBy { it.definition.name }

    fun findExactly(name: String): AgentTool? = toolsByName[name]

    fun isRegistered(name: String): Boolean = toolsByName.containsKey(name)

    /**
     * Returns the tools that may be advertised for a request: allowed by
     * [mode], enabled by the user ([isEnabled]) and currently available
     * ([isAvailable] covers offline web tools and unconfigured providers).
     */
    fun toolsFor(
        mode: AppMode,
        isEnabled: (String) -> Boolean,
        isAvailable: (AgentTool) -> Boolean
    ): List<AgentTool> = allTools.filter { tool ->
        mode.allowsTool(tool.definition.name) &&
            isEnabled(tool.definition.name) &&
            isAvailable(tool)
    }

    fun definitionsFor(
        mode: AppMode,
        isEnabled: (String) -> Boolean,
        isAvailable: (AgentTool) -> Boolean
    ): List<ToolDefinition> = toolsFor(mode, isEnabled, isAvailable).map { it.definition }
}

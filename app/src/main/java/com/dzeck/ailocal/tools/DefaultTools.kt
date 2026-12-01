package com.dzeck.ailocal.tools

import com.dzeck.ailocal.tools.file.FileTools
import com.dzeck.ailocal.tools.local.CalculateTool
import com.dzeck.ailocal.tools.local.GetBatteryStatusTool
import com.dzeck.ailocal.tools.local.GetCurrentTimeTool
import com.dzeck.ailocal.tools.local.GetDeviceInfoTool
import com.dzeck.ailocal.tools.memory.DeleteMemoryTool
import com.dzeck.ailocal.tools.memory.SaveMemoryTool
import com.dzeck.ailocal.tools.memory.SearchMemoryTool
import com.dzeck.ailocal.tools.memory.UpdateMemoryTool
import com.dzeck.ailocal.tools.web.OpenUrlTool
import com.dzeck.ailocal.tools.web.ReadWebpageTool
import com.dzeck.ailocal.tools.web.WebSearchTool

/** The full allow-listed tool set of Dzeck AI Local. */
object DefaultTools {

    fun create(): List<AgentTool> = listOf(
        // Web tools
        WebSearchTool(),
        OpenUrlTool(),
        ReadWebpageTool(),
        // Local utility tools
        CalculateTool(),
        GetCurrentTimeTool(),
        GetDeviceInfoTool(),
        GetBatteryStatusTool(),
        // Memory tools (Room-backed)
        SearchMemoryTool(),
        SaveMemoryTool(),
        UpdateMemoryTool(),
        DeleteMemoryTool(),
        // File tools (Storage Access Framework)
        FileTools.ListUserFilesTool(),
        FileTools.ReadUserFileTool(),
        FileTools.SummarizeDocumentTool()
    )
}

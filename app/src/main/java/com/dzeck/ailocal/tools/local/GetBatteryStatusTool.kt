package com.dzeck.ailocal.tools.local

import android.os.BatteryManager
import com.dzeck.ailocal.agent.ToolDefinition
import com.dzeck.ailocal.agent.ToolPolicy
import com.dzeck.ailocal.tools.AgentTool
import com.dzeck.ailocal.tools.ToolContext
import com.dzeck.ailocal.tools.ToolOutput

/** get_battery_status: charge level and charging state via BatteryManager. */
class GetBatteryStatusTool : AgentTool {

    override val definition = ToolDefinition(
        name = "get_battery_status",
        description = "Get the current battery level (percent) and charging status.",
        parametersJsonSchema = """
            {
              "type": "object",
              "properties": {},
              "required": [],
              "additionalProperties": false
            }
        """.trimIndent(),
        policy = ToolPolicy(readOnly = true),
        category = ToolDefinition.CATEGORY_UTILITY,
        uiLabel = "Status Baterai",
        runningTitle = "Memeriksa baterai..."
    )

    override suspend fun execute(
        arguments: kotlinx.serialization.json.JsonObject,
        context: ToolContext
    ): ToolOutput {
        val batteryManager = context.appContext.getSystemService(BatteryManager::class.java)
        val level = batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        val statusRaw = batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS)
            ?: BatteryManager.BATTERY_STATUS_UNKNOWN
        val statusText = when (statusRaw) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "mengisi daya"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "menggunakan baterai"
            BatteryManager.BATTERY_STATUS_FULL -> "penuh"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "tidak mengisi daya"
            else -> "tidak diketahui"
        }
        val summary = if (level >= 0) "Baterai $level%, $statusText" else "Status baterai tidak tersedia"
        return ToolOutput(
            contentForModel = "Level baterai: ${if (level >= 0) "$level%" else "tidak tersedia"}\nStatus: $statusText",
            uiSummary = summary
        )
    }
}

package com.dzeck.ailocal.tools.local

import android.app.ActivityManager
import android.os.Build
import com.dzeck.ailocal.agent.ToolDefinition
import com.dzeck.ailocal.agent.ToolPolicy
import com.dzeck.ailocal.tools.AgentTool
import com.dzeck.ailocal.tools.ToolContext
import com.dzeck.ailocal.tools.ToolOutput

/** get_device_info: hardware/OS information without any permission. */
class GetDeviceInfoTool : AgentTool {

    override val definition = ToolDefinition(
        name = "get_device_info",
        description =
            "Get information about the user's device: model, brand, manufacturer, " +
                "Android version, CPU cores and total/available RAM.",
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
        uiLabel = "Info Perangkat",
        runningTitle = "Mengumpulkan info perangkat..."
    )

    override suspend fun execute(
        arguments: kotlinx.serialization.json.JsonObject,
        context: ToolContext
    ): ToolOutput {
        val activityManager = context.appContext.getSystemService(ActivityManager::class.java)
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memoryInfo)

        val totalMb = memoryInfo?.totalMem?.div(1_048_576L) ?: 0L
        val availableMb = memoryInfo?.availMem?.div(1_048_576L) ?: 0L

        val lines = StringBuilder()
        lines.append("Model: ").append(Build.MODEL).append('\n')
        lines.append("Merek: ").append(Build.BRAND).append(" (")
            .append(Build.MANUFACTURER).append(")\n")
        lines.append("Android: ").append(Build.VERSION.RELEASE)
            .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
        lines.append("CPU cores: ").append(Runtime.getRuntime().availableProcessors()).append('\n')
        lines.append("RAM total: ").append(totalMb).append(" MB\n")
        lines.append("RAM tersedia: ").append(availableMb).append(" MB")

        return ToolOutput(
            contentForModel = lines.toString(),
            uiSummary = "${Build.MODEL}, Android ${Build.VERSION.RELEASE}"
        )
    }
}

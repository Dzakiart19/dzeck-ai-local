package com.dzeck.ailocal.tools.local

import com.dzeck.ailocal.agent.ToolDefinition
import com.dzeck.ailocal.agent.ToolPolicy
import com.dzeck.ailocal.tools.AgentTool
import com.dzeck.ailocal.tools.ToolContext
import com.dzeck.ailocal.tools.ToolExecutionException
import com.dzeck.ailocal.tools.ToolOutput
import kotlinx.serialization.json.jsonPrimitive
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** get_current_time: timezone-aware current date and time. */
class GetCurrentTimeTool : AgentTool {

    override val definition = ToolDefinition(
        name = "get_current_time",
        description =
            "Get the current date and time. Uses the device timezone unless an IANA " +
                "timezone id (e.g. Asia/Jakarta, Europe/London) is provided.",
        parametersJsonSchema = """
            {
              "type": "object",
              "properties": {
                "timezone": {
                  "type": "string",
                  "description": "Optional IANA timezone id, e.g. Asia/Jakarta",
                  "maxLength": 64
                }
              },
              "required": [],
              "additionalProperties": false
            }
        """.trimIndent(),
        policy = ToolPolicy(readOnly = true),
        category = ToolDefinition.CATEGORY_UTILITY,
        uiLabel = "Waktu Saat Ini",
        runningTitle = "Mendapatkan waktu..."
    )

    override suspend fun execute(
        arguments: kotlinx.serialization.json.JsonObject,
        context: ToolContext
    ): ToolOutput {
        val requestedZone = arguments["timezone"]?.jsonPrimitive?.content?.trim().orEmpty()
        val zone = if (requestedZone.isEmpty()) {
            ZoneId.systemDefault()
        } else {
            try {
                ZoneId.of(requestedZone)
            } catch (exception: Exception) {
                throw ToolExecutionException(
                    "INVALID_TIMEZONE",
                    "Zona waktu '$requestedZone' tidak dikenal. Gunakan id IANA seperti Asia/Jakarta."
                )
            }
        }
        val now = ZonedDateTime.now(zone)
        val iso = now.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        val human = now.format(
            DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy, HH:mm:ss (zzzz)", Locale("id", "ID"))
        )
        return ToolOutput(
            contentForModel = "Waktu saat ini (zona $zone):\nISO: $iso\nDibaca: $human",
            uiSummary = zone.id
        )
    }
}

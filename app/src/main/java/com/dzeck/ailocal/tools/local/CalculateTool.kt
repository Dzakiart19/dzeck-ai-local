package com.dzeck.ailocal.tools.local

import com.dzeck.ailocal.agent.ToolDefinition
import com.dzeck.ailocal.agent.ToolPolicy
import com.dzeck.ailocal.tools.AgentTool
import com.dzeck.ailocal.tools.ToolContext
import com.dzeck.ailocal.tools.ToolExecutionException
import com.dzeck.ailocal.tools.ToolOutput
import com.dzeck.ailocal.util.CalculationException
import com.dzeck.ailocal.util.SafeCalculator
import kotlinx.serialization.json.jsonPrimitive

/**
 * calculate: safe arithmetic via a recursive-descent parser. No eval(), no
 * scripting engine, no reflection - ever.
 */
class CalculateTool : AgentTool {

    private val calculator = SafeCalculator()

    override val definition = ToolDefinition(
        name = "calculate",
        description =
            "Evaluate an arithmetic expression. Supports + - * / % ^ parentheses, " +
                "sqrt sin cos tan log (base 10) ln abs round floor ceil, and the constants " +
                "pi and e (trigonometry in radians).",
        parametersJsonSchema = """
            {
              "type": "object",
              "properties": {
                "expression": {
                  "type": "string",
                  "description": "Arithmetic expression, e.g. (1250 * 46) / 23 + sqrt(1024)",
                  "minLength": 1,
                  "maxLength": 200
                }
              },
              "required": ["expression"],
              "additionalProperties": false
            }
        """.trimIndent(),
        policy = ToolPolicy(readOnly = true),
        category = ToolDefinition.CATEGORY_UTILITY,
        uiLabel = "Kalkulator",
        runningTitle = "Menghitung..."
    )

    override suspend fun execute(
        arguments: kotlinx.serialization.json.JsonObject,
        context: ToolContext
    ): ToolOutput {
        val expression = arguments["expression"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (expression.isEmpty()) {
            throw ToolExecutionException("EMPTY_EXPRESSION", "Ekspresi kosong.")
        }
        val value = try {
            calculator.evaluate(expression)
        } catch (calculationException: CalculationException) {
            throw ToolExecutionException(
                "CALCULATION_ERROR",
                calculationException.message ?: "Ekspresi tidak dapat dihitung."
            )
        }
        val formatted = calculator.formatResult(value)
        return ToolOutput(
            contentForModel = "Hasil perhitungan $expression = $formatted",
            uiSummary = "= $formatted"
        )
    }
}

package com.dzeck.ailocal.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Minimal JSON Schema validator covering the subset used by tool
 * definitions: type (string | integer | number | boolean | array | object),
 * required, properties, additionalProperties: false, minLength/maxLength,
 * minimum/maximum and enum.
 *
 * Validation is strict: no silent coercion of strings to numbers or of
 * unknown fields into accepted values.
 */
object JsonSchemaValidator {

    fun validate(arguments: JsonObject, schema: JsonObject): List<String> {
        val errors = mutableListOf<String>()

        val rootType = schema["type"]?.primitiveContent()
        if (rootType != null && rootType != "object") {
            return listOf("Skema root harus bertipe object")
        }

        val properties = schema["properties"] as? JsonObject
        val required = (schema["required"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.content }
            .orEmpty()

        for (key in required) {
            if (arguments[key] == null || arguments[key] is JsonNull) {
                errors += "parameter wajib '$key' tidak ada"
            }
        }

        val additionalPropertiesFalse =
            (schema["additionalProperties"] as? JsonPrimitive)?.booleanOrNull == false
        if (additionalPropertiesFalse && properties != null) {
            for (key in arguments.keys) {
                if (key !in properties.keys) {
                    errors += "parameter '$key' tidak dikenal (additionalProperties: false)"
                }
            }
        }

        properties?.forEach { (name, definition) ->
            val value = arguments[name]
            if (value == null || value is JsonNull) return@forEach
            val definitionObject = definition as? JsonObject ?: return@forEach
            errors += validateValue(name, value, definitionObject)
        }
        return errors
    }

    private fun validateValue(path: String, value: JsonElement, definition: JsonObject): List<String> {
        val errors = mutableListOf<String>()
        val expectedType = definition["type"]?.primitiveContent()

        if (expectedType != null) {
            val actualType = typeNameOf(value)
            val matches = when (expectedType) {
                "integer" -> actualType == "integer"
                "number" -> actualType == "integer" || actualType == "number"
                else -> actualType == expectedType
            }
            if (!matches) {
                errors += "parameter '$path' harus $expectedType (ditemukan $actualType)"
                return errors
            }
        }

        if (value is JsonPrimitive) {
            val minLength = (definition["minLength"] as? JsonPrimitive)?.longOrNull
            val maxLength = (definition["maxLength"] as? JsonPrimitive)?.longOrNull
            val length = value.content.length.toLong()
            if (minLength != null && length < minLength) {
                errors += "parameter '$path' minimal $minLength karakter"
            }
            if (maxLength != null && length > maxLength) {
                errors += "parameter '$path' maksimal $maxLength karakter"
            }
            val minimum = (definition["minimum"] as? JsonPrimitive)?.doubleOrNull
            val maximum = (definition["maximum"] as? JsonPrimitive)?.doubleOrNull
            val numeric = value.doubleOrNull
            if (numeric != null) {
                if (minimum != null && numeric < minimum) {
                    errors += "parameter '$path' minimal $minimum"
                }
                if (maximum != null && numeric > maximum) {
                    errors += "parameter '$path' maksimal $maximum"
                }
            }
            val enumValues = (definition["enum"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.content }
            if (enumValues != null && value.content !in enumValues) {
                errors += "parameter '$path' harus salah satu dari ${enumValues.joinToString(", ")}"
            }
        }

        if (value is JsonArray) {
            val itemDefinition = definition["items"] as? JsonObject
            if (itemDefinition != null) {
                value.forEachIndexed { index, item ->
                    errors += validateValue("$path[$index]", item, itemDefinition)
                }
            }
        }

        if (value is JsonObject) {
            val nestedErrors = validate(value, definition)
            errors += nestedErrors
        }
        return errors
    }

    private fun typeNameOf(value: JsonElement): String = when (value) {
        is JsonNull -> "null"
        is JsonObject -> "object"
        is JsonArray -> "array"
        is JsonPrimitive -> when {
            value.booleanOrNull != null -> "boolean"
            value.content.contains('.') || value.content.contains('e') ||
                value.content.contains('E') -> if (value.longOrNull != null) "integer" else "number"
            value.longOrNull != null -> "integer"
            else -> "string"
        }
    }

    private fun JsonElement.primitiveContent(): String? = (this as? JsonPrimitive)?.content
}

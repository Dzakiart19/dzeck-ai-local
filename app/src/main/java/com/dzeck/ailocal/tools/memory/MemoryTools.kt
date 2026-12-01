package com.dzeck.ailocal.tools.memory

import com.dzeck.ailocal.agent.ToolDefinition
import com.dzeck.ailocal.agent.ToolPolicy
import com.dzeck.ailocal.data.db.MemoryEntity
import com.dzeck.ailocal.tools.AgentTool
import com.dzeck.ailocal.tools.ToolContext
import com.dzeck.ailocal.tools.ToolExecutionException
import com.dzeck.ailocal.tools.ToolOutput
import kotlinx.serialization.json.jsonPrimitive

/**
 * Room-backed memory tools. search/save/update run automatically (local,
 * bounded); delete is destructive and therefore requires user approval -
 * the executor denies it by default and explains how to remove memories
 * through the app instead.
 */
class SearchMemoryTool : AgentTool {

    override val definition = ToolDefinition(
        name = "search_memory",
        description =
            "Search the user's local long-term memory. Returns matching entries with " +
                "their ids so they can be updated later.",
        parametersJsonSchema = """
            {
              "type": "object",
              "properties": {
                "query": {
                  "type": "string",
                  "description": "Text to search for",
                  "minLength": 1,
                  "maxLength": 200
                },
                "max_results": {
                  "type": "integer",
                  "description": "Maximum entries to return (1-20)",
                  "minimum": 1,
                  "maximum": 20
                }
              },
              "required": ["query"],
              "additionalProperties": false
            }
        """.trimIndent(),
        policy = ToolPolicy(readOnly = true),
        category = ToolDefinition.CATEGORY_MEMORY,
        uiLabel = "Cari Memori",
        runningTitle = "Mencari di memori..."
    )

    override suspend fun execute(
        arguments: kotlinx.serialization.json.JsonObject,
        context: ToolContext
    ): ToolOutput {
        val query = arguments["query"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (query.isEmpty()) {
            throw ToolExecutionException("EMPTY_QUERY", "Query memori kosong.")
        }
        val limit = arguments["max_results"]?.jsonPrimitive?.content?.toIntOrNull() ?: 8
        val results = context.memoryDao.search(query, limit.coerceIn(1, 20))
        if (results.isEmpty()) {
            return ToolOutput(
                contentForModel = "Tidak ada memori lokal yang cocok dengan \"$query\".",
                uiSummary = "Tidak ada hasil"
            )
        }
        val body = StringBuilder("Hasil pencarian memori untuk \"$query\":\n")
        results.forEach { memory ->
            body.append("[id ").append(memory.id).append("] (")
                .append(memory.category).append(") ")
                .append(memory.content.take(300)).append('\n')
        }
        return ToolOutput(body.toString(), "${results.size} memori ditemukan")
    }
}

class SaveMemoryTool : AgentTool {

    override val definition = ToolDefinition(
        name = "save_memory",
        description =
            "Save a piece of information to the user's local long-term memory " +
                "(facts, preferences, reminders). Content is stored on-device only.",
        parametersJsonSchema = """
            {
              "type": "object",
              "properties": {
                "content": {
                  "type": "string",
                  "description": "The information to remember",
                  "minLength": 1,
                  "maxLength": 2000
                },
                "category": {
                  "type": "string",
                  "description": "Optional category label, e.g. fakta, preferensi",
                  "maxLength": 60
                }
              },
              "required": ["content"],
              "additionalProperties": false
            }
        """.trimIndent(),
        policy = ToolPolicy(readOnly = false, hasSideEffects = true),
        category = ToolDefinition.CATEGORY_MEMORY,
        uiLabel = "Simpan Memori",
        runningTitle = "Menyimpan memori..."
    )

    override suspend fun execute(
        arguments: kotlinx.serialization.json.JsonObject,
        context: ToolContext
    ): ToolOutput {
        val content = arguments["content"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (content.isEmpty()) {
            throw ToolExecutionException("EMPTY_CONTENT", "Konten memori kosong.")
        }
        val category = arguments["category"]?.jsonPrimitive?.content?.trim().takeUnless { it.isNullOrEmpty() }
            ?: "umum"
        val now = System.currentTimeMillis()
        val id = context.memoryDao.insert(
            MemoryEntity(content = content, category = category, createdAt = now, updatedAt = now)
        )
        return ToolOutput(
            "Tersimpan di memori lokal dengan id $id (kategori: $category).",
            "Tersimpan (id $id)"
        )
    }
}

class UpdateMemoryTool : AgentTool {

    override val definition = ToolDefinition(
        name = "update_memory",
        description =
            "Update an existing memory entry by id with new content and/or category.",
        parametersJsonSchema = """
            {
              "type": "object",
              "properties": {
                "id": {
                  "type": "integer",
                  "description": "Id of the memory entry",
                  "minimum": 1
                },
                "content": {
                  "type": "string",
                  "description": "New content",
                  "minLength": 1,
                  "maxLength": 2000
                },
                "category": {
                  "type": "string",
                  "description": "Optional new category label",
                  "maxLength": 60
                }
              },
              "required": ["id", "content"],
              "additionalProperties": false
            }
        """.trimIndent(),
        policy = ToolPolicy(readOnly = false, hasSideEffects = true),
        category = ToolDefinition.CATEGORY_MEMORY,
        uiLabel = "Perbarui Memori",
        runningTitle = "Memperbarui memori..."
    )

    override suspend fun execute(
        arguments: kotlinx.serialization.json.JsonObject,
        context: ToolContext
    ): ToolOutput {
        val id = arguments["id"]?.jsonPrimitive?.content?.toLongOrNull()
            ?: throw ToolExecutionException("INVALID_ID", "Parameter id harus berupa angka.")
        val content = arguments["content"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (content.isEmpty()) {
            throw ToolExecutionException("EMPTY_CONTENT", "Konten memori kosong.")
        }
        val existing = context.memoryDao.getById(id)
            ?: throw ToolExecutionException("MEMORY_NOT_FOUND", "Memori dengan id $id tidak ditemukan.")
        val category = arguments["category"]?.jsonPrimitive?.content?.trim().takeUnless { it.isNullOrEmpty() }
            ?: existing.category
        context.memoryDao.update(
            existing.copy(content = content, category = category, updatedAt = System.currentTimeMillis())
        )
        return ToolOutput("Memori id $id berhasil diperbarui.", "Diperbarui (id $id)")
    }
}

class DeleteMemoryTool : AgentTool {

    override val definition = ToolDefinition(
        name = "delete_memory",
        description =
            "Delete a memory entry by id. Destructive: requires explicit user approval " +
                "and is denied by default in automatic agent runs.",
        parametersJsonSchema = """
            {
              "type": "object",
              "properties": {
                "id": {
                  "type": "integer",
                  "description": "Id of the memory entry to delete",
                  "minimum": 1
                }
              },
              "required": ["id"],
              "additionalProperties": false
            }
        """.trimIndent(),
        policy = ToolPolicy(
            readOnly = false,
            hasSideEffects = true,
            requiresUserApproval = true
        ),
        category = ToolDefinition.CATEGORY_MEMORY,
        uiLabel = "Hapus Memori",
        runningTitle = "Menghapus memori..."
    )

    override suspend fun execute(
        arguments: kotlinx.serialization.json.JsonObject,
        context: ToolContext
    ): ToolOutput {
        val id = arguments["id"]?.jsonPrimitive?.content?.toLongOrNull()
            ?: throw ToolExecutionException("INVALID_ID", "Parameter id harus berupa angka.")
        val existing = context.memoryDao.getById(id)
            ?: throw ToolExecutionException("MEMORY_NOT_FOUND", "Memori dengan id $id tidak ditemukan.")
        context.memoryDao.deleteById(id)
        return ToolOutput("Memori id $id dihapus.", "Dihapus (id $id)")
    }
}

package com.dzeck.ailocal.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    /** CHAT | SEARCH | AGENT (see AppMode). */
    val mode: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("conversationId")]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    /** "user" or "assistant". */
    val role: String,
    val content: String,
    /** Serialized List of ToolEventRecord (kotlinx-serialization). */
    val toolEventsJson: String? = null,
    /** Serialized List of SearchCitation (kotlinx-serialization). */
    val citationsJson: String? = null,
    /** Honest terminal note, e.g. "Dihentikan oleh pengguna". */
    val note: String? = null,
    val createdAt: Long
)

@Entity(tableName = "memories")
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val content: String,
    val category: String = "umum",
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(tableName = "agent_traces", indices = [Index("conversationId"), Index("timestamp")])
data class AgentTraceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long? = null,
    val turnId: String,
    /** TURN_STARTED, MODEL_ROUND_STARTED, TOOL_EXECUTED, TURN_COMPLETED, ... */
    val eventType: String,
    val toolName: String? = null,
    val toolCallId: String? = null,
    val status: String? = null,
    /** Sanitized summary (never secrets, full documents or raw keys). */
    val summary: String = "",
    val durationMs: Long? = null,
    val timestamp: Long
)

package com.dzeck.ailocal.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        MemoryEntity::class,
        AgentTraceEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class DzeckDatabase : RoomDatabase() {

    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun memoryDao(): MemoryDao
    abstract fun agentTraceDao(): AgentTraceDao

    companion object {
        @Volatile
        private var instance: DzeckDatabase? = null

        fun build(context: Context): DzeckDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    DzeckDatabase::class.java,
                    "dzeck.db"
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
    }
}

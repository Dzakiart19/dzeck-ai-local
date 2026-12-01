package com.dzeck.ailocal.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Article
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.HistoryEdu
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Maps tool names to icons and display labels. UI text only - the real
 * execution state always comes from AgentOrchestrator events.
 */
object ToolVisuals {

    fun iconFor(toolName: String): ImageVector = when (toolName) {
        "web_search" -> Icons.Rounded.TravelExplore
        "open_url" -> Icons.Rounded.Language
        "read_webpage" -> Icons.Rounded.MenuBook
        "calculate" -> Icons.Rounded.Calculate
        "get_current_time" -> Icons.Rounded.Schedule
        "get_device_info" -> Icons.Rounded.PhoneAndroid
        "get_battery_status" -> Icons.Rounded.BatteryFull
        "search_memory" -> Icons.Rounded.Psychology
        "save_memory" -> Icons.Rounded.Save
        "update_memory" -> Icons.Rounded.Edit
        "delete_memory" -> Icons.Rounded.Delete
        "list_user_files" -> Icons.Rounded.Folder
        "read_user_file" -> Icons.Rounded.Description
        "summarize_document" -> Icons.Rounded.Summarize
        else -> Icons.Rounded.Article
    }

    fun labelFor(toolName: String): String = when (toolName) {
        "web_search" -> "Pencarian Web"
        "open_url" -> "Buka Tautan"
        "read_webpage" -> "Baca Halaman Web"
        "calculate" -> "Kalkulator"
        "get_current_time" -> "Waktu Saat Ini"
        "get_device_info" -> "Info Perangkat"
        "get_battery_status" -> "Status Baterai"
        "search_memory" -> "Cari Memori"
        "save_memory" -> "Simpan Memori"
        "update_memory" -> "Perbarui Memori"
        "delete_memory" -> "Hapus Memori"
        "list_user_files" -> "Daftar File"
        "read_user_file" -> "Baca File"
        "summarize_document" -> "Ringkas Dokumen"
        else -> toolName
    }

    val attachIcon: ImageVector get() = Icons.Rounded.AttachFile
}

package com.dzeck.ailocal.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dzeck.ailocal.ui.chat.UiToolEvent

/**
 * "Dzeck Computer" side panel (Manus-style). Rendered as an overlay sheet in
 * the chat screen, it shows what one tool execution did: the tool label, a
 * compact function/argument pill, the humanized arguments, a short result
 * preview and the honest terminal status. Prev/next navigates across every
 * tool event of the source message. Everything is derived from
 * `events[index]`; blank fields render as an em dash and an empty list never
 * crashes - the panel just shows quiet placeholders.
 */
@Composable
fun ToolPanel(
    events: List<UiToolEvent>,
    index: Int,
    onNavigate: (Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val total = events.size
    val lastIndex = (total - 1).coerceAtLeast(0)
    val safeIndex = index.coerceIn(0, lastIndex)
    val event = events.getOrNull(safeIndex)

    Surface(
        modifier = modifier,
        // Rounded on the side that faces the chat (start), flat on the
        // screen edge - the Manus rounded side sheet.
        shape = RoundedCornerShape(
            topStart = 22.dp,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
            bottomStart = 22.dp
        ),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 8.dp
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Dzeck Computer",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Tutup panel",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Tool identity block
            if (event != null) {
                ToolInfoBlock(event = event)
            }

            // Content: live progress while running, quiet detail once done.
            ToolDetailArea(
                event = event,
                modifier = Modifier.weight(1f)
            )

            // Prev/next navigation across the tool events of the message.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PanelNavButton(
                    icon = Icons.Rounded.ChevronLeft,
                    contentDescription = "Tool sebelumnya",
                    enabled = total > 1 && safeIndex > 0,
                    onClick = { onNavigate((safeIndex - 1).coerceAtLeast(0)) }
                )
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (total == 0) "\u2014" else "${safeIndex + 1} / $total",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFeatureSettings = "tnum"
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                PanelNavButton(
                    icon = Icons.Rounded.ChevronRight,
                    contentDescription = "Tool berikutnya",
                    enabled = total > 1 && safeIndex < lastIndex,
                    onClick = { onNavigate((safeIndex + 1).coerceAtMost(lastIndex)) }
                )
            }
        }
    }
}

/**
 * Compact identity block: tool icon in a rounded square, the sentence
 * "Dzeck sedang menggunakan <tool>" and a pill with the function name plus
 * its (monospaced) argument summary.
 */
@Composable
private fun ToolInfoBlock(event: UiToolEvent) {
    val humanArgs = remember(event) {
        humanizeArguments(event.toolName, event.argumentsJson)
    }
    // Fall back to the raw JSON when the arguments cannot be humanized, so
    // the pill stays honest instead of hiding information.
    val monoArg = humanArgs ?: event.argumentsJson.trim().takeIf { it.isNotBlank() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier.size(40.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = ToolVisuals.iconFor(event.toolName),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = buildAnnotatedString {
                    append("Dzeck sedang menggunakan ")
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface)) {
                        append(ToolVisuals.labelFor(event.toolName))
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = event.toolName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (monoArg != null) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = monoArg,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Scrollable detail card: arguments, result preview and status. While the
 * event is still running the card shows a quiet centered progress row
 * instead of half-empty fields.
 */
@Composable
private fun ToolDetailArea(
    event: UiToolEvent?,
    modifier: Modifier = Modifier
) {
    val humanArgs = remember(event) {
        humanizeArguments(event?.toolName ?: "", event?.argumentsJson ?: "")
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        if (event != null && event.running) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Berjalan…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PanelFieldLabel("Argumen")
                Text(
                    text = humanArgs ?: "\u2014",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                HorizontalDivider()
                PanelFieldLabel("Hasil")
                Text(
                    text = event?.resultPreview?.takeIf { it.isNotBlank() } ?: "\u2014",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 12,
                    overflow = TextOverflow.Ellipsis
                )
                HorizontalDivider()
                PanelFieldLabel("Status")
                val statusText = buildString {
                    append(statusLabelFor(event))
                    event?.durationMs?.let {
                        append("  ·  ")
                        append(formatDuration(it))
                    }
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                event?.errorCode?.let { code ->
                    Text(
                        text = "Kode error: $code",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun PanelFieldLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun PanelNavButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .size(36.dp)
            .alpha(if (enabled) 1f else 0.3f)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/** Honest terminal status label derived from the real execution status. */
private fun statusLabelFor(event: UiToolEvent?): String = when {
    event == null -> "\u2014"
    event.running -> "Berjalan"
    event.status == "SUCCESS" -> "Selesai"
    event.status == "CANCELLED" -> "Dihentikan"
    event.status == "DENIED" -> "Ditolak"
    else -> "Gagal"
}

/**
 * Converts the raw tool-call JSON arguments into one quiet human-readable
 * line, e.g. {"query":"Dzeck"} -> "Kueri: Dzeck". Returns null when the
 * arguments are empty or cannot be humanized; the UI then hides the line
 * instead of dumping JSON at the user.
 */
private fun humanizeArguments(toolName: String, argsJson: String): String? {
    val trimmed = argsJson.trim()
    if (trimmed.isEmpty()) return null
    return try {
        val obj = org.json.JSONObject(trimmed)
        if (obj.length() == 0) return null

        val knownKeys = linkedMapOf(
            "query" to "Kueri",
            "q" to "Kueri",
            "search_query" to "Kueri",
            "url" to "URL",
            "expression" to "Ekspresi",
            "key" to "Kata kunci",
            "term" to "Istilah",
            "text" to "Teks",
            "name" to "Nama",
            "file_name" to "File",
            "value" to "Nilai"
        )

        val parts = mutableListOf<String>()
        for ((key, label) in knownKeys) {
            if (obj.has(key)) {
                val value = obj.optString(key)
                if (value.isNotBlank()) parts += "$label: $value"
            }
        }
        val handled = knownKeys.keys.toHashSet()
        for (key in obj.keys()) {
            if (key in handled) continue
            val value = obj.opt(key) ?: continue
            val rendered = when (value) {
                is String -> value
                is Boolean, is Int, is Long, is Double -> value.toString()
                else -> null // nested objects/arrays stay hidden, not dumped
            }
            if (!rendered.isNullOrBlank()) {
                val label = key.replace('_', ' ').replaceFirstChar { it.uppercase() }
                parts += "$label: $rendered"
            }
        }
        parts.joinToString(" · ").takeIf { it.isNotBlank() }
    } catch (parseFailure: Exception) {
        null
    }
}

private fun formatDuration(durationMs: Long): String = when {
    durationMs < 1_000 -> "$durationMs ms"
    else -> String.format(java.util.Locale.getDefault(), "%.1f dtk", durationMs / 1000f)
}

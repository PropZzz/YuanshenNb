package app.shixu.feature.assistant

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

enum class MarkdownBlockKind { PARAGRAPH, BULLET, NUMBERED, QUOTE }
data class MarkdownRun(val text: String, val bold: Boolean = false, val code: Boolean = false)
data class MarkdownBlock(val kind: MarkdownBlockKind, val runs: List<MarkdownRun>, val ordinal: String? = null)
fun parseAssistantMarkdown(source: String): List<MarkdownBlock> = source.take(32000).lines().filter { it.isNotBlank() }.map { line ->
    val numbered = Regex("^\\s*(\\d+)\\.\\s+(.+)$").matchEntire(line)
    val kind = when { line.trimStart().startsWith("- ") || line.trimStart().startsWith("* ") -> MarkdownBlockKind.BULLET; numbered != null -> MarkdownBlockKind.NUMBERED; line.trimStart().startsWith("> ") -> MarkdownBlockKind.QUOTE; else -> MarkdownBlockKind.PARAGRAPH }
    val body = when (kind) { MarkdownBlockKind.BULLET, MarkdownBlockKind.QUOTE -> line.trimStart().drop(2); MarkdownBlockKind.NUMBERED -> numbered!!.groupValues[2]; else -> line }
    val runs = mutableListOf<MarkdownRun>()
    var offset = 0
    val tokens = Regex("\\*\\*(.+?)\\*\\*|`([^`]+)`")
    tokens.findAll(body).forEach { token ->
        if (token.range.first > offset) runs += MarkdownRun(body.substring(offset, token.range.first))
        runs += if (token.value.startsWith("**")) MarkdownRun(token.groupValues[1], bold = true) else MarkdownRun(token.groupValues[2], code = true)
        offset = token.range.last + 1
    }
    if (offset < body.length) runs += MarkdownRun(body.substring(offset))
    MarkdownBlock(kind, runs, numbered?.groupValues?.get(1))
}

/** Model content remains text; no HTML, links, images or executable markup. */
@Composable
fun AssistantMarkdown(source: String, modifier: Modifier = Modifier) {
    val blocks = remember(source) { parseAssistantMarkdown(source) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { block ->
            val text = AnnotatedString.Builder().apply { block.runs.forEach { run ->
                pushStyle(SpanStyle(fontWeight = if (run.bold) FontWeight.SemiBold else FontWeight.Normal,
                    fontFamily = if (run.code) FontFamily.Monospace else FontFamily.Default,
                    color = if (run.code) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    background = if (run.code) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Unspecified))
                append(run.text); pop()
            } }.toAnnotatedString()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (block.kind) {
                    MarkdownBlockKind.BULLET -> Text("•", color = MaterialTheme.colorScheme.primary)
                    MarkdownBlockKind.NUMBERED -> Text("${block.ordinal}.", color = MaterialTheme.colorScheme.primary)
                    MarkdownBlockKind.QUOTE -> Text("│", color = MaterialTheme.colorScheme.outline)
                    MarkdownBlockKind.PARAGRAPH -> Unit
                }
                Text(text, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

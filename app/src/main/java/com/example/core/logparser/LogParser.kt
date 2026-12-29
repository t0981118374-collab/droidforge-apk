package com.example.core.logparser

import com.example.model.ErrorBlock
import com.example.model.LogLevel
import com.example.model.LogLine
import java.util.UUID

object LogParser {

    private val errorPatterns = listOf(
        Regex("""FAILURE:\s*Build failed""", RegexOption.IGNORE_CASE),
        Regex("""> Task\s+:\S+\s+FAILED"""),
        Regex("""^e:\s+file:///.*"""),
        Regex("""Exception in thread"""),
        Regex("""CMake Error"""),
        Regex("""clang\+\+:\s*error:"""),
        Regex("""clang:\s*error:"""),
        Regex("""ld\.lld:\s*error:"""),
        Regex("""undefined reference to"""),
        Regex("""##\[error\]"""),
        Regex("""\berror:\s""", RegexOption.IGNORE_CASE),
        Regex("""FATAL EXCEPTION""")
    )

    private val warningPatterns = listOf(
        Regex("""^w:\s"""),
        Regex("""warning:"""),
        Regex("""##\[warning\]"""),
        Regex("""DEPRECATED""", RegexOption.IGNORE_CASE)
    )

    private val sectionPattern = Regex("""^===\s*(.+?)\s*===$|^##\[group\](.+)$|^> Task\s+:(.+)$""")

    fun parseRawLog(rawText: String): Pair<List<LogLine>, List<ErrorBlock>> {
        if (rawText.isBlank()) return emptyList<LogLine>() to emptyList()
        val rawLines = rawText.lines()
        var currentStep = "Build"
        val logLines = rawLines.mapIndexed { idx, line ->
            val cleanLine = line.removePrefix("\uFEFF")
            val sectionMatch = sectionPattern.find(cleanLine.trim())
            if (sectionMatch != null && cleanLine.trim().startsWith("===")) {
                currentStep = sectionMatch.groupValues[1].ifBlank { currentStep }
            } else if (cleanLine.contains("##[group]")) {
                currentStep = cleanLine.substringAfter("##[group]").trim()
            }

            val level = when {
                errorPatterns.any { it.containsMatchIn(cleanLine) } -> LogLevel.ERROR
                warningPatterns.any { it.containsMatchIn(cleanLine) } -> LogLevel.WARNING
                sectionMatch != null -> LogLevel.SECTION
                else -> LogLevel.INFO
            }
            LogLine(
                index = idx,
                text = cleanLine,
                level = level,
                stepName = currentStep
            )
        }

        val blocks = extractErrorBlocks(logLines)
        return logLines to blocks
    }

    fun extractErrorBlocks(lines: List<LogLine>): List<ErrorBlock> {
        if (lines.isEmpty()) return emptyList()
        val errorIndices = lines.filter { it.level == LogLevel.ERROR }.map { it.index }
        if (errorIndices.isEmpty()) return emptyList()

        val mergedRanges = mutableListOf<IntRange>()
        for (idx in errorIndices) {
            val start = (idx - 2).coerceAtLeast(0)
            val end = (idx + 15).coerceAtMost(lines.lastIndex)
            val last = mergedRanges.lastOrNull()
            if (last != null && start <= last.last + 2) {
                mergedRanges[mergedRanges.lastIndex] = last.first..maxOf(last.last, end)
            } else {
                mergedRanges.add(start..end)
            }
        }

        return mergedRanges.mapIndexed { blockIdx, range ->
            val slice = lines.subList(range.first, range.last + 1)
            val primaryError = slice.firstOrNull { it.level == LogLevel.ERROR } ?: slice.first()
            ErrorBlock(
                id = "err_${blockIdx}_${UUID.randomUUID().toString().take(6)}",
                title = primaryError.text.trim().take(120),
                startLineIndex = range.first,
                endLineIndex = range.last,
                stepName = primaryError.stepName,
                lines = slice
            )
        }
    }

    fun formatAllErrorBlocks(blocks: List<ErrorBlock>, githubRunUrl: String? = null): String {
        if (blocks.isEmpty()) return ""
        return buildString {
            if (!githubRunUrl.isNullOrBlank()) {
                appendLine("GitHub Run: $githubRunUrl")
                appendLine()
            }
            blocks.forEachIndexed { index, block ->
                appendLine("--- Error Block #${index + 1} [${block.stepName}] (lines ${block.startLineIndex + 1}..${block.endLineIndex + 1}) ---")
                block.lines.forEach { appendLine(it.text) }
                appendLine()
            }
        }.trim()
    }
}

package com.example.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalIdePalette

/**
 * Bridge connecting editor toolbar actions (snippet insert, undo, redo) to the active code editor.
 * Backed by a crash-free native Compose editor (no Chromium WebView renderer process).
 */
class EditorBridgeHandle {
    internal var onInsertText: ((String) -> Unit)? = null
    internal var onUndo: (() -> Unit)? = null
    internal var onRedo: (() -> Unit)? = null

    fun insertText(snippet: String) {
        onInsertText?.invoke(snippet)
    }

    fun undo() {
        onUndo?.invoke()
    }

    fun redo() {
        onRedo?.invoke()
    }
}

@Composable
fun CodeEditorWebView(
    filePath: String,
    content: String,
    wordWrap: Boolean,
    bridgeHandle: EditorBridgeHandle,
    onContentChanged: (String) -> Unit,
    onSelectionChanged: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIdePalette.current
    val ext = remember(filePath) { filePath.substringAfterLast('.', "").lowercase() }

    var textFieldValue by remember(filePath) { mutableStateOf(TextFieldValue(content)) }
    var undoStack by remember(filePath) { mutableStateOf(listOf(TextFieldValue(content))) }
    var redoStack by remember(filePath) { mutableStateOf(emptyList<TextFieldValue>()) }
    var textLayoutResult by remember(filePath) { mutableStateOf<TextLayoutResult?>(null) }
    var editorHeightPx by remember(filePath) { mutableIntStateOf(0) }
    val density = LocalDensity.current

    // Sync external content updates (e.g., AI patch applied or snapshot reverted)
    LaunchedEffect(filePath, content) {
        if (content != textFieldValue.text) {
            val safePos = textFieldValue.selection.end.coerceIn(0, content.length)
            val updated = TextFieldValue(text = content, selection = TextRange(safePos))
            textFieldValue = updated
            undoStack = (undoStack + updated).takeLast(60)
            redoStack = emptyList()
        }
    }

    DisposableEffect(bridgeHandle, filePath) {
        bridgeHandle.onInsertText = { snippet ->
            val current = textFieldValue
            val start = current.selection.min.coerceIn(0, current.text.length)
            val end = current.selection.max.coerceIn(0, current.text.length)
            val nextText = buildString {
                append(current.text, 0, start)
                append(snippet)
                append(current.text, end, current.text.length)
            }
            val nextPos = start + snippet.length
            val nextValue = TextFieldValue(text = nextText, selection = TextRange(nextPos))
            undoStack = (undoStack + nextValue).takeLast(60)
            redoStack = emptyList()
            textFieldValue = nextValue
            onContentChanged(nextText)
            onSelectionChanged("")
        }
        bridgeHandle.onUndo = {
            if (undoStack.size > 1) {
                val popped = undoStack.last()
                val newUndo = undoStack.dropLast(1)
                val restored = newUndo.last()
                undoStack = newUndo
                redoStack = (redoStack + popped).takeLast(60)
                textFieldValue = restored
                onContentChanged(restored.text)
                onSelectionChanged("")
            }
        }
        bridgeHandle.onRedo = {
            if (redoStack.isNotEmpty()) {
                val next = redoStack.last()
                redoStack = redoStack.dropLast(1)
                undoStack = (undoStack + next).takeLast(60)
                textFieldValue = next
                onContentChanged(next.text)
                onSelectionChanged("")
            }
        }
        onDispose {
            bridgeHandle.onInsertText = null
            bridgeHandle.onUndo = null
            bridgeHandle.onRedo = null
        }
    }

    val syntaxColors = remember(palette) {
        SyntaxColors(
            keyword = palette.aiAccent,
            string = Color(0xFFA5D6FF),
            comment = Color(0xFF6E7681),
            number = Color(0xFF79C0FF),
            type = Color(0xFFFFA657),
            function = palette.primaryAccent,
            annotation = palette.warning,
            tag = palette.success
        )
    }

    val visualTransformation = remember(ext, syntaxColors) {
        SyntaxHighlightTransformation(extension = ext, colors = syntaxColors)
    }

    val verticalScroll = rememberScrollState()
    val horizontalScroll = rememberScrollState()
    val textMeasurer = rememberTextMeasurer()

    val codeTextStyle = remember(palette.textPrimary) {
        TextStyle(
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 13.sp,
            lineHeight = 20.sp,
            color = palette.textPrimary,
            letterSpacing = 0.sp
        )
    }
    val gutterTextStyle = remember(palette.textMuted) {
        TextStyle(
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 11.5.sp,
            lineHeight = 20.sp,
            color = palette.textMuted,
            textAlign = TextAlign.End
        )
    }

    val lineCount = remember(textFieldValue.text) {
        textFieldValue.text.count { it == '\n' } + 1
    }
    val gutterWidth = remember(lineCount) {
        val digits = lineCount.toString().length.coerceAtLeast(2)
        (digits * 9 + 18).dp
    }

    val activeLogicalLine = remember(textFieldValue.text, textFieldValue.selection.end) {
        val end = textFieldValue.selection.end.coerceIn(0, textFieldValue.text.length)
        var line = 0
        for (i in 0 until end) {
            if (textFieldValue.text[i] == '\n') line++
        }
        line
    }

    val lineStartOffsets = remember(textFieldValue.text) {
        buildList {
            add(0)
            val txt = textFieldValue.text
            for (i in txt.indices) {
                if (txt[i] == '\n') add(i + 1)
            }
        }
    }

    Row(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
            .verticalScroll(verticalScroll)
            .testTag("native_code_editor")
    ) {
        // Line-number gutter aligned cleanly with text layout
        val gutterHeight = with(density) { editorHeightPx.toDp() }.coerceAtLeast(420.dp)
        Box(
            modifier = Modifier
                .width(gutterWidth)
                .height(gutterHeight)
                .background(palette.background)
                .drawBehind {
                    val rightBorderX = size.width - 0.5.dp.toPx()
                    drawLine(
                        color = palette.border,
                        start = Offset(rightBorderX, 0f),
                        end = Offset(rightBorderX, size.height),
                        strokeWidth = 1.dp.toPx()
                    )

                    val topPadding = 12.dp.toPx()
                    val rightPadding = 8.dp.toPx()
                    val layout = textLayoutResult
                    val fallbackLineHeight = 20.sp.toPx()

                    for (idx in lineStartOffsets.indices) {
                        val y = if (layout != null && lineStartOffsets[idx] <= layout.layoutInput.text.length) {
                            val visualLine = layout.getLineForOffset(lineStartOffsets[idx])
                            topPadding + layout.getLineTop(visualLine)
                        } else {
                            topPadding + idx * fallbackLineHeight
                        }

                        if (idx == activeLogicalLine) {
                            drawRect(
                                color = palette.surfaceElevated.copy(alpha = 0.7f),
                                topLeft = Offset(0f, y),
                                size = Size(size.width - 1.dp.toPx(), fallbackLineHeight)
                            )
                        }

                        val measured = textMeasurer.measure(
                            text = (idx + 1).toString(),
                            style = gutterTextStyle.copy(
                                color = if (idx == activeLogicalLine) palette.textPrimary else palette.textMuted
                            )
                        )
                        drawText(
                            textLayoutResult = measured,
                            topLeft = Offset(
                                x = size.width - rightPadding - measured.size.width,
                                y = y + ((fallbackLineHeight - measured.size.height) / 2f).coerceAtLeast(0f)
                            )
                        )
                    }
                }
        )

        val editorBoxModifier = if (wordWrap) {
            Modifier
                .weight(1f)
                .fillMaxWidth()
        } else {
            Modifier
                .weight(1f)
                .horizontalScroll(horizontalScroll)
        }

        Box(
            modifier = editorBoxModifier
                .onSizeChanged { editorHeightPx = it.height }
                .drawBehind {
                    val layout = textLayoutResult ?: return@drawBehind
                    val topPadding = 12.dp.toPx()
                    val offset = lineStartOffsets.getOrNull(activeLogicalLine) ?: return@drawBehind
                    if (offset <= layout.layoutInput.text.length) {
                        val visualLine = layout.getLineForOffset(offset)
                        val lineTop = topPadding + layout.getLineTop(visualLine)
                        val lineBottom = topPadding + layout.getLineBottom(visualLine)
                        drawRect(
                            color = palette.surface,
                            topLeft = Offset(0f, lineTop),
                            size = Size(size.width, (lineBottom - lineTop).coerceAtLeast(20.sp.toPx()))
                        )
                    }
                }
                .padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            BasicTextField(
                value = textFieldValue,
                onValueChange = { next ->
                    val textChanged = next.text != textFieldValue.text
                    textFieldValue = next
                    if (textChanged) {
                        undoStack = (undoStack + next).takeLast(60)
                        redoStack = emptyList()
                        onContentChanged(next.text)
                    }
                    val selMin = next.selection.min.coerceIn(0, next.text.length)
                    val selMax = next.selection.max.coerceIn(0, next.text.length)
                    val selected = if (selMin != selMax) next.text.substring(selMin, selMax) else ""
                    onSelectionChanged(selected)
                },
                textStyle = codeTextStyle,
                cursorBrush = SolidColor(palette.primaryAccent),
                visualTransformation = visualTransformation,
                minLines = 20,
                onTextLayout = { textLayoutResult = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("code_editor_text_field")
            )
        }
    }
}

private data class SyntaxColors(
    val keyword: Color,
    val string: Color,
    val comment: Color,
    val number: Color,
    val type: Color,
    val function: Color,
    val annotation: Color,
    val tag: Color
)

private class SyntaxHighlightTransformation(
    private val extension: String,
    private val colors: SyntaxColors
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        // Skip coloring on very large files to keep typing smooth and memory low
        if (raw.length > 120_000 || raw.isEmpty()) {
            return TransformedText(text, OffsetMapping.Identity)
        }
        val highlighted = highlightSinglePass(raw, extension, colors)
        return TransformedText(highlighted, OffsetMapping.Identity)
    }
}

private fun highlightSinglePass(
    text: String,
    ext: String,
    colors: SyntaxColors
): AnnotatedString {
    val builder = AnnotatedString.Builder(text)
    val n = text.length
    val supportsSlashComments = ext in setOf("kt", "kts", "java", "cpp", "cc", "c", "h", "hpp", "js", "ts", "gradle")
    val supportsHashComments = ext in setOf("yml", "yaml", "properties", "sh", "cmake", "py", "gitignore", "toml", "pro")
    val isXml = ext == "xml" || ext == "html"

    var i = 0
    while (i < n) {
        val ch = text[i]

        // XML/HTML tags & comments
        if (isXml && ch == '<') {
            if (i + 3 < n && text[i + 1] == '!' && text[i + 2] == '-' && text[i + 3] == '-') {
                val end = text.indexOf("-->", i + 4).let { if (it == -1) n else it + 3 }
                builder.addStyle(SpanStyle(color = colors.comment, fontStyle = FontStyle.Italic), i, end)
                i = end
                continue
            }
            val end = text.indexOf('>', i + 1).let { if (it == -1) n else it + 1 }
            builder.addStyle(SpanStyle(color = colors.tag), i, end)
            i = end
            continue
        }

        // Line comment //
        if (supportsSlashComments && ch == '/' && i + 1 < n && text[i + 1] == '/') {
            val end = text.indexOf('\n', i + 2).let { if (it == -1) n else it }
            builder.addStyle(SpanStyle(color = colors.comment, fontStyle = FontStyle.Italic), i, end)
            i = end
            continue
        }

        // Block comment /* ... */
        if (supportsSlashComments && ch == '/' && i + 1 < n && text[i + 1] == '*') {
            val end = text.indexOf("*/", i + 2).let { if (it == -1) n else it + 2 }
            builder.addStyle(SpanStyle(color = colors.comment, fontStyle = FontStyle.Italic), i, end)
            i = end
            continue
        }

        // Hash comment #
        if (supportsHashComments && ch == '#') {
            val end = text.indexOf('\n', i + 1).let { if (it == -1) n else it }
            builder.addStyle(SpanStyle(color = colors.comment, fontStyle = FontStyle.Italic), i, end)
            i = end
            continue
        }

        // Triple-quoted raw string """..."""
        if (ch == '"' && i + 2 < n && text[i + 1] == '"' && text[i + 2] == '"') {
            val end = text.indexOf("\"\"\"", i + 3).let { if (it == -1) n else it + 3 }
            builder.addStyle(SpanStyle(color = colors.string), i, end)
            i = end
            continue
        }

        // Quoted strings & chars
        if (ch == '"' || ch == '\'') {
            var j = i + 1
            while (j < n) {
                val c = text[j]
                if (c == '\\' && j + 1 < n) {
                    j += 2
                    continue
                }
                if (c == ch) {
                    j++
                    break
                }
                if (c == '\n') break
                j++
            }
            builder.addStyle(SpanStyle(color = colors.string), i, j)
            i = j
            continue
        }

        // Annotations (@Composable, @Test, etc.)
        if (ch == '@' && i + 1 < n && text[i + 1].isLetter()) {
            var j = i + 1
            while (j < n && (text[j].isLetterOrDigit() || text[j] == '_')) j++
            builder.addStyle(SpanStyle(color = colors.annotation), i, j)
            i = j
            continue
        }

        // Identifiers, keywords, types, functions
        if (ch.isLetter() || ch == '_') {
            var j = i + 1
            while (j < n && (text[j].isLetterOrDigit() || text[j] == '_')) j++
            val word = text.substring(i, j)
            when {
                word in CODE_KEYWORDS -> {
                    builder.addStyle(SpanStyle(color = colors.keyword, fontWeight = FontWeight.SemiBold), i, j)
                }
                word.length > 1 && word[0].isUpperCase() && word.any { it.isLowerCase() } -> {
                    builder.addStyle(SpanStyle(color = colors.type), i, j)
                }
                j < n && text[j] == '(' -> {
                    builder.addStyle(SpanStyle(color = colors.function), i, j)
                }
            }
            i = j
            continue
        }

        // Numbers
        if (ch.isDigit()) {
            var j = i + 1
            while (j < n && (text[j].isLetterOrDigit() || text[j] == '.' || text[j] == '_')) j++
            builder.addStyle(SpanStyle(color = colors.number), i, j)
            i = j
            continue
        }

        i++
    }
    return builder.toAnnotatedString()
}

private val CODE_KEYWORDS = setOf(
    // Kotlin / Java
    "package", "import", "class", "interface", "object", "data", "sealed", "enum", "fun",
    "val", "var", "const", "override", "private", "public", "protected", "internal",
    "suspend", "inline", "reified", "crossinline", "noinline", "companion", "init",
    "return", "if", "else", "when", "for", "while", "do", "break", "continue", "in",
    "is", "as", "try", "catch", "finally", "throw", "true", "false", "null", "this",
    "super", "by", "where", "typealias", "expect", "actual", "open", "abstract",
    // C / C++ / CMake
    "include", "extern", "void", "int", "long", "float", "double", "bool", "char",
    "auto", "struct", "namespace", "using", "constexpr", "static", "nullptr",
    "cmake_minimum_required", "project", "add_library", "target_link_libraries", "find_library",
    // Gradle / YAML
    "plugins", "android", "defaultConfig", "buildTypes", "buildFeatures", "dependencies",
    "implementation", "testImplementation", "androidTestImplementation", "debugImplementation",
    "alias", "runs-on", "steps", "uses", "with", "run", "name", "on", "jobs", "env"
)

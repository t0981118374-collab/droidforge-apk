package com.example.data.remote.gemini

import com.example.data.remote.NetworkModule
import com.example.model.AiPatchProposal
import com.example.model.ChatMessage
import com.example.model.DEFAULT_DROIDFORGE_SYSTEM_PROMPT
import com.example.model.FunctionCallChip
import com.example.model.GeminiModelOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.TimeUnit

class QuotaExceededException(message: String) : IllegalStateException(message)
class ModelTimeoutException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

interface GeminiToolDelegate {
    fun listFiles(path: String): String
    fun readFile(path: String, startLine: Int?, endLine: Int?): String
    fun proposePatch(path: String, targetBlock: String, replacementBlock: String, summary: String): AiPatchProposal?
    fun createOrUpdateFile(path: String, content: String): String
    fun deleteFile(path: String): String
    suspend fun triggerBuild(): String
}

data class GeminiRequestOptions(
    val systemPrompt: String = DEFAULT_DROIDFORGE_SYSTEM_PROMPT,
    val useSystemPrompt: Boolean = true,
    val thinkingBudget: Int = -1,
    val temperature: Float = 0.3f,
    val maxOutputTokens: Int = 4096
)

data class GeminiAgentResult(
    val assistantText: String,
    val toolChips: List<FunctionCallChip>,
    val proposals: List<AiPatchProposal>
)

class GeminiApiClient {

    // Streaming SSE client: keeps socket alive while thinking/output tokens stream in.
    private val streamClient = NetworkModule.httpClient.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    // Non-streaming fallback client: generous timeout for heavy reasoning models.
    private val nonStreamClient = NetworkModule.httpClient.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    private val probeClient = NetworkModule.httpClient.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val baseUrl = "https://generativelanguage.googleapis.com/v1beta"

    private fun scrubKey(text: String, apiKey: String): String {
        return if (apiKey.isNotBlank()) text.replace(apiKey, "[REDACTED]") else text
    }

    suspend fun fetchSupportedModels(apiKey: String): Result<List<GeminiModelOption>> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(apiKey.isNotBlank()) { "GEMINI_API_KEY trống" }
                val url = "$baseUrl/models?key=$apiKey&pageSize=100"
                val req = Request.Builder().url(url).get().build()
                probeClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val msg = runCatching {
                            JSONObject(body).getJSONObject("error").getString("message")
                        }.getOrDefault("HTTP ${resp.code}")
                        throw IllegalStateException(msg)
                    }
                    val arr = JSONObject(body).optJSONArray("models") ?: JSONArray()
                    val options = mutableListOf<GeminiModelOption>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val rawName = obj.optString("name", "").removePrefix("models/")
                        if (rawName.isBlank()) continue
                        val methods = obj.optJSONArray("supportedGenerationMethods") ?: JSONArray()
                        val supportsGenerate = (0 until methods.length()).any {
                            methods.getString(it) == "generateContent"
                        }
                        if (!supportsGenerate) continue
                        if (rawName.contains("embedding") ||
                            rawName.contains("aqa") ||
                            rawName.contains("imagen") ||
                            rawName.contains("tts") ||
                            rawName.contains("image") ||
                            rawName.contains("nano-banana") ||
                            rawName.contains("lyria") ||
                            rawName.contains("transcribe") ||
                            rawName.contains("deep-research") ||
                            rawName.contains("robotics") ||
                            rawName.contains("computer-use") ||
                            rawName.contains("antigravity")
                        ) {
                            continue
                        }
                        val displayName = obj.optString("displayName", rawName)
                        val desc = obj.optString("description", "")
                        val lower = rawName.lowercase()
                        val freeFriendly = lower.contains("flash") ||
                            lower.contains("lite") ||
                            lower.contains("helium") ||
                            lower.contains("hydrogen") ||
                            lower.contains("gemma")
                        options.add(
                            GeminiModelOption(
                                id = rawName,
                                displayName = displayName,
                                description = desc,
                                isFreeTierFriendly = freeFriendly
                            )
                        )
                    }
                    options.sortedWith(
                        compareBy<GeminiModelOption> {
                            when (it.id) {
                                "gemini-3.5-flash-lite" -> 0
                                "gemini-flash-lite-latest" -> 1
                                "gemini-3.8-flash" -> 2
                                "gemini-helium" -> 3
                                else -> if (it.isFreeTierFriendly) 4 else 5
                            }
                        }.thenBy { it.id }
                    )
                }
            }.recoverCatching { err ->
                throw IllegalStateException(scrubKey(err.message ?: "Lỗi kết nối", apiKey), err)
            }
        }

    suspend fun testConnection(apiKey: String, model: String = "gemini-3.5-flash-lite"): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val trimmedKey = apiKey.trim()
                require(trimmedKey.isNotBlank()) { "GEMINI_API_KEY trống" }
                val models = fetchSupportedModels(trimmedKey).getOrElse { err ->
                    val raw = scrubKey(err.message.orEmpty(), trimmedKey)
                    val friendly = when {
                        raw.contains("API key not valid", ignoreCase = true) || raw.contains("API_KEY_INVALID", ignoreCase = true) ->
                            "Key không hợp lệ với Google AI Studio API ($raw). Lưu ý: key AI Studio tiêu chuẩn thường bắt đầu bằng AIza..."
                        raw.contains("403") || raw.contains("PERMISSION_DENIED", ignoreCase = true) ->
                            "Key bị từ chối quyền truy cập (403): $raw"
                        raw.contains("401") || raw.contains("UNAUTHENTICATED", ignoreCase = true) ->
                            "Key chưa được xác thực (401): $raw"
                        else -> raw.ifBlank { "Lỗi kết nối Gemini API" }
                    }
                    throw IllegalStateException(friendly)
                }

                // Live ping the selected model so 503/404/timeout are caught immediately
                val targetModel = model.ifBlank { "gemini-3.5-flash-lite" }
                val pingBody = JSONObject().put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "OK")))
                    )
                )
                val pingUrl = "$baseUrl/models/$targetModel:generateContent?key=$trimmedKey"
                val pingReq = Request.Builder()
                    .url(pingUrl)
                    .post(pingBody.toString().toRequestBody(jsonMediaType))
                    .build()

                val pingError = runCatching {
                    probeClient.newCall(pingReq).execute().use { resp ->
                        if (resp.isSuccessful) {
                            null
                        } else {
                            val body = resp.body?.string().orEmpty()
                            val msg = runCatching {
                                JSONObject(body).getJSONObject("error").getString("message")
                            }.getOrDefault("HTTP ${resp.code}")
                            "HTTP ${resp.code}: ${scrubKey(msg, trimmedKey)}"
                        }
                    }
                }.getOrElse { ex ->
                    if (ex is SocketTimeoutException) "Quá thời gian phản hồi (>30s)"
                    else scrubKey(ex.message ?: "Lỗi mạng", trimmedKey)
                }

                if (pingError == null) {
                    "OK • Key hợp lệ (${models.size} model) & $targetModel phản hồi tốt"
                } else {
                    throw IllegalStateException(
                        "Key hợp lệ (${models.size} model) nhưng $targetModel đang lỗi ($pingError). Hãy đổi sang gemini-3.5-flash-lite."
                    )
                }
            }
        }

    suspend fun runAgentChat(
        apiKey: String,
        model: String,
        userPrompt: String,
        contextSummary: String,
        delegate: GeminiToolDelegate,
        onToolProgress: (FunctionCallChip) -> Unit,
        options: GeminiRequestOptions = GeminiRequestOptions(),
        conversationHistory: List<ChatMessage> = emptyList(),
        onStreamStatus: (String) -> Unit = {}
    ): Result<GeminiAgentResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(apiKey.isNotBlank()) { "Vui lòng nhập GEMINI_API_KEY trong Tab Projects -> Vault." }

            val contents = buildSanitizedContents(conversationHistory, contextSummary, userPrompt)

            val collectedChips = mutableListOf<FunctionCallChip>()
            val collectedProposals = mutableListOf<AiPatchProposal>()
            var finalAssistantText = ""
            var includeThinkingConfig = options.thinkingBudget >= 0

            // Multi-turn function calling loop (max 8 rounds)
            for (round in 0 until 8) {
                coroutineContext.ensureActive()
                val responseJson = executeGenerateContentWithRetry(
                    apiKey = apiKey,
                    model = model,
                    contents = contents,
                    options = options,
                    includeThinkingConfig = includeThinkingConfig,
                    onStreamStatus = onStreamStatus
                ).getOrElse { err ->
                    if (err is CancellationException) throw err
                    val msg = err.message.orEmpty()
                    val thinkingRejected = includeThinkingConfig &&
                        (msg.contains("thinking", ignoreCase = true) ||
                            msg.contains("thinkingConfig", ignoreCase = true) ||
                            msg.contains("thinking_budget", ignoreCase = true))
                    if (thinkingRejected) {
                        includeThinkingConfig = false
                        executeGenerateContentWithRetry(
                            apiKey = apiKey,
                            model = model,
                            contents = contents,
                            options = options,
                            includeThinkingConfig = false,
                            onStreamStatus = onStreamStatus
                        ).getOrThrow()
                    } else {
                        throw err
                    }
                }

                val candidates = responseJson.optJSONArray("candidates")
                if (candidates == null || candidates.length() == 0) {
                    throw IllegalStateException("Gemini không trả về phản hồi.")
                }

                val modelContent = candidates.getJSONObject(0).getJSONObject("content")
                if (!modelContent.has("role")) {
                    modelContent.put("role", "model")
                }
                contents.put(modelContent)

                val parts = modelContent.optJSONArray("parts") ?: JSONArray()
                val functionCalls = mutableListOf<Pair<String, JSONObject>>()
                val textAccumulator = StringBuilder()

                for (i in 0 until parts.length()) {
                    val part = parts.getJSONObject(i)
                    if (part.has("text") && !part.optBoolean("thought", false)) {
                        textAccumulator.append(part.getString("text"))
                    }
                    if (part.has("functionCall")) {
                        val fc = part.getJSONObject("functionCall")
                        val fnName = fc.getString("name")
                        val fnArgs = fc.optJSONObject("args") ?: JSONObject()
                        functionCalls.add(fnName to fnArgs)
                    }
                }

                if (functionCalls.isEmpty()) {
                    finalAssistantText = textAccumulator.toString().trim()
                    break
                }

                val functionResponseParts = JSONArray()
                for ((fnName, args) in functionCalls) {
                    val chipLabel = formatToolProgressLabel(fnName, args)
                    val chip = FunctionCallChip(
                        id = UUID.randomUUID().toString().take(8),
                        toolName = fnName,
                        label = chipLabel,
                        isCompleted = false
                    )
                    onToolProgress(chip)

                    val resultText = executeFunction(fnName, args, delegate, collectedProposals)
                    val doneChip = chip.copy(isCompleted = true)
                    collectedChips.add(doneChip)
                    onToolProgress(doneChip)

                    functionResponseParts.put(
                        JSONObject().apply {
                            put(
                                "functionResponse",
                                JSONObject().apply {
                                    put("name", fnName)
                                    put(
                                        "response",
                                        JSONObject().put("result", resultText)
                                    )
                                }
                            )
                        }
                    )
                }

                contents.put(
                    JSONObject().apply {
                        put("role", "user")
                        put("parts", functionResponseParts)
                    }
                )
            }

            if (finalAssistantText.isBlank()) {
                finalAssistantText = if (collectedProposals.isNotEmpty()) {
                    "Đã tạo ${collectedProposals.size} đề xuất chỉnh sửa code. Bạn có thể xem Diff và bấm Áp dụng."
                } else {
                    "Đã hoàn thành thao tác trên dự án."
                }
            }

            GeminiAgentResult(
                assistantText = finalAssistantText,
                toolChips = collectedChips,
                proposals = collectedProposals
            )
        }
    }

    private suspend fun executeFunction(
        fnName: String,
        args: JSONObject,
        delegate: GeminiToolDelegate,
        proposalsOut: MutableList<AiPatchProposal>
    ): String {
        return when (fnName) {
            "list_files" -> delegate.listFiles(args.optString("path", ""))
            "read_file" -> {
                val path = args.optString("path", "")
                val start = if (args.has("start_line")) args.optInt("start_line") else null
                val end = if (args.has("end_line")) args.optInt("end_line") else null
                delegate.readFile(path, start, end)
            }
            "patch_file" -> {
                val path = args.optString("path", "")
                val targetBlock = args.optString("target_block", "")
                val replacementBlock = args.optString("replacement_block", "")
                val summary = args.optString("summary", "Cập nhật $path")
                val proposal = delegate.proposePatch(path, targetBlock, replacementBlock, summary)
                if (proposal != null) {
                    proposalsOut.add(proposal)
                    "Patch proposal ${proposal.id} created (+${proposal.addedLines}/-${proposal.removedLines}) for $path. Awaiting user confirmation."
                } else {
                    "Failed to create patch for $path: target_block not found or file is binary/missing."
                }
            }
            "create_file" -> {
                val path = args.optString("path", "")
                val content = args.optString("content", "")
                delegate.createOrUpdateFile(path, content)
            }
            "delete_file" -> {
                val path = args.optString("path", "")
                delegate.deleteFile(path)
            }
            "trigger_build" -> delegate.triggerBuild()
            else -> "Unknown function: $fnName"
        }
    }

    private fun formatToolProgressLabel(fnName: String, args: JSONObject): String {
        val path = args.optString("path", "").substringAfterLast('/')
        return when (fnName) {
            "list_files" -> "Đang quét cây thư mục ${if (path.isBlank()) "dự án" else path}..."
            "read_file" -> "Đang đọc `$path`..."
            "patch_file" -> "Đang tạo patch cho `$path`..."
            "create_file" -> "Đang tạo file `$path`..."
            "delete_file" -> "Đang xóa `$path`..."
            "trigger_build" -> "Đang đẩy delta & chạy GitHub Actions..."
            else -> "Đang chạy $fnName..."
        }
    }

    internal fun buildSanitizedContents(
        conversationHistory: List<ChatMessage>,
        contextSummary: String,
        userPrompt: String
    ): JSONArray {
        val contents = JSONArray()
        val filtered = conversationHistory
            .filter {
                !it.isError &&
                    it.id != "welcome_msg" &&
                    it.text.isNotBlank() &&
                    it.text.trim() != "Đã dừng phản hồi AI."
            }
            .takeLast(16)
            .dropWhile { !it.isUser }

        val mergedRoles = mutableListOf<Pair<String, StringBuilder>>()
        for (msg in filtered) {
            val role = if (msg.isUser) "user" else "model"
            val chunk = msg.text.take(6000)
            val last = mergedRoles.lastOrNull()
            if (last != null && last.first == role) {
                last.second.append("\n\n").append(chunk)
            } else {
                mergedRoles.add(role to StringBuilder(chunk))
            }
        }
        // Ensure we don't end history with a "user" turn right before appending the new "user" turn
        if (mergedRoles.lastOrNull()?.first == "user") {
            mergedRoles.removeAt(mergedRoles.lastIndex)
        }
        for ((role, textBuilder) in mergedRoles) {
            contents.put(
                JSONObject().apply {
                    put("role", role)
                    put("parts", JSONArray().put(JSONObject().put("text", textBuilder.toString())))
                }
            )
        }

        val fullUserText = buildString {
            if (contextSummary.isNotBlank()) {
                appendLine("[Ngữ cảnh IDE hiện tại]")
                appendLine(contextSummary)
                appendLine()
            }
            append(userPrompt)
        }
        contents.put(
            JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().put(JSONObject().put("text", fullUserText)))
            }
        )
        return contents
    }

    private fun buildGenerateRequestBody(
        contents: JSONArray,
        options: GeminiRequestOptions,
        includeThinkingConfig: Boolean
    ): JSONObject {
        val generationConfig = JSONObject().apply {
            put("temperature", options.temperature.toDouble().coerceIn(0.0, 2.0))
            put("maxOutputTokens", options.maxOutputTokens.coerceIn(256, 32768))
            if (includeThinkingConfig && options.thinkingBudget >= 0) {
                put(
                    "thinkingConfig",
                    JSONObject().put("thinkingBudget", options.thinkingBudget)
                )
            }
        }
        return JSONObject().apply {
            if (options.useSystemPrompt && options.systemPrompt.isNotBlank()) {
                put("system_instruction", buildSystemInstruction(options.systemPrompt))
            }
            put("contents", contents)
            put("tools", buildToolDeclarations())
            put("generationConfig", generationConfig)
        }
    }

    private suspend fun executeGenerateContentWithRetry(
        apiKey: String,
        model: String,
        contents: JSONArray,
        options: GeminiRequestOptions,
        includeThinkingConfig: Boolean,
        onStreamStatus: (String) -> Unit
    ): Result<JSONObject> {
        val requestBody = buildGenerateRequestBody(contents, options, includeThinkingConfig)
        val bodyJson = requestBody.toString()

        // Try SSE streaming first (prevents read timeouts while reasoning/generating).
        var lastError: Throwable? = null
        for (attempt in 0..1) {
            coroutineContext.ensureActive()
            val streamRes = executeStreamGenerateContent(apiKey, model, bodyJson, onStreamStatus)
            if (streamRes.isSuccess) return streamRes

            val err = streamRes.exceptionOrNull()!!
            if (err is CancellationException) throw err
            lastError = err

            val msg = err.message.orEmpty()
            val sseUnsupported = msg.contains("SSE_UNSUPPORTED")
            if (sseUnsupported) {
                // Immediately fall back to non-streaming with 120s read timeout
                onStreamStatus("Đang nhận phản hồi từ $model...")
                return executeNonStreamGenerateContent(apiKey, model, bodyJson)
            }

            // Retry once on transient 503/504 overload
            val isTransient = msg.contains("(503)") || msg.contains("(504)") ||
                msg.contains("HTTP 503") || msg.contains("HTTP 504")
            if (isTransient && attempt == 0) {
                onStreamStatus("$model đang bận, tự động thử lại...")
                delay(1500L)
                continue
            }
            break
        }
        return Result.failure(lastError ?: IllegalStateException("Lỗi gọi Gemini API"))
    }

    private suspend fun executeStreamGenerateContent(
        apiKey: String,
        model: String,
        bodyJson: String,
        onStreamStatus: (String) -> Unit
    ): Result<JSONObject> = runCatching {
        val url = "$baseUrl/models/$model:streamGenerateContent?alt=sse&key=$apiKey"
        val req = Request.Builder()
            .url(url)
            .header("Accept", "text/event-stream")
            .post(bodyJson.toRequestBody(jsonMediaType))
            .build()

        val call = streamClient.newCall(req)
        val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                call.cancel()
            }
        }
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    if (resp.code == 405 || resp.code == 501) {
                        throw IllegalStateException("SSE_UNSUPPORTED")
                    }
                    val errMsg = runCatching {
                        JSONObject(body).getJSONObject("error").getString("message")
                    }.getOrDefault("Gemini API lỗi HTTP ${resp.code}")
                    val safeMsg = scrubKey(errMsg, apiKey)
                    if (resp.code == 429) {
                        throw QuotaExceededException("Hết quota/RPM (429): $safeMsg")
                    }
                    if (resp.code == 400 && safeMsg.contains("stream", ignoreCase = true)) {
                        throw IllegalStateException("SSE_UNSUPPORTED")
                    }
                    val hint = when (resp.code) {
                        503 -> "Model $model đang quá tải (503). Hãy đổi sang gemini-3.5-flash-lite hoặc thử lại sau. ($safeMsg)"
                        504 -> "Máy chủ $model phản hồi quá hạn (504). Hãy thử lại hoặc đổi sang gemini-3.5-flash-lite. ($safeMsg)"
                        404 -> "Model $model không còn khả dụng (404). Hãy đổi sang gemini-3.5-flash-lite. ($safeMsg)"
                        else -> "HTTP ${resp.code}: $safeMsg"
                    }
                    throw IllegalStateException(hint)
                }

                val respBody = resp.body ?: throw IllegalStateException("SSE_UNSUPPORTED")
                val mergedParts = mutableListOf<JSONObject>()
                val sseDataBuffer = StringBuilder()
                var emittedThoughtStatus = false
                var totalTextChars = 0
                var lastStatusEmitAt = 0L

                respBody.byteStream().bufferedReader(Charsets.UTF_8).use { reader ->
                    while (true) {
                        coroutineContext.ensureActive()
                        val line = reader.readLine() ?: break
                        if (line.startsWith("data:")) {
                            val payload = line.removePrefix("data:").trimStart()
                            if (payload == "[DONE]") break
                            if (sseDataBuffer.isNotEmpty()) sseDataBuffer.append('\n')
                            sseDataBuffer.append(payload)
                        } else if (line.isBlank() && sseDataBuffer.isNotEmpty()) {
                            val chunkStr = sseDataBuffer.toString().trim()
                            sseDataBuffer.setLength(0)
                            if (chunkStr.isNotEmpty() && chunkStr != "[DONE]") {
                                val chunkStats = appendSseChunkParts(chunkStr, mergedParts)
                                if (chunkStats.sawThought && !emittedThoughtStatus) {
                                    emittedThoughtStatus = true
                                    onStreamStatus("$model đang suy luận...")
                                }
                                if (chunkStats.addedTextChars > 0) {
                                    totalTextChars += chunkStats.addedTextChars
                                    val now = System.currentTimeMillis()
                                    if (now - lastStatusEmitAt >= 600L) {
                                        lastStatusEmitAt = now
                                        onStreamStatus("$model đang trả lời ($totalTextChars ký tự)...")
                                    }
                                }
                                if (chunkStats.sawFunctionCall) {
                                    onStreamStatus("$model đang gọi công cụ dự án...")
                                }
                            }
                        }
                    }
                    if (sseDataBuffer.isNotEmpty()) {
                        val tail = sseDataBuffer.toString().trim()
                        if (tail.isNotEmpty() && tail != "[DONE]") {
                            appendSseChunkParts(tail, mergedParts)
                        }
                    }
                }

                if (mergedParts.isEmpty()) {
                    throw IllegalStateException("SSE_UNSUPPORTED")
                }

                JSONObject().put(
                    "candidates",
                    JSONArray().put(
                        JSONObject().put(
                            "content",
                            JSONObject()
                                .put("role", "model")
                                .put("parts", JSONArray(mergedParts))
                        )
                    )
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ste: SocketTimeoutException) {
            throw ModelTimeoutException(
                "Quá thời gian chờ dữ liệu từ $model (>90s không có gói tin mới). Hãy giảm mức suy luận (thinkingBudget) trong Cài đặt AI hoặc đổi sang gemini-3.5-flash-lite.",
                ste
            )
        } catch (ioe: IOException) {
            coroutineContext.ensureActive()
            throw IllegalStateException(scrubKey(ioe.message ?: "Lỗi kết nối mạng với Gemini API", apiKey), ioe)
        } catch (t: Throwable) {
            if (t is QuotaExceededException || t is ModelTimeoutException || t is IllegalStateException) throw t
            throw IllegalStateException(scrubKey(t.message ?: "Lỗi kết nối Gemini API", apiKey), t)
        } finally {
            cancelHandle?.dispose()
        }
    }

    internal data class ChunkStats(
        val sawThought: Boolean = false,
        val addedTextChars: Int = 0,
        val sawFunctionCall: Boolean = false
    )

    internal fun appendSseChunkParts(chunkJson: String, mergedParts: MutableList<JSONObject>): ChunkStats {
        val obj = runCatching { JSONObject(chunkJson) }.getOrNull() ?: return ChunkStats()
        val errObj = obj.optJSONObject("error")
        if (errObj != null) {
            val code = errObj.optInt("code", 0)
            val msg = errObj.optString("message", "Lỗi stream Gemini")
            if (code == 429) throw QuotaExceededException("Hết quota/RPM (429): $msg")
            throw IllegalStateException(if (code > 0) "HTTP $code: $msg" else msg)
        }
        val candidates = obj.optJSONArray("candidates") ?: return ChunkStats()
        if (candidates.length() == 0) return ChunkStats()
        val parts = candidates.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts") ?: return ChunkStats()

        var sawThought = false
        var addedTextChars = 0
        var sawFunctionCall = false

        for (i in 0 until parts.length()) {
            val part = parts.getJSONObject(i)
            val isThought = part.optBoolean("thought", false)
            if (isThought) sawThought = true

            if (part.has("functionCall")) {
                sawFunctionCall = true
                mergedParts.add(JSONObject(part.toString()))
                continue
            }

            if (part.has("text") && !part.has("thoughtSignature")) {
                val txt = part.getString("text")
                if (!isThought) addedTextChars += txt.length
                val prev = mergedParts.lastOrNull()
                val canMerge = prev != null &&
                    prev.has("text") &&
                    !prev.has("functionCall") &&
                    !prev.has("thoughtSignature") &&
                    prev.optBoolean("thought", false) == isThought
                if (canMerge) {
                    prev!!.put("text", prev.getString("text") + txt)
                } else {
                    mergedParts.add(JSONObject(part.toString()))
                }
            } else {
                if (part.has("text") && !isThought) {
                    addedTextChars += part.optString("text", "").length
                }
                mergedParts.add(JSONObject(part.toString()))
            }
        }
        return ChunkStats(sawThought, addedTextChars, sawFunctionCall)
    }

    private suspend fun executeNonStreamGenerateContent(
        apiKey: String,
        model: String,
        bodyJson: String
    ): Result<JSONObject> = runCatching {
        val url = "$baseUrl/models/$model:generateContent?key=$apiKey"
        val req = Request.Builder()
            .url(url)
            .post(bodyJson.toRequestBody(jsonMediaType))
            .build()

        val call = nonStreamClient.newCall(req)
        val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                call.cancel()
            }
        }
        try {
            call.execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val errMsg = runCatching {
                        JSONObject(body).getJSONObject("error").getString("message")
                    }.getOrDefault("Gemini API lỗi HTTP ${resp.code}")
                    val safeMsg = scrubKey(errMsg, apiKey)
                    if (resp.code == 429) {
                        throw QuotaExceededException("Hết quota/RPM (429): $safeMsg")
                    }
                    val hint = when (resp.code) {
                        503 -> "Model $model đang quá tải (503). Hãy đổi sang gemini-3.5-flash-lite hoặc thử lại sau. ($safeMsg)"
                        504 -> "Máy chủ $model phản hồi quá hạn (504). Hãy thử lại hoặc đổi sang gemini-3.5-flash-lite. ($safeMsg)"
                        404 -> "Model $model không còn khả dụng (404). Hãy đổi sang gemini-3.5-flash-lite. ($safeMsg)"
                        else -> "HTTP ${resp.code}: $safeMsg"
                    }
                    throw IllegalStateException(hint)
                }
                JSONObject(body)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ste: SocketTimeoutException) {
            throw ModelTimeoutException(
                "Quá thời gian chờ phản hồi từ $model (>120s). Hãy giảm mức suy luận (thinkingBudget) trong Cài đặt AI hoặc đổi sang gemini-3.5-flash-lite.",
                ste
            )
        } catch (ioe: IOException) {
            coroutineContext.ensureActive()
            throw IllegalStateException(scrubKey(ioe.message ?: "Lỗi kết nối mạng với Gemini API", apiKey), ioe)
        } catch (t: Throwable) {
            if (t is QuotaExceededException || t is ModelTimeoutException || t is IllegalStateException) throw t
            throw IllegalStateException(scrubKey(t.message ?: "Lỗi kết nối Gemini API", apiKey), t)
        } finally {
            cancelHandle?.dispose()
        }
    }

    private fun buildSystemInstruction(customPrompt: String): JSONObject {
        val prompt = customPrompt.trim().ifBlank { DEFAULT_DROIDFORGE_SYSTEM_PROMPT }
        return JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))
    }

    private fun buildToolDeclarations(): JSONArray {
        val declarations = JSONArray()

        declarations.put(
            toolDef(
                name = "list_files",
                description = "Liệt kê cây thư mục dự án Android/NDK (bỏ qua build/, .gradle/, .git/). File nhị phân .so/.apk chỉ trả tên + dung lượng.",
                properties = JSONObject().put(
                    "path",
                    JSONObject().put("type", "STRING").put("description", "Thư mục con cần liệt kê, để trống cho thư mục gốc.")
                ),
                required = emptyList()
            )
        )

        declarations.put(
            toolDef(
                name = "read_file",
                description = "Đọc nội dung mã nguồn theo khoảng dòng để tiết kiệm token.",
                properties = JSONObject()
                    .put("path", JSONObject().put("type", "STRING").put("description", "Đường dẫn tương đối của file."))
                    .put("start_line", JSONObject().put("type", "INTEGER").put("description", "Dòng bắt đầu (1-indexed)."))
                    .put("end_line", JSONObject().put("type", "INTEGER").put("description", "Dòng kết thúc (1-indexed).")),
                required = listOf("path")
            )
        )

        declarations.put(
            toolDef(
                name = "patch_file",
                description = "Tạo thẻ đề xuất sửa code (AiPatchProposal) để người dùng xem Diff và Áp dụng.",
                properties = JSONObject()
                    .put("path", JSONObject().put("type", "STRING").put("description", "Đường dẫn file cần sửa."))
                    .put("target_block", JSONObject().put("type", "STRING").put("description", "Đoạn code gốc cần thay thế chính xác."))
                    .put("replacement_block", JSONObject().put("type", "STRING").put("description", "Đoạn code mới thay thế."))
                    .put("summary", JSONObject().put("type", "STRING").put("description", "Mô tả ngắn mục đích bản vá.")),
                required = listOf("path", "target_block", "replacement_block")
            )
        )

        declarations.put(
            toolDef(
                name = "create_file",
                description = "Tạo file mã nguồn mới hoặc ghi đè file cấu hình.",
                properties = JSONObject()
                    .put("path", JSONObject().put("type", "STRING").put("description", "Đường dẫn file cần tạo."))
                    .put("content", JSONObject().put("type", "STRING").put("description", "Nội dung file.")),
                required = listOf("path", "content")
            )
        )

        declarations.put(
            toolDef(
                name = "delete_file",
                description = "Xóa một file khỏi workspace.",
                properties = JSONObject()
                    .put("path", JSONObject().put("type", "STRING").put("description", "Đường dẫn file cần xóa.")),
                required = listOf("path")
            )
        )

        declarations.put(
            toolDef(
                name = "trigger_build",
                description = "Đẩy các file thay đổi (delta sync) lên GitHub và kích hoạt workflow build-and-test.yml.",
                properties = JSONObject(),
                required = emptyList()
            )
        )

        return JSONArray().put(JSONObject().put("functionDeclarations", declarations))
    }

    private fun toolDef(
        name: String,
        description: String,
        properties: JSONObject,
        required: List<String>
    ): JSONObject {
        val params = JSONObject().apply {
            put("type", "OBJECT")
            put("properties", properties)
            if (required.isNotEmpty()) {
                put("required", JSONArray(required))
            }
        }
        return JSONObject().apply {
            put("name", name)
            put("description", description)
            put("parameters", params)
        }
    }
}

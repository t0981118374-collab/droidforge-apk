package com.example.data.remote.gemini

import com.example.data.remote.NetworkModule
import com.example.model.AiPatchProposal
import com.example.model.FunctionCallChip
import com.example.model.GeminiModelOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class QuotaExceededException(message: String) : IllegalStateException(message)

interface GeminiToolDelegate {
    fun listFiles(path: String): String
    fun readFile(path: String, startLine: Int?, endLine: Int?): String
    fun proposePatch(path: String, targetBlock: String, replacementBlock: String, summary: String): AiPatchProposal?
    fun createOrUpdateFile(path: String, content: String): String
    fun deleteFile(path: String): String
    suspend fun triggerBuild(): String
}

data class GeminiAgentResult(
    val assistantText: String,
    val toolChips: List<FunctionCallChip>,
    val proposals: List<AiPatchProposal>
)

class GeminiApiClient {

    private val client = NetworkModule.httpClient
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val baseUrl = "https://generativelanguage.googleapis.com/v1beta"

    suspend fun fetchSupportedModels(apiKey: String): Result<List<GeminiModelOption>> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(apiKey.isNotBlank()) { "GEMINI_API_KEY trống" }
                val url = "$baseUrl/models?key=$apiKey&pageSize=100"
                val req = Request.Builder().url(url).get().build()
                client.newCall(req).execute().use { resp ->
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
                        if (rawName.contains("embedding") || rawName.contains("aqa") || rawName.contains("imagen") || rawName.contains("tts")) {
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
                        compareByDescending<GeminiModelOption> { it.isFreeTierFriendly }
                            .thenBy { it.id }
                    )
                }
            }
        }

    suspend fun testConnection(apiKey: String, model: String = "gemini-3.8-flash"): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(apiKey.isNotBlank()) { "GEMINI_API_KEY trống" }
                val models = fetchSupportedModels(apiKey).getOrThrow()
                val preferred = models.firstOrNull { it.id == model } ?: models.firstOrNull()
                if (preferred != null) {
                    "OK • ${models.size} mô hình khả dụng (gồm ${preferred.displayName})"
                } else {
                    "Kết nối thành công"
                }
            }
        }

    suspend fun runAgentChat(
        apiKey: String,
        model: String,
        userPrompt: String,
        contextSummary: String,
        delegate: GeminiToolDelegate,
        onToolProgress: (FunctionCallChip) -> Unit
    ): Result<GeminiAgentResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(apiKey.isNotBlank()) { "Vui lòng nhập GEMINI_API_KEY trong Tab Projects -> Vault." }

            val contents = JSONArray()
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

            val collectedChips = mutableListOf<FunctionCallChip>()
            val collectedProposals = mutableListOf<AiPatchProposal>()
            var finalAssistantText = ""

            // Multi-turn function calling loop (max 8 rounds)
            for (round in 0 until 8) {
                val requestBody = JSONObject().apply {
                    put("system_instruction", buildSystemInstruction())
                    put("contents", contents)
                    put("tools", buildToolDeclarations())
                }
                val url = "$baseUrl/models/$model:generateContent?key=$apiKey"
                val req = Request.Builder()
                    .url(url)
                    .post(requestBody.toString().toRequestBody(jsonMediaType))
                    .build()

                val responseJson = client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val errMsg = runCatching {
                            JSONObject(body).getJSONObject("error").getString("message")
                        }.getOrDefault("Gemini API lỗi HTTP ${resp.code}")
                        if (resp.code == 429) {
                            throw QuotaExceededException("Hết quota/RPM (429): $errMsg")
                        }
                        throw IllegalStateException(errMsg)
                    }
                    JSONObject(body)
                }

                val candidates = responseJson.optJSONArray("candidates")
                if (candidates == null || candidates.length() == 0) {
                    throw IllegalStateException("Gemini không trả về phản hồi.")
                }

                val modelContent = candidates.getJSONObject(0).getJSONObject("content")
                contents.put(modelContent)

                val parts = modelContent.optJSONArray("parts") ?: JSONArray()
                val functionCalls = mutableListOf<Pair<String, JSONObject>>()
                val textAccumulator = StringBuilder()

                for (i in 0 until parts.length()) {
                    val part = parts.getJSONObject(i)
                    if (part.has("text")) {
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

    private fun buildSystemInstruction(): JSONObject {
        val prompt = """
            Bạn là trợ lý lập trình Android/NDK C++ chuyên sâu tích hợp trong DroidForge Mobile IDE.
            Luôn dùng tiếng Việt ngắn gọn, kỹ thuật chuẩn xác.
            Sử dụng các hàm Function Calling được cung cấp để đọc file dự án trước khi đề xuất sửa lỗi.
            Khi sửa file có sẵn, ưu tiên gọi `patch_file` với `target_block` khớp chính xác nội dung cần thay đổi để người dùng xem Diff và duyệt.
            Không tự ý xóa file nhị phân `.so` trừ khi người dùng yêu cầu.
        """.trimIndent()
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

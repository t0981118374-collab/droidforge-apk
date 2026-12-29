package com.example.data.remote.spawndroid

import com.example.data.remote.NetworkModule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

data class SpawndroidQuotaInfo(
    val plan: String,
    val remainingMinutes: Int,
    val message: String
)

data class SpawndroidSessionInfo(
    val sessionId: String,
    val status: String,
    val runUrl: String?,
    val logcatChunk: String,
    val remainingMinutes: Int?
)

class SpawndroidApiClient {

    private val client = NetworkModule.httpClient
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val baseUrl = "https://api.spawndroid.dev/v1"

    suspend fun testConnection(apiKey: String): Result<SpawndroidQuotaInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(apiKey.startsWith("spawn_live_") || apiKey.startsWith("spawn_test_")) {
                    "Khóa Spawndroid phải bắt đầu bằng spawn_live_..."
                }
                val req = Request.Builder()
                    .url("$baseUrl/account/usage")
                    .header("Authorization", "Bearer $apiKey")
                    .header("Accept", "application/json")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Spawndroid HTTP ${resp.code}: ${extractError(body)}")
                    }
                    val obj = JSONObject(body)
                    val remaining = obj.optInt("remaining_minutes", 200)
                    val plan = obj.optString("plan", "Free")
                    SpawndroidQuotaInfo(
                        plan = plan,
                        remainingMinutes = remaining,
                        message = "Spawndroid ($plan) • Còn $remaining phút/tháng"
                    )
                }
            }
        }

    suspend fun startSession(
        apiKey: String,
        appName: String,
        artifactUrl: String
    ): Result<SpawndroidSessionInfo> = withContext(Dispatchers.IO) {
        runCatching {
            require(apiKey.isNotBlank()) { "Thiếu SPAWNDROID_API_KEY trong Vault" }
            val payload = JSONObject().apply {
                put("app_name", appName)
                if (artifactUrl.isNotBlank()) put("apk_url", artifactUrl)
                put("capture_logcat", true)
            }
            val req = Request.Builder()
                .url("$baseUrl/sessions")
                .header("Authorization", "Bearer $apiKey")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Khởi tạo phiên Spawndroid thất bại (HTTP ${resp.code}): ${extractError(body)}")
                }
                parseSession(JSONObject(body))
            }
        }
    }

    suspend fun getSessionStatus(apiKey: String, sessionId: String): Result<SpawndroidSessionInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("$baseUrl/sessions/$sessionId")
                    .header("Authorization", "Bearer $apiKey")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Poll Spawndroid lỗi HTTP ${resp.code}")
                    }
                    parseSession(JSONObject(body))
                }
            }
        }

    suspend fun stopSession(apiKey: String, sessionId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("$baseUrl/sessions/$sessionId/stop")
                    .header("Authorization", "Bearer $apiKey")
                    .post("{}".toRequestBody(jsonMediaType))
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Dừng phiên thất bại HTTP ${resp.code}")
                    }
                }
            }
        }

    private fun parseSession(obj: JSONObject): SpawndroidSessionInfo {
        return SpawndroidSessionInfo(
            sessionId = obj.optString("session_id", obj.optString("id", "")),
            status = obj.optString("status", "running"),
            runUrl = obj.optString("report_url", obj.optString("web_url", "")).takeIf { it.isNotBlank() },
            logcatChunk = obj.optString("logcat", ""),
            remainingMinutes = if (obj.has("remaining_minutes")) obj.optInt("remaining_minutes") else null
        )
    }

    private fun extractError(body: String): String {
        return runCatching {
            val obj = JSONObject(body)
            obj.optString("error", obj.optString("message", body.take(120)))
        }.getOrDefault(body.take(120))
    }
}

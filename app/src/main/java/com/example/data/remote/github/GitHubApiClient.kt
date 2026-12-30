package com.example.data.remote.github

import android.util.Base64
import com.example.data.remote.NetworkModule
import com.example.model.ActionStepInfo
import com.example.model.GitHubRepoSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipInputStream

data class GitHubRunSnapshot(
    val runId: Long,
    val status: String,
    val conclusion: String?,
    val htmlUrl: String?,
    val jobs: List<GitHubJobSnapshot>
)

data class GitHubJobSnapshot(
    val jobId: Long,
    val name: String,
    val status: String,
    val conclusion: String?,
    val htmlUrl: String?,
    val steps: List<ActionStepInfo>
)

data class GitHubArtifactInfo(
    val id: Long,
    val name: String,
    val sizeInBytes: Long,
    val archiveDownloadUrl: String,
    val expired: Boolean
)

data class GitPushSummary(
    val pushedFilesCount: Int,
    val checkpointsCommitted: Int,
    val lastCommitSha: String
)

class GitHubApiClient {

    private val client = NetworkModule.httpClient
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val baseUrl = "https://api.github.com"

    private fun Request.Builder.withGitHubHeaders(token: String): Request.Builder =
        header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")

    suspend fun testConnection(token: String, owner: String, repo: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(token.isNotBlank()) { "GITHUB_TOKEN trống" }
                val userReq = Request.Builder()
                    .url("$baseUrl/user")
                    .withGitHubHeaders(token)
                    .get()
                    .build()
                val login = client.newCall(userReq).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code}: ${extractMessage(body)}")
                    }
                    JSONObject(body).optString("login", "authenticated")
                }

                if (owner.isNotBlank() && repo.isNotBlank()) {
                    val repoReq = Request.Builder()
                        .url("$baseUrl/repos/$owner/$repo")
                        .withGitHubHeaders(token)
                        .get()
                        .build()
                    client.newCall(repoReq).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) {
                            throw IllegalStateException("User @$login OK, nhưng repo $owner/$repo lỗi HTTP ${resp.code}")
                        }
                    }
                    "Kết nối @$login • Repo $owner/$repo sẵn sàng"
                } else {
                    "Kết nối GitHub @$login thành công"
                }
            }
        }

    suspend fun deltaSyncCommit(
        token: String,
        owner: String,
        repo: String,
        branch: String,
        changedFiles: Map<String, File>,
        deletedPaths: List<String>,
        commitMessage: String = "DroidForge delta sync",
        onStatus: (String) -> Unit = {}
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(token.isNotBlank()) { "Thiếu GITHUB_TOKEN trong Vault" }
            require(owner.isNotBlank() && repo.isNotBlank()) { "Thiếu GitHub owner/repo trong cấu hình dự án" }
            if (changedFiles.isEmpty() && deletedPaths.isEmpty()) {
                return@runCatching "Không có file thay đổi"
            }

            // 1. Upload all changed blobs once (in parallel, max 3) so fast-forward retries are instant
            val semaphore = Semaphore(3)
            val uploadedCounter = AtomicInteger(0)
            val totalChanged = changedFiles.size
            val uploadedBlobs = coroutineScope {
                changedFiles.entries.map { (relPath, file) ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            val blobSha = createGitBlob(token, owner, repo, file.readBytes(), relPath)
                            val done = uploadedCounter.incrementAndGet()
                            if (done == 1 || done == totalChanged || done % 10 == 0) {
                                onStatus("Đã tải blob $done/$totalChanged: ${relPath.substringAfterLast('/')}")
                            }
                            relPath to blobSha
                        }
                    }
                }.awaitAll()
            }

            val treeEntries = JSONArray()
            for ((relPath, blobSha) in uploadedBlobs) {
                val mode = if (relPath == "gradlew") "100755" else "100644"
                treeEntries.put(
                    JSONObject().apply {
                        put("path", relPath)
                        put("mode", mode)
                        put("type", "blob")
                        put("sha", blobSha)
                    }
                )
            }
            for (deleted in deletedPaths) {
                treeEntries.put(
                    JSONObject().apply {
                        put("path", deleted)
                        put("mode", "100644")
                        put("type", "blob")
                        put("sha", JSONObject.NULL)
                    }
                )
            }

            // 2. Retry tree -> commit -> PATCH ref if remote branch moved (HTTP 422 not a fast forward / 409)
            val newCommitSha = commitWithFastForwardRetry(
                token = token,
                owner = owner,
                repo = repo,
                branch = branch,
                treeEntries = treeEntries,
                replaceRemoteTree = false,
                commitMessage = commitMessage,
                onRetryStatus = onStatus
            )
            newCommitSha.take(7)
        }
    }

    /**
     * Uploads files using configurable concurrency (1=sequential, 2=parallel, 3=triple),
     * committing and updating version.json (if present) every 50 files and on the final chunk.
     */
    suspend fun uploadFilesInParallelCheckpoints(
        token: String,
        owner: String,
        repo: String,
        branch: String,
        filesToPush: List<Pair<String, File>>,
        concurrency: Int = 2,
        checkpointSize: Int = 50,
        versionJsonProvider: (pushedPathsSoFar: Set<String>) -> String?,
        commitMessage: String = "DroidForge checkpoint update",
        replaceRemoteTree: Boolean = false,
        onProgress: (uploadedCount: Int, totalCount: Int, checkpointsCommitted: Int, statusLabel: String) -> Unit
    ): Result<GitPushSummary> = withContext(Dispatchers.IO) {
        runCatching {
            require(token.isNotBlank()) { "Thiếu GITHUB_TOKEN trong Vault" }
            require(owner.isNotBlank() && repo.isNotBlank()) { "Thiếu GitHub owner/repo trong cấu hình dự án" }
            if (filesToPush.isEmpty()) {
                return@runCatching GitPushSummary(0, 0, "")
            }

            val totalFiles = filesToPush.size
            val safeConcurrency = concurrency.coerceIn(1, 3)
            val safeCheckpointSize = checkpointSize.coerceIn(1, 50)
            val chunks = filesToPush.chunked(safeCheckpointSize)
            val uploadedCounter = AtomicInteger(0)
            val pushedSoFar = linkedSetOf<String>()
            var checkpointsCommitted = 0
            var lastCommitSha = ""

            for ((chunkIdx, chunk) in chunks.withIndex()) {
                val semaphore = Semaphore(safeConcurrency)
                val uploadedChunkEntries = coroutineScope {
                    chunk.map { (relPath, file) ->
                        async(Dispatchers.IO) {
                            semaphore.withPermit {
                                val blobSha = createGitBlob(token, owner, repo, file.readBytes(), relPath)
                                val done = uploadedCounter.incrementAndGet()
                                onProgress(
                                    done,
                                    totalFiles,
                                    checkpointsCommitted,
                                    "Đã tải $done/$totalFiles: ${relPath.substringAfterLast('/')}"
                                )
                                relPath to blobSha
                            }
                        }
                    }.awaitAll()
                }

                chunk.forEach { (relPath, _) -> pushedSoFar.add(relPath) }

                val treeEntries = JSONArray()
                uploadedChunkEntries.forEach { (relPath, blobSha) ->
                    val mode = if (relPath == "gradlew") "100755" else "100644"
                    treeEntries.put(
                        JSONObject().apply {
                            put("path", relPath)
                            put("mode", mode)
                            put("type", "blob")
                            put("sha", blobSha)
                        }
                    )
                }

                // Immediately update version.json (if present) every 50 files and on the final chunk
                val updatedVersionJson = versionJsonProvider(pushedSoFar.toSet())
                if (!updatedVersionJson.isNullOrBlank()) {
                    val versionBlobSha = createGitBlob(
                        token = token,
                        owner = owner,
                        repo = repo,
                        bytes = updatedVersionJson.toByteArray(Charsets.UTF_8),
                        label = "version.json"
                    )
                    treeEntries.put(
                        JSONObject().apply {
                            put("path", "version.json")
                            put("mode", "100644")
                            put("type", "blob")
                            put("sha", versionBlobSha)
                        }
                    )
                }

                val chunkCommitMsg = if (chunks.size > 1) {
                    "$commitMessage (${chunkIdx + 1}/${chunks.size} • ${pushedSoFar.size}/$totalFiles files)"
                } else {
                    commitMessage
                }

                val newCommitSha = commitWithFastForwardRetry(
                    token = token,
                    owner = owner,
                    repo = repo,
                    branch = branch,
                    treeEntries = treeEntries,
                    replaceRemoteTree = replaceRemoteTree && chunkIdx == 0,
                    commitMessage = chunkCommitMsg,
                    onRetryStatus = { msg ->
                        onProgress(uploadedCounter.get(), totalFiles, checkpointsCommitted, msg)
                    }
                )
                checkpointsCommitted++
                lastCommitSha = newCommitSha.take(7)
                onProgress(
                    uploadedCounter.get(),
                    totalFiles,
                    checkpointsCommitted,
                    "Đã commit & cập nhật version.json (đợt $checkpointsCommitted/${chunks.size})"
                )
            }

            GitPushSummary(
                pushedFilesCount = totalFiles,
                checkpointsCommitted = checkpointsCommitted,
                lastCommitSha = lastCommitSha
            )
        }
    }

    private fun fetchHeadAndTreeSha(
        token: String,
        owner: String,
        repo: String,
        branch: String
    ): Pair<String, String> {
        val refReq = Request.Builder()
            .url("$baseUrl/repos/$owner/$repo/git/ref/heads/$branch")
            .withGitHubHeaders(token)
            .header("Cache-Control", "no-cache")
            .header("Pragma", "no-cache")
            .get()
            .build()
        val headCommitSha = client.newCall(refReq).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (resp.code == 409) {
                throw IllegalStateException("Kho Git đang trống (chưa có commit đầu tiên). Hãy tạo kho kèm README từ app hoặc khởi tạo branch trên GitHub.")
            }
            if (!resp.isSuccessful) throw IllegalStateException("Ref heads/$branch lỗi HTTP ${resp.code}: ${extractMessage(body)}")
            JSONObject(body).getJSONObject("object").getString("sha")
        }
        val commitReq = Request.Builder()
            .url("$baseUrl/repos/$owner/$repo/git/commits/$headCommitSha")
            .withGitHubHeaders(token)
            .get()
            .build()
        val baseTreeSha = client.newCall(commitReq).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("Get commit lỗi HTTP ${resp.code}")
            JSONObject(body).getJSONObject("tree").getString("sha")
        }
        return headCommitSha to baseTreeSha
    }

    private fun createGitBlob(
        token: String,
        owner: String,
        repo: String,
        bytes: ByteArray,
        label: String
    ): String {
        val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val blobPayload = JSONObject().apply {
            put("content", encoded)
            put("encoding", "base64")
        }
        val blobReq = Request.Builder()
            .url("$baseUrl/repos/$owner/$repo/git/blobs")
            .withGitHubHeaders(token)
            .post(blobPayload.toString().toRequestBody(jsonMediaType))
            .build()
        return client.newCall(blobReq).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("Tạo blob $label lỗi HTTP ${resp.code}")
            JSONObject(body).getString("sha")
        }
    }

    private class FastForwardConflictException(message: String) : IllegalStateException(message)

    private suspend fun commitWithFastForwardRetry(
        token: String,
        owner: String,
        repo: String,
        branch: String,
        treeEntries: JSONArray,
        replaceRemoteTree: Boolean,
        commitMessage: String,
        onRetryStatus: (String) -> Unit = {}
    ): String {
        val maxAttempts = 4
        var lastError: Throwable? = null
        for (attempt in 1..maxAttempts) {
            try {
                val (headCommitSha, baseTreeSha) = fetchHeadAndTreeSha(token, owner, repo, branch)
                return commitTreeAndUpdateRef(
                    token = token,
                    owner = owner,
                    repo = repo,
                    branch = branch,
                    headCommitSha = headCommitSha,
                    baseTreeSha = if (replaceRemoteTree) null else baseTreeSha,
                    treeEntries = treeEntries,
                    commitMessage = commitMessage
                )
            } catch (conflict: FastForwardConflictException) {
                lastError = conflict
                if (attempt < maxAttempts) {
                    onRetryStatus("Branch $branch vừa thay đổi trên GitHub, đang tự đồng bộ lại (lần ${attempt + 1}/$maxAttempts)...")
                    delay(500L * attempt)
                }
            }
        }
        throw IllegalStateException(
            "Không cập nhật được branch $branch sau $maxAttempts lần thử (${lastError?.message ?: "not a fast forward"}). " +
                "Hãy kiểm tra xem nhánh có đang bị bảo vệ hoặc có tiến trình khác liên tục push vào nhánh này hay không."
        )
    }

    private fun commitTreeAndUpdateRef(
        token: String,
        owner: String,
        repo: String,
        branch: String,
        headCommitSha: String,
        baseTreeSha: String?,
        treeEntries: JSONArray,
        commitMessage: String
    ): String {
        val treePayload = JSONObject().apply {
            if (!baseTreeSha.isNullOrBlank()) {
                put("base_tree", baseTreeSha)
            }
            put("tree", treeEntries)
        }
        val treeReq = Request.Builder()
            .url("$baseUrl/repos/$owner/$repo/git/trees")
            .withGitHubHeaders(token)
            .post(treePayload.toString().toRequestBody(jsonMediaType))
            .build()
        val newTreeSha = client.newCall(treeReq).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("Tạo tree lỗi HTTP ${resp.code}: ${extractMessage(body)}")
            JSONObject(body).getString("sha")
        }

        val newCommitPayload = JSONObject().apply {
            put("message", commitMessage)
            put("tree", newTreeSha)
            put("parents", JSONArray().put(headCommitSha))
        }
        val newCommitReq = Request.Builder()
            .url("$baseUrl/repos/$owner/$repo/git/commits")
            .withGitHubHeaders(token)
            .post(newCommitPayload.toString().toRequestBody(jsonMediaType))
            .build()
        val newCommitSha = client.newCall(newCommitReq).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("Tạo commit lỗi HTTP ${resp.code}: ${extractMessage(body)}")
            JSONObject(body).getString("sha")
        }

        val updateRefPayload = JSONObject().apply {
            put("sha", newCommitSha)
            put("force", false)
        }
        val updateRefReq = Request.Builder()
            .url("$baseUrl/repos/$owner/$repo/git/refs/heads/$branch")
            .withGitHubHeaders(token)
            .patch(updateRefPayload.toString().toRequestBody(jsonMediaType))
            .build()
        client.newCall(updateRefReq).execute().use { resp ->
            if (!resp.isSuccessful) {
                val body = resp.body?.string().orEmpty()
                val msg = extractMessage(body)
                if (resp.code == 422 && msg.contains("fast forward", ignoreCase = true) || resp.code == 409) {
                    throw FastForwardConflictException("HTTP ${resp.code}: $msg")
                }
                throw IllegalStateException("Cập nhật branch lỗi HTTP ${resp.code}: $msg")
            }
        }
        return newCommitSha
    }

    suspend fun triggerWorkflow(
        token: String,
        owner: String,
        repo: String,
        branch: String,
        buildType: String,
        runSpawndroid: Boolean
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().apply {
                put("ref", branch)
                put(
                    "inputs",
                    JSONObject().apply {
                        put("build_type", buildType)
                        put("run_spawndroid", runSpawndroid)
                    }
                )
            }
            val req = Request.Builder()
                .url("$baseUrl/repos/$owner/$repo/actions/workflows/build-and-test.yml/dispatches")
                .withGitHubHeaders(token)
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    throw IllegalStateException("Dispatch workflow lỗi HTTP ${resp.code}: ${extractMessage(body)}")
                }
            }
        }
    }

    suspend fun findLatestRunId(
        token: String,
        owner: String,
        repo: String,
        branch: String,
        event: String? = "workflow_dispatch"
    ): Result<Pair<Long, String?>> = withContext(Dispatchers.IO) {
        runCatching {
            val eventQuery = if (!event.isNullOrBlank()) "&event=$event" else ""
            val req = Request.Builder()
                .url("$baseUrl/repos/$owner/$repo/actions/runs?branch=$branch$eventQuery&per_page=5")
                .withGitHubHeaders(token)
                .header("Cache-Control", "no-cache")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException("Lấy runs lỗi HTTP ${resp.code}")
                val runs = JSONObject(body).getJSONArray("workflow_runs")
                if (runs.length() == 0) throw IllegalStateException("Chưa thấy workflow run nào trên nhánh $branch")
                val latest = runs.getJSONObject(0)
                latest.getLong("id") to latest.optString("html_url").takeIf { it.isNotBlank() }
            }
        }
    }

    suspend fun getRunSnapshot(
        token: String,
        owner: String,
        repo: String,
        runId: Long
    ): Result<GitHubRunSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val runReq = Request.Builder()
                .url("$baseUrl/repos/$owner/$repo/actions/runs/$runId")
                .withGitHubHeaders(token)
                .get()
                .build()
            val runObj = client.newCall(runReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException("Get run lỗi HTTP ${resp.code}")
                JSONObject(body)
            }

            val jobsReq = Request.Builder()
                .url("$baseUrl/repos/$owner/$repo/actions/runs/$runId/jobs")
                .withGitHubHeaders(token)
                .get()
                .build()
            val jobsArr = client.newCall(jobsReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException("Get jobs lỗi HTTP ${resp.code}")
                JSONObject(body).optJSONArray("jobs") ?: JSONArray()
            }

            val jobs = buildList {
                for (i in 0 until jobsArr.length()) {
                    val jobObj = jobsArr.getJSONObject(i)
                    val jobHtml = jobObj.optString("html_url").takeIf { it.isNotBlank() }
                    val stepsArr = jobObj.optJSONArray("steps") ?: JSONArray()
                    val steps = buildList {
                        for (s in 0 until stepsArr.length()) {
                            val stepObj = stepsArr.getJSONObject(s)
                            val started = stepObj.optString("started_at", "")
                            val completed = stepObj.optString("completed_at", "")
                            add(
                                ActionStepInfo(
                                    number = stepObj.optInt("number", s + 1),
                                    name = stepObj.optString("name", "Step ${s + 1}"),
                                    status = stepObj.optString("status", "queued"),
                                    conclusion = stepObj.optString("conclusion").takeIf { it.isNotBlank() && it != "null" },
                                    durationSec = computeDurationSeconds(started, completed),
                                    htmlUrl = jobHtml?.let { "$it#step:${stepObj.optInt("number", s + 1)}:1" }
                                )
                            )
                        }
                    }
                    add(
                        GitHubJobSnapshot(
                            jobId = jobObj.getLong("id"),
                            name = jobObj.optString("name", "build"),
                            status = jobObj.optString("status", "queued"),
                            conclusion = jobObj.optString("conclusion").takeIf { it.isNotBlank() && it != "null" },
                            htmlUrl = jobHtml,
                            steps = steps
                        )
                    )
                }
            }

            GitHubRunSnapshot(
                runId = runId,
                status = runObj.optString("status", "queued"),
                conclusion = runObj.optString("conclusion").takeIf { it.isNotBlank() && it != "null" },
                htmlUrl = runObj.optString("html_url").takeIf { it.isNotBlank() },
                jobs = jobs
            )
        }
    }

    suspend fun downloadJobLog(
        token: String,
        owner: String,
        repo: String,
        jobId: Long
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/repos/$owner/$repo/actions/jobs/$jobId/logs")
                .withGitHubHeaders(token)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("Tải log lỗi HTTP ${resp.code}")
                resp.body?.string().orEmpty()
            }
        }
    }

    suspend fun listArtifacts(
        token: String,
        owner: String,
        repo: String,
        runId: Long
    ): Result<List<GitHubArtifactInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/repos/$owner/$repo/actions/runs/$runId/artifacts")
                .withGitHubHeaders(token)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException("Lấy artifacts lỗi HTTP ${resp.code}")
                val arr = JSONObject(body).optJSONArray("artifacts") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        add(
                            GitHubArtifactInfo(
                                id = obj.getLong("id"),
                                name = obj.optString("name", "app-apk"),
                                sizeInBytes = obj.optLong("size_in_bytes", 0L),
                                archiveDownloadUrl = obj.optString("archive_download_url", ""),
                                expired = obj.optBoolean("expired", false)
                            )
                        )
                    }
                }
            }
        }
    }

    suspend fun cancelRun(
        token: String,
        owner: String,
        repo: String,
        runId: Long
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/repos/$owner/$repo/actions/runs/$runId/cancel")
                .withGitHubHeaders(token)
                .post("{}".toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 202) {
                    throw IllegalStateException("Hủy run lỗi HTTP ${resp.code}")
                }
            }
        }
    }

    suspend fun listUserRepos(token: String): Result<List<GitHubRepoSummary>> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(token.isNotBlank()) { "Thiếu GITHUB_TOKEN trong Vault" }
                val req = Request.Builder()
                    .url("$baseUrl/user/repos?sort=updated&per_page=100&affiliation=owner,collaborator")
                    .withGitHubHeaders(token)
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Lấy danh sách repo lỗi HTTP ${resp.code}: ${extractMessage(body)}")
                    }
                    val arr = JSONArray(body)
                    buildList {
                        for (i in 0 until arr.length()) {
                            val obj = arr.getJSONObject(i)
                            add(
                                GitHubRepoSummary(
                                    id = obj.getLong("id"),
                                    name = obj.getString("name"),
                                    fullName = obj.getString("full_name"),
                                    owner = obj.getJSONObject("owner").getString("login"),
                                    defaultBranch = obj.optString("default_branch", "main"),
                                    isPrivate = obj.optBoolean("private", false)
                                )
                            )
                        }
                    }
                }
            }
        }

    suspend fun createRepository(
        token: String,
        name: String,
        description: String = "",
        isPrivate: Boolean = true
    ): Result<GitHubRepoSummary> = withContext(Dispatchers.IO) {
        runCatching {
            require(token.isNotBlank()) { "Thiếu GITHUB_TOKEN trong Vault" }
            val cleanName = name.trim()
            require(cleanName.isNotBlank()) { "Vui lòng nhập tên kho GitHub" }
            require(REPO_NAME_REGEX.matches(cleanName)) {
                "Tên kho chỉ nên gồm chữ cái, số, dấu gạch ngang (-), gạch dưới (_) hoặc dấu chấm (.)"
            }

            val payload = JSONObject().apply {
                put("name", cleanName)
                if (description.isNotBlank()) put("description", description.trim())
                put("private", isPrivate)
                put("auto_init", true)
            }
            val req = Request.Builder()
                .url("$baseUrl/user/repos")
                .withGitHubHeaders(token)
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                when (resp.code) {
                    401 -> throw IllegalStateException("GITHUB_TOKEN không hợp lệ hoặc đã hết hạn (HTTP 401).")
                    403 -> throw IllegalStateException("Token chưa có quyền tạo kho (HTTP 403). Với fine-grained PAT, hãy bật quyền Administration: Read and write hoặc tạo kho trên GitHub.")
                    422 -> throw IllegalStateException("Kho \"$cleanName\" đã tồn tại trên GitHub hoặc tên không hợp lệ. Bạn có thể chọn kho cũ hoặc đổi tên khác.")
                }
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Tạo kho lỗi HTTP ${resp.code}: ${extractMessage(body)}")
                }
                val obj = JSONObject(body)
                GitHubRepoSummary(
                    id = obj.getLong("id"),
                    name = obj.getString("name"),
                    fullName = obj.getString("full_name"),
                    owner = obj.getJSONObject("owner").getString("login"),
                    defaultBranch = obj.optString("default_branch", "main"),
                    isPrivate = obj.optBoolean("private", isPrivate)
                )
            }
        }
    }

    suspend fun fetchRemoteFileText(
        token: String,
        owner: String,
        repo: String,
        branch: String,
        path: String
    ): Result<String?> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/repos/$owner/$repo/contents/$path?ref=$branch")
                .withGitHubHeaders(token)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 404) return@runCatching null
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Đọc $path lỗi HTTP ${resp.code}")
                }
                val obj = JSONObject(body)
                val encoded = obj.optString("content", "").replace("\n", "")
                if (encoded.isBlank()) null
                else String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8)
            }
        }
    }

    suspend fun cloneRepository(
        token: String,
        owner: String,
        repo: String,
        branch: String
    ): Result<Map<String, ByteArray>> = withContext(Dispatchers.IO) {
        runCatching {
            require(token.isNotBlank()) { "Thiếu GITHUB_TOKEN trong Vault" }
            require(owner.isNotBlank() && repo.isNotBlank()) { "Thiếu owner/repo" }

            val treeReq = Request.Builder()
                .url("$baseUrl/repos/$owner/$repo/git/trees/$branch?recursive=1")
                .withGitHubHeaders(token)
                .get()
                .build()
            val treeArr = client.newCall(treeReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Không đọc được cây Git ($owner/$repo@$branch): HTTP ${resp.code}")
                }
                JSONObject(body).optJSONArray("tree") ?: JSONArray()
            }

            val files = linkedMapOf<String, ByteArray>()
            for (i in 0 until treeArr.length()) {
                val item = treeArr.getJSONObject(i)
                if (item.optString("type") != "blob") continue
                val path = item.getString("path")
                val sha = item.getString("sha")
                val blobReq = Request.Builder()
                    .url("$baseUrl/repos/$owner/$repo/git/blobs/$sha")
                    .withGitHubHeaders(token)
                    .get()
                    .build()
                val bytes = client.newCall(blobReq).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Tải file $path lỗi HTTP ${resp.code}")
                    }
                    val encoded = JSONObject(body).optString("content", "").replace("\n", "")
                    Base64.decode(encoded, Base64.DEFAULT)
                }
                files[path] = bytes
            }
            files
        }
    }

    suspend fun downloadAndExtractApk(
        token: String,
        archiveDownloadUrl: String,
        apksCacheDir: File,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(token.isNotBlank()) { "Thiếu GITHUB_TOKEN trong Vault" }
            require(archiveDownloadUrl.isNotBlank()) { "Không có link tải artifact" }
            apksCacheDir.mkdirs()

            // First hop with Bearer token, no auto-redirect so Azure Blob SAS link doesn't receive GitHub Auth header
            val noRedirectClient = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
            val req = Request.Builder()
                .url(archiveDownloadUrl)
                .withGitHubHeaders(token)
                .get()
                .build()

            val zipUrlToFetch = noRedirectClient.newCall(req).execute().use { resp ->
                if (resp.code in 300..399) {
                    resp.header("Location") ?: throw IllegalStateException("Thiếu Location redirect từ GitHub Artifact")
                } else if (resp.isSuccessful) {
                    val directBytes = resp.body?.bytes() ?: throw IllegalStateException("Artifact rỗng")
                    val tempZip = File(apksCacheDir, "artifact_direct.zip")
                    tempZip.writeBytes(directBytes)
                    onProgress(0.85f)
                    return@runCatching extractApkFromZip(tempZip, apksCacheDir).also {
                        tempZip.delete()
                        onProgress(1f)
                    }
                } else {
                    throw IllegalStateException("Tải artifact lỗi HTTP ${resp.code}")
                }
            }

            // Second hop without Authorization header
            val blobReq = Request.Builder().url(zipUrlToFetch).get().build()
            val zipFile = File(apksCacheDir, "artifact_download.zip")
            client.newCall(blobReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Tải ZIP artifact lỗi HTTP ${resp.code}")
                }
                val body = resp.body ?: throw IllegalStateException("Body artifact rỗng")
                val total = body.contentLength().coerceAtLeast(1L)
                body.byteStream().use { input ->
                    FileOutputStream(zipFile).use { output ->
                        val buf = ByteArray(8192)
                        var downloaded = 0L
                        var read: Int
                        while (input.read(buf).also { read = it } != -1) {
                            output.write(buf, 0, read)
                            downloaded += read
                            onProgress((downloaded.toFloat() / total).coerceIn(0.05f, 0.9f))
                        }
                    }
                }
            }

            extractApkFromZip(zipFile, apksCacheDir).also {
                zipFile.delete()
                onProgress(1f)
            }
        }
    }

    private fun extractApkFromZip(zipFile: File, destDir: File): File {
        val canonicalDest = destDir.canonicalPath
        ZipInputStream(zipFile.inputStream()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true)) {
                    val safeName = File(entry.name).name
                    val outApk = File(destDir, safeName)
                    if (outApk.canonicalPath.startsWith(canonicalDest + File.separator)) {
                        FileOutputStream(outApk).use { out -> zis.copyTo(out) }
                        return outApk
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        throw IllegalStateException("Không tìm thấy file .apk bên trong artifact ZIP")
    }

    private fun computeDurationSeconds(startIso: String, endIso: String): Int {
        if (startIso.isBlank() || endIso.isBlank() || startIso == "null" || endIso == "null") return 0
        return runCatching {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val start = fmt.parse(startIso)?.time ?: return 0
            val end = fmt.parse(endIso)?.time ?: return 0
            ((end - start) / 1000L).toInt().coerceAtLeast(0)
        }.getOrDefault(0)
    }

    private fun extractMessage(body: String): String {
        return runCatching { JSONObject(body).optString("message", body.take(120)) }
            .getOrDefault(body.take(120))
    }

    companion object {
        private val REPO_NAME_REGEX = Regex("^[A-Za-z0-9._-]{1,100}$")
    }
}

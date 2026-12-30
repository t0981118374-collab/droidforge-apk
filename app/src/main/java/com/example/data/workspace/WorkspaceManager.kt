package com.example.data.workspace

import android.content.Context
import android.net.Uri
import com.example.model.BinaryInfo
import com.example.model.FileNode
import com.example.model.GitPushMode
import com.example.model.ProjectConfig
import com.example.model.SnapshotEntry
import com.example.model.VersionComparisonItem
import com.example.model.VersionFileEntry
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class WorkspaceManager(private val context: Context) {

    companion object {
        const val STARTER_PROJECT_ID = "proj_ndk_starter"
        const val SELF_HOST_PROJECT_ID = "proj_droidforge_self"
        const val SELF_HOST_ASSET_NAME = "droidforge_self_source.zip"
        private const val PREFS_NAME = "droidforge_session"
        private const val KEY_LAST_ACTIVE_PROJECT_ID = "last_active_project_id"
        private const val KEY_DEFAULT_PROJECTS_INITIALIZED = "default_projects_initialized"
        private val META_LOCK = Any()
    }

    private val sessionPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val workspacesRoot: File = File(context.filesDir, "workspaces").apply { mkdirs() }
    private val projectsMetaFile: File = File(workspacesRoot, "projects.json")

    private val binaryExtensions = setOf(
        "so", "jar", "png", "jpg", "jpeg", "webp", "apk", "aab", "dex", "aar", "o", "a", "zip", "ttf", "otf"
    )
    private val dimmedFolders = setOf("build", ".gradle", ".git", ".ai_history", ".idea")

    fun getLastActiveProjectId(): String? =
        sessionPrefs.getString(KEY_LAST_ACTIVE_PROJECT_ID, null)?.takeIf { it.isNotBlank() }

    fun setLastActiveProjectId(projectId: String?) {
        sessionPrefs.edit().apply {
            if (projectId.isNullOrBlank()) {
                remove(KEY_LAST_ACTIVE_PROJECT_ID)
            } else {
                putString(KEY_LAST_ACTIVE_PROJECT_ID, projectId)
            }
        }.commit()
    }

    fun hasInitializedDefaultProjects(): Boolean =
        sessionPrefs.getBoolean(KEY_DEFAULT_PROJECTS_INITIALIZED, false)

    private fun markDefaultProjectsInitialized() {
        sessionPrefs.edit().putBoolean(KEY_DEFAULT_PROJECTS_INITIALIZED, true).commit()
    }

    /**
     * Initializes the app's default workspace list once:
     * DroidForge Self-Host (bundled source code) becomes the first default project.
     * If the user later deletes it, it will NOT be forcibly recreated on restart.
     */
    fun ensureDefaultProjects(): List<ProjectConfig> {
        synchronized(META_LOCK) {
            val existing = loadProjects()
            if (hasInitializedDefaultProjects()) {
                return existing
            }
            if (existing.isNotEmpty()) {
                val selfHost = if (hasBundledSelfSource() && existing.none { it.id == SELF_HOST_PROJECT_ID }) {
                    extractSelfHostEntryLocked(prepend = true)
                } else {
                    existing
                }
                markDefaultProjectsInitialized()
                return selfHost
            }

            val initial = if (hasBundledSelfSource()) {
                extractSelfHostEntryLocked(prepend = true)
            } else {
                ensureStarterProject()
            }
            markDefaultProjectsInitialized()
            return initial
        }
    }

    private fun extractSelfHostEntryLocked(prepend: Boolean): List<ProjectConfig> {
        val extracted = extractSelfSourceToProject(SELF_HOST_PROJECT_ID, clearExisting = false)
        // Re-read inside lock after extraction so concurrently created projects are never lost
        val current = loadProjects()
        if (extracted <= 0 || current.any { it.id == SELF_HOST_PROJECT_ID }) {
            return current
        }
        val config = ProjectConfig(
            id = SELF_HOST_PROJECT_ID,
            name = "DroidForge Self-Host",
            packageName = "com.aistudio.droidforge.m4k9xp.iryddv",
            githubOwner = "",
            githubRepo = "droidforge",
            branch = "main",
            lastModifiedMillis = System.currentTimeMillis()
        )
        val updated = if (prepend) listOf(config) + current else current + config
        saveProjects(updated)
        return updated
    }

    fun ensureStarterTemplateProject(): ProjectConfig {
        synchronized(META_LOCK) {
            val existing = loadProjects()
            existing.firstOrNull { it.id == STARTER_PROJECT_ID }?.let { return it }
            val starter = ProjectConfig(
                id = STARTER_PROJECT_ID,
                name = "NDK Vision Starter",
                packageName = "com.example.ndkvision",
                githubOwner = "your-github-user",
                githubRepo = "ndk-vision-starter",
                branch = "main",
                lastModifiedMillis = System.currentTimeMillis()
            )
            val root = projectDir(STARTER_PROJECT_ID).apply { mkdirs() }
            writeStarterFiles(root)
            syncVersionJson(STARTER_PROJECT_ID)
            saveProjects(existing + starter)
            return starter
        }
    }

    fun deleteProject(projectId: String): Boolean {
        synchronized(META_LOCK) {
            val existing = loadProjects()
            val target = existing.firstOrNull { it.id == projectId }
            val dir = projectDir(projectId)
            val deletedDir = if (dir.exists()) dir.deleteRecursively() else true
            val remaining = existing.filterNot { it.id == projectId }
            saveProjects(remaining)
            if (getLastActiveProjectId() == projectId) {
                setLastActiveProjectId(null)
            }
            return (target != null) && deletedDir
        }
    }

    fun ensureStarterProject(): List<ProjectConfig> {
        val existing = loadProjects()
        if (existing.isNotEmpty()) return existing

        val defaultId = "proj_ndk_starter"
        val starter = ProjectConfig(
            id = defaultId,
            name = "NDK Vision Starter",
            packageName = "com.example.ndkvision",
            githubOwner = "your-github-user",
            githubRepo = "ndk-vision-starter",
            branch = "main",
            lastModifiedMillis = System.currentTimeMillis()
        )
        val root = projectDir(defaultId).apply { mkdirs() }
        writeStarterFiles(root)
        saveProjects(listOf(starter))
        return listOf(starter)
    }

    fun hasBundledSelfSource(): Boolean {
        return runCatching {
            context.assets.open(SELF_HOST_ASSET_NAME).use { true }
        }.getOrDefault(false)
    }

    fun countBundledSelfSourceFiles(): Int {
        return runCatching {
            var count = 0
            context.assets.open(SELF_HOST_ASSET_NAME).use { input ->
                ZipInputStream(input).use { zis ->
                    var entry: ZipEntry? = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory && entry.name.isNotBlank()) count++
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
            count
        }.getOrDefault(0)
    }

    fun ensureSelfHostedProject(): ProjectConfig? {
        if (!hasBundledSelfSource()) return null
        synchronized(META_LOCK) {
            val projects = loadProjects()
            val existing = projects.firstOrNull { it.id == SELF_HOST_PROJECT_ID }
            val root = projectDir(SELF_HOST_PROJECT_ID)
            if (existing != null && root.exists() && (root.listFiles()?.isNotEmpty() == true)) {
                return existing
            }
            val config = existing ?: ProjectConfig(
                id = SELF_HOST_PROJECT_ID,
                name = "DroidForge Self-Host",
                packageName = "com.aistudio.droidforge.m4k9xp.iryddv",
                githubOwner = "",
                githubRepo = "droidforge",
                branch = "main",
                lastModifiedMillis = System.currentTimeMillis()
            )
            val extracted = extractSelfSourceToProject(SELF_HOST_PROJECT_ID, clearExisting = false)
            if (extracted <= 0) return null
            val current = loadProjects()
            if (current.none { it.id == SELF_HOST_PROJECT_ID }) {
                saveProjects(listOf(config) + current)
            } else {
                touchProject(SELF_HOST_PROJECT_ID)
            }
            return config
        }
    }

    fun restoreSelfHostedProject(): Pair<ProjectConfig, Int>? {
        if (!hasBundledSelfSource()) return null
        synchronized(META_LOCK) {
            val extracted = extractSelfSourceToProject(SELF_HOST_PROJECT_ID, clearExisting = true)
            if (extracted <= 0) return null
            val current = loadProjects()
            val existing = current.firstOrNull { it.id == SELF_HOST_PROJECT_ID }
            val config = (existing ?: ProjectConfig(
                id = SELF_HOST_PROJECT_ID,
                name = "DroidForge Self-Host",
                packageName = "com.aistudio.droidforge.m4k9xp.iryddv",
                githubOwner = "",
                githubRepo = "droidforge",
                branch = "main",
                lastModifiedMillis = System.currentTimeMillis()
            )).copy(lastModifiedMillis = System.currentTimeMillis())

            val updatedList = if (existing == null) {
                listOf(config) + current
            } else {
                current.map { if (it.id == SELF_HOST_PROJECT_ID) config else it }
            }
            saveProjects(updatedList)
            return config to extracted
        }
    }

    private fun extractSelfSourceToProject(projectId: String, clearExisting: Boolean): Int {
        val root = projectDir(projectId)
        if (clearExisting && root.exists()) {
            root.listFiles()?.forEach { child ->
                if (child.name != ".ai_history") {
                    child.deleteRecursively()
                }
            }
        }
        root.mkdirs()
        val rootCanonical = root.canonicalPath
        var extractedCount = 0

        val ok = runCatching {
            context.assets.open(SELF_HOST_ASSET_NAME).use { input ->
                ZipInputStream(input).use { zis ->
                    var entry: ZipEntry? = zis.nextEntry
                    while (entry != null) {
                        val name = entry.name.trimStart('/').replace('\\', '/')
                        if (name.isNotBlank() && !name.startsWith("__MACOSX")) {
                            val outFile = File(root, name)
                            val outCanonical = outFile.canonicalPath
                            // Strict Zip-Slip prevention
                            if (outCanonical.startsWith(rootCanonical + File.separator)) {
                                if (entry.isDirectory) {
                                    outFile.mkdirs()
                                } else {
                                    outFile.parentFile?.mkdirs()
                                    FileOutputStream(outFile).use { fos -> zis.copyTo(fos) }
                                    extractedCount++
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
            true
        }.getOrDefault(false)

        if (!ok || extractedCount <= 0) return 0
        // Keep gradlew executable locally if filesystem allows
        File(root, "gradlew").takeIf { it.exists() }?.setExecutable(true, false)
        syncVersionJson(projectId)
        touchProject(projectId)
        return extractedCount
    }

    private fun writeStarterFiles(root: File) {
        writeRawRelative(
            root,
            "app/build.gradle.kts",
            """
            plugins {
                id("com.android.application")
                id("org.jetbrains.kotlin.android")
            }

            android {
                namespace = "com.example.ndkvision"
                compileSdk = 35

                defaultConfig {
                    applicationId = "com.example.ndkvision"
                    minSdk = 24
                    targetSdk = 35
                    versionCode = 1
                    versionName = "1.0"
                    externalNativeBuild {
                        cmake {
                            cppFlags += "-std=c++17"
                        }
                    }
                }

                externalNativeBuild {
                    cmake {
                        path = file("src/main/cpp/CMakeLists.txt")
                        version = "3.22.1"
                    }
                }
            }
            """.trimIndent()
        )

        writeRawRelative(
            root,
            "app/src/main/java/com/example/ndkvision/MainActivity.kt",
            """
            package com.example.ndkvision

            import android.os.Bundle
            import android.widget.TextView
            import androidx.activity.ComponentActivity

            class MainActivity : ComponentActivity() {
                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    val tv = TextView(this).apply {
                        text = stringFromJNI()
                        textSize = 20f
                    }
                    setContentView(tv)
                }

                external fun stringFromJNI(): String

                companion object {
                    init {
                        System.loadLibrary("native_engine")
                    }
                }
            }
            """.trimIndent()
        )

        writeRawRelative(
            root,
            "app/src/main/cpp/CMakeLists.txt",
            """
            cmake_minimum_required(VERSION 3.22.1)
            project("native_engine")

            add_library(
                native_engine
                SHARED
                native-lib.cpp
            )

            find_library(log-lib log)

            target_link_libraries(
                native_engine
                ${'$'}{log-lib}
            )
            """.trimIndent()
        )

        writeRawRelative(
            root,
            "app/src/main/cpp/native-lib.cpp",
            """
            #include <jni.h>
            #include <string>

            extern "C" JNIEXPORT jstring JNICALL
            Java_com_example_ndkvision_MainActivity_stringFromJNI(
                    JNIEnv* env,
                    jobject /* this */) {
                std::string hello = "DroidForge NDK Engine Ready";
                return env->NewStringUTF(hello.c_str());
            }
            """.trimIndent()
        )

        // Create a real ELF64 AArch64 header stub for Binary Inspector demonstration
        val soFile = File(root, "app/src/main/jniLibs/arm64-v8a/libnative_engine.so")
        soFile.parentFile?.mkdirs()
        val elfHeader = ByteArray(128)
        elfHeader[0] = 0x7F
        elfHeader[1] = 'E'.code.toByte()
        elfHeader[2] = 'L'.code.toByte()
        elfHeader[3] = 'F'.code.toByte()
        elfHeader[4] = 2 // 64-bit
        elfHeader[5] = 1 // little endian
        elfHeader[6] = 1 // ELF version
        elfHeader[18] = 0xB7.toByte() // EM_AARCH64 (183)
        elfHeader[19] = 0x00
        soFile.writeBytes(elfHeader)

        writeRawRelative(
            root,
            ".github/workflows/build-and-test.yml",
            """
            name: Build APK & Optional Spawndroid Test

            on:
              workflow_dispatch:
                inputs:
                  build_type:
                    description: "Chế độ build (debug hoặc release)"
                    required: false
                    default: "debug"
                    type: choice
                    options:
                      - debug
                      - release
                  run_spawndroid:
                    description: "Chạy test trên Spawndroid sau khi build?"
                    required: false
                    default: false
                    type: boolean

            concurrency:
              group: android-build-${'$'}{{ github.ref }}
              cancel-in-progress: true

            jobs:
              build:
                runs-on: ubuntu-latest
                timeout-minutes: 25

                steps:
                  - name: Checkout source code
                    uses: actions/checkout@v4

                  - name: Setup JDK 17
                    uses: actions/setup-java@v4
                    with:
                      distribution: temurin
                      java-version: "17"

                  - name: Setup Android SDK & NDK (hỗ trợ .so)
                    uses: android-actions/setup-android@v4
                    with:
                      packages: platform-tools

                  - name: Accept SDK licenses
                    run: yes | sdkmanager --licenses > /dev/null 2>&1 || true

                  - name: Cache Gradle
                    uses: gradle/actions/setup-gradle@v4

                  - name: Cấp quyền cho gradlew
                    run: chmod +x ./gradlew

                  - name: Build APK
                    run: |
                      if [ "${'$'}{{ inputs.build_type }}" = "release" ]; then
                        ./gradlew assembleRelease
                      else
                        ./gradlew assembleDebug
                      fi

                  - name: Tìm đường dẫn file APK
                    id: find_apk
                    run: |
                      APK_PATH=${'$'}(find app/build/outputs/apk -name "*.apk" | head -n 1)
                      echo "apk_path=${'$'}APK_PATH" >> ${'$'}GITHUB_OUTPUT

                  - name: Upload APK Artifact (Luồng A)
                    uses: actions/upload-artifact@v4
                    with:
                      name: app-${'$'}{{ inputs.build_type }}-apk
                      path: ${'$'}{{ steps.find_apk.outputs.apk_path }}
                      retention-days: 7

                  - name: Cài Node.js để chạy Spawndroid CLI
                    if: ${'$'}{{ inputs.run_spawndroid == true }}
                    uses: actions/setup-node@v4
                    with:
                      node-version: "20"

                  - name: Upload & Start trên Spawndroid (Luồng B - Cloud Test)
                    if: ${'$'}{{ inputs.run_spawndroid == true }}
                    env:
                      SPAWNDROID_API_KEY: ${'$'}{{ secrets.SPAWNDROID_API_KEY }}
                    run: |
                      npx --yes spawndroid upload "${'$'}{{ steps.find_apk.outputs.apk_path }}" --json > upload.json
                      cat upload.json
            """.trimIndent()
        )
    }

    private fun writeRawRelative(root: File, relativePath: String, content: String) {
        val target = resolveSafeFile(root, relativePath) ?: return
        target.parentFile?.mkdirs()
        target.writeText(content + "\n", Charsets.UTF_8)
    }

    fun projectDir(projectId: String): File = File(workspacesRoot, projectId)

    fun resolveSafeFile(projectRoot: File, relativePath: String): File? {
        val normalized = relativePath.trim().trimStart('/').replace('\\', '/')
        if (normalized.isEmpty()) return projectRoot
        val candidate = File(projectRoot, normalized)
        val rootCanonical = projectRoot.canonicalPath
        val candidateCanonical = candidate.canonicalPath
        return if (candidateCanonical == rootCanonical ||
            candidateCanonical.startsWith(rootCanonical + File.separator)
        ) {
            candidate
        } else {
            null
        }
    }

    fun loadProjects(): List<ProjectConfig> {
        if (!projectsMetaFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(projectsMetaFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        ProjectConfig(
                            id = obj.getString("id"),
                            name = obj.getString("name"),
                            packageName = obj.optString("packageName", "com.example.app"),
                            githubOwner = obj.optString("githubOwner", ""),
                            githubRepo = obj.optString("githubRepo", ""),
                            branch = obj.optString("branch", "main"),
                            preferredAiModel = obj.optString("preferredAiModel", "gemini-3.5-flash-lite"),
                            preferredGeminiKeyId = obj.optString("preferredGeminiKeyId", "").takeIf { it.isNotBlank() },
                            aiSystemPrompt = obj.optString("aiSystemPrompt", ""),
                            useAiSystemPrompt = obj.optBoolean("useAiSystemPrompt", true),
                            aiThinkingBudget = obj.optInt("aiThinkingBudget", -1),
                            aiTemperature = obj.optDouble("aiTemperature", 0.3).toFloat().coerceIn(0f, 1.5f),
                            aiMaxOutputTokens = obj.optInt("aiMaxOutputTokens", 4096).coerceIn(256, 32768),
                            lastModifiedMillis = obj.optLong("lastModifiedMillis", System.currentTimeMillis())
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveProjects(projects: List<ProjectConfig>) {
        synchronized(META_LOCK) {
            val arr = JSONArray()
            projects.forEach { p ->
                arr.put(
                    JSONObject().apply {
                        put("id", p.id)
                        put("name", p.name)
                        put("packageName", p.packageName)
                        put("githubOwner", p.githubOwner)
                        put("githubRepo", p.githubRepo)
                        put("branch", p.branch)
                        put("preferredAiModel", p.preferredAiModel)
                        if (!p.preferredGeminiKeyId.isNullOrBlank()) {
                            put("preferredGeminiKeyId", p.preferredGeminiKeyId)
                        }
                        put("aiSystemPrompt", p.aiSystemPrompt)
                        put("useAiSystemPrompt", p.useAiSystemPrompt)
                        put("aiThinkingBudget", p.aiThinkingBudget)
                        put("aiTemperature", p.aiTemperature.toDouble())
                        put("aiMaxOutputTokens", p.aiMaxOutputTokens)
                        put("lastModifiedMillis", p.lastModifiedMillis)
                    }
                )
            }
            workspacesRoot.mkdirs()
            val tempFile = File(workspacesRoot, "projects.json.tmp")
            tempFile.writeText(arr.toString(2), Charsets.UTF_8)
            if (!tempFile.renameTo(projectsMetaFile)) {
                projectsMetaFile.writeText(arr.toString(2), Charsets.UTF_8)
                tempFile.delete()
            }
        }
    }

    fun createProject(
        name: String,
        packageName: String,
        githubOwner: String,
        githubRepo: String,
        branch: String,
        empty: Boolean = false
    ): ProjectConfig {
        val id = "proj_${UUID.randomUUID().toString().take(8)}"
        val config = ProjectConfig(
            id = id,
            name = name.ifBlank { "New Android Project" },
            packageName = packageName.ifBlank { "com.example.app" },
            githubOwner = githubOwner.trim(),
            githubRepo = githubRepo.trim(),
            branch = branch.ifBlank { "main" },
            lastModifiedMillis = System.currentTimeMillis()
        )
        val root = projectDir(id).apply { mkdirs() }
        if (!empty) {
            writeStarterFiles(root)
        }
        synchronized(META_LOCK) {
            val updated = loadProjects() + config
            saveProjects(updated)
        }
        syncVersionJson(id)
        return config
    }

    fun updateProjectConfig(updatedConfig: ProjectConfig) {
        synchronized(META_LOCK) {
            val updated = loadProjects().map { if (it.id == updatedConfig.id) updatedConfig else it }
            saveProjects(updated)
        }
    }

    fun isBinaryPath(path: String): Boolean {
        val ext = path.substringAfterLast('.', "").lowercase()
        return ext in binaryExtensions
    }

    fun listFileNodes(projectId: String, filterQuery: String = ""): List<FileNode> {
        val root = projectDir(projectId)
        if (!root.exists()) return emptyList()
        val result = mutableListOf<FileNode>()
        fun walk(dir: File, depth: Int, parentDimmed: Boolean) {
            val children = dir.listFiles()?.sortedWith(
                compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() }
            ) ?: return
            for (child in children) {
                if (child.name == ".sync_manifest.json" || child.name == ".ai_history") continue
                val rel = child.relativeTo(root).path.replace('\\', '/')
                val dimmed = parentDimmed || (child.isDirectory && child.name in dimmedFolders)
                val binary = !child.isDirectory && isBinaryPath(child.name)
                result.add(
                    FileNode(
                        relativePath = rel,
                        name = child.name,
                        isDirectory = child.isDirectory,
                        depth = depth,
                        sizeBytes = if (child.isDirectory) 0L else child.length(),
                        isBinary = binary,
                        isDimmed = dimmed
                    )
                )
                if (child.isDirectory && !dimmed) {
                    walk(child, depth + 1, dimmed)
                }
            }
        }
        walk(root, 0, false)
        return if (filterQuery.isBlank()) {
            result
        } else {
            val q = filterQuery.trim().lowercase()
            result.filter { it.relativePath.lowercase().contains(q) }
        }
    }

    fun listFilesForAi(projectId: String, subPath: String = ""): String {
        val root = projectDir(projectId)
        val startDir = if (subPath.isBlank()) root else resolveSafeFile(root, subPath) ?: return "Invalid path"
        if (!startDir.exists()) return "Path does not exist: $subPath"
        val sb = StringBuilder()
        fun walk(dir: File) {
            val children = dir.listFiles()?.sortedBy { it.name.lowercase() } ?: return
            for (child in children) {
                if (child.name in dimmedFolders || child.name == ".sync_manifest.json") continue
                val rel = child.relativeTo(root).path.replace('\\', '/')
                if (child.isDirectory) {
                    sb.appendLine("[DIR] $rel/")
                    walk(child)
                } else if (isBinaryPath(child.name)) {
                    sb.appendLine("[BIN] $rel (${child.length()} bytes)")
                } else {
                    sb.appendLine("[FILE] $rel (${child.length()} bytes)")
                }
            }
        }
        walk(startDir)
        return sb.toString().ifBlank { "(empty directory)" }
    }

    fun readTextFile(projectId: String, relativePath: String): String {
        val root = projectDir(projectId)
        val file = resolveSafeFile(root, relativePath) ?: return ""
        if (!file.exists() || file.isDirectory || isBinaryPath(relativePath)) return ""
        return file.readText(Charsets.UTF_8)
    }

    fun readFileLines(projectId: String, relativePath: String, startLine: Int?, endLine: Int?): String {
        val root = projectDir(projectId)
        val file = resolveSafeFile(root, relativePath) ?: return "Error: Invalid path"
        if (!file.exists() || file.isDirectory) return "Error: File not found: $relativePath"
        if (isBinaryPath(relativePath)) return "Binary file ($relativePath), size=${file.length()} bytes"
        val lines = file.readLines(Charsets.UTF_8)
        val from = ((startLine ?: 1) - 1).coerceIn(0, lines.size)
        val to = (endLine ?: minOf(lines.size, from + 250)).coerceIn(from, lines.size)
        return buildString {
            appendLine("File: $relativePath (lines ${from + 1}..$to of ${lines.size})")
            for (i in from until to) {
                appendLine("${i + 1}: ${lines[i]}")
            }
        }
    }

    fun writeTextFile(projectId: String, relativePath: String, content: String): Boolean {
        val root = projectDir(projectId)
        val file = resolveSafeFile(root, relativePath) ?: return false
        file.parentFile?.mkdirs()
        file.writeText(content, Charsets.UTF_8)
        touchProject(projectId)
        return true
    }

    fun createFolder(projectId: String, relativePath: String): Boolean {
        val root = projectDir(projectId)
        val dir = resolveSafeFile(root, relativePath) ?: return false
        return dir.mkdirs()
    }

    fun deletePath(projectId: String, relativePath: String): Boolean {
        val root = projectDir(projectId)
        val target = resolveSafeFile(root, relativePath) ?: return false
        if (target == root || !target.exists()) return false
        val deleted = target.deleteRecursively()
        if (deleted) touchProject(projectId)
        return deleted
    }

    fun renameFile(projectId: String, relativePath: String, newName: String): String? {
        if (newName.contains('/') || newName.contains('\\') || newName.isBlank()) return null
        val root = projectDir(projectId)
        val src = resolveSafeFile(root, relativePath) ?: return null
        val parent = src.parentFile ?: return null
        val dst = File(parent, newName.trim())
        if (!src.exists() || dst.exists()) return null
        return if (src.renameTo(dst)) {
            touchProject(projectId)
            dst.relativeTo(root).path.replace('\\', '/')
        } else {
            null
        }
    }

    fun replaceBinaryFromUri(projectId: String, relativePath: String, uri: Uri): Boolean {
        val root = projectDir(projectId)
        val dst = resolveSafeFile(root, relativePath) ?: return false
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                dst.parentFile?.mkdirs()
                FileOutputStream(dst).use { out -> input.copyTo(out) }
            } ?: return false
            touchProject(projectId)
            true
        }.getOrDefault(false)
    }

    fun inspectBinary(projectId: String, relativePath: String): BinaryInfo? {
        val root = projectDir(projectId)
        val file = resolveSafeFile(root, relativePath) ?: return null
        if (!file.exists() || file.isDirectory) return null
        val bytes = file.readBytes()
        val sha256 = MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
        val ext = file.extension.lowercase()
        val detectedAbi = detectAbi(relativePath, bytes, ext)
        return BinaryInfo(
            relativePath = relativePath,
            fileName = file.name,
            sizeBytes = file.length(),
            extension = ext,
            detectedAbi = detectedAbi,
            sha256 = sha256
        )
    }

    private fun detectAbi(path: String, bytes: ByteArray, ext: String): String? {
        if (ext == "so" && bytes.size >= 20 &&
            bytes[0] == 0x7F.toByte() && bytes[1] == 'E'.code.toByte() &&
            bytes[2] == 'L'.code.toByte() && bytes[3] == 'F'.code.toByte()
        ) {
            val machine = (bytes[18].toInt() and 0xFF) or ((bytes[19].toInt() and 0xFF) shl 8)
            return when (machine) {
                0xB7 -> "arm64-v8a (ELF64 AArch64)"
                0x28 -> "armeabi-v7a (ELF32 ARM)"
                0x3E -> "x86_64 (ELF64)"
                0x03 -> "x86 (ELF32)"
                else -> "ELF machine=0x${machine.toString(16)}"
            }
        }
        return when {
            path.contains("arm64-v8a") -> "arm64-v8a"
            path.contains("armeabi-v7a") -> "armeabi-v7a"
            path.contains("x86_64") -> "x86_64"
            path.contains("/x86/") -> "x86"
            else -> null
        }
    }

    fun saveSnapshot(projectId: String, relativePath: String, description: String): SnapshotEntry? {
        val root = projectDir(projectId)
        val source = resolveSafeFile(root, relativePath) ?: return null
        if (!source.exists() || source.isDirectory || isBinaryPath(relativePath)) return null
        val timestamp = System.currentTimeMillis()
        val snapId = "${timestamp}_${UUID.randomUUID().toString().take(6)}"
        val historyDir = File(root, ".ai_history/$snapId").apply { mkdirs() }
        val backupFile = File(historyDir, relativePath)
        backupFile.parentFile?.mkdirs()
        source.copyTo(backupFile, overwrite = true)

        val meta = JSONObject().apply {
            put("id", snapId)
            put("timestamp", timestamp)
            put("filePath", relativePath)
            put("description", description)
        }
        File(historyDir, "snapshot.json").writeText(meta.toString(), Charsets.UTF_8)
        return SnapshotEntry(snapId, timestamp, relativePath, description)
    }

    fun listSnapshots(projectId: String): List<SnapshotEntry> {
        val historyRoot = File(projectDir(projectId), ".ai_history")
        if (!historyRoot.exists()) return emptyList()
        return historyRoot.listFiles()
            ?.mapNotNull { dir ->
                val metaFile = File(dir, "snapshot.json")
                if (!metaFile.exists()) return@mapNotNull null
                runCatching {
                    val obj = JSONObject(metaFile.readText(Charsets.UTF_8))
                    SnapshotEntry(
                        id = obj.getString("id"),
                        timestamp = obj.getLong("timestamp"),
                        filePath = obj.getString("filePath"),
                        description = obj.optString("description", "")
                    )
                }.getOrNull()
            }
            ?.sortedByDescending { it.timestamp }
            ?: emptyList()
    }

    fun revertSnapshot(projectId: String, snapshotId: String): String? {
        val root = projectDir(projectId)
        val historyDir = File(root, ".ai_history/$snapshotId")
        val metaFile = File(historyDir, "snapshot.json")
        if (!metaFile.exists()) return null
        return runCatching {
            val obj = JSONObject(metaFile.readText(Charsets.UTF_8))
            val relPath = obj.getString("filePath")
            val backupFile = resolveSafeFile(historyDir, relPath) ?: return null
            val target = resolveSafeFile(root, relPath) ?: return null
            if (!backupFile.exists()) return null
            target.parentFile?.mkdirs()
            backupFile.copyTo(target, overwrite = true)
            touchProject(projectId)
            relPath
        }.getOrNull()
    }

    fun importZipIntoNewOrExistingProject(zipUri: Uri, targetProjectId: String? = null): ProjectConfig? {
        val config = if (targetProjectId != null) {
            loadProjects().firstOrNull { it.id == targetProjectId }
        } else {
            null
        } ?: createProject(
            name = "Imported Project",
            packageName = "com.example.imported",
            githubOwner = "",
            githubRepo = "",
            branch = "main"
        )

        val root = projectDir(config.id)
        val rootCanonical = root.canonicalPath
        return runCatching {
            context.contentResolver.openInputStream(zipUri)?.use { input ->
                ZipInputStream(input).use { zis ->
                    var entry: ZipEntry? = zis.nextEntry
                    while (entry != null) {
                        val name = entry.name.trimStart('/')
                        if (name.isNotBlank() && !name.startsWith("__MACOSX")) {
                            val outFile = File(root, name)
                            val outCanonical = outFile.canonicalPath
                            // Strict Zip-Slip prevention
                            if (outCanonical.startsWith(rootCanonical + File.separator)) {
                                if (entry.isDirectory) {
                                    outFile.mkdirs()
                                } else {
                                    outFile.parentFile?.mkdirs()
                                    FileOutputStream(outFile).use { fos -> zis.copyTo(fos) }
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
            touchProject(config.id)
            config
        }.getOrNull()
    }

    fun exportProjectToZip(projectId: String, outputUri: Uri): Boolean {
        val root = projectDir(projectId)
        if (!root.exists()) return false
        return runCatching {
            context.contentResolver.openOutputStream(outputUri)?.use { os ->
                ZipOutputStream(os).use { zos ->
                    root.walkTopDown().forEach { file ->
                        val rel = file.relativeTo(root).path.replace('\\', '/')
                        if (rel.isNotEmpty() &&
                            !rel.startsWith(".ai_history") &&
                            !rel.startsWith(".git/") &&
                            rel != ".sync_manifest.json" &&
                            !file.isDirectory
                        ) {
                            zos.putNextEntry(ZipEntry(rel))
                            FileInputStream(file).use { fis -> fis.copyTo(zos) }
                            zos.closeEntry()
                        }
                    }
                }
            } ?: return false
            true
        }.getOrDefault(false)
    }

    /**
     * Computes changed files since last GitHub push using SHA-1 hashes.
     * Returns map of relativePath -> File for changed/new files, plus deleted paths.
     */
    fun computeDeltaChanges(projectId: String): Pair<Map<String, File>, List<String>> {
        val root = projectDir(projectId)
        val manifestFile = File(root, ".sync_manifest.json")
        val previousHashes = mutableMapOf<String, String>()
        if (manifestFile.exists()) {
            runCatching {
                val obj = JSONObject(manifestFile.readText(Charsets.UTF_8))
                obj.keys().forEach { key -> previousHashes[key] = obj.getString(key) }
            }
        }

        val currentFiles = mutableMapOf<String, Pair<File, String>>()
        root.walkTopDown()
            .onEnter { dir -> dir.name !in dimmedFolders }
            .forEach { file ->
                if (!file.isDirectory && file.name != ".sync_manifest.json") {
                    val rel = file.relativeTo(root).path.replace('\\', '/')
                    currentFiles[rel] = file to sha1(file.readBytes())
                }
            }

        val changed = mutableMapOf<String, File>()
        for ((rel, pair) in currentFiles) {
            if (previousHashes[rel] != pair.second) {
                changed[rel] = pair.first
            }
        }
        val deleted = previousHashes.keys.filter { it !in currentFiles }
        return changed to deleted
    }

    fun markSynced(projectId: String) {
        val root = projectDir(projectId)
        val manifestFile = File(root, ".sync_manifest.json")
        val obj = JSONObject()
        root.walkTopDown()
            .onEnter { dir -> dir.name !in dimmedFolders }
            .forEach { file ->
                if (!file.isDirectory && file.name != ".sync_manifest.json") {
                    val rel = file.relativeTo(root).path.replace('\\', '/')
                    obj.put(rel, sha1(file.readBytes()))
                }
            }
        manifestFile.writeText(obj.toString(2), Charsets.UTF_8)
    }

    fun saveClonedRepositoryFiles(projectId: String, clonedFiles: Map<String, ByteArray>) {
        val root = projectDir(projectId)
        root.mkdirs()
        for ((relPath, bytes) in clonedFiles) {
            val target = resolveSafeFile(root, relPath) ?: continue
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
        }
        syncVersionJson(projectId)
        markSynced(projectId)
        touchProject(projectId)
    }

    /**
     * Scans project directories & files and updates version.json at project root.
     * Increments file version whenever a file's SHA-1 hash changes.
     */
    fun syncVersionJson(projectId: String): List<VersionFileEntry> {
        val root = projectDir(projectId)
        if (!root.exists()) return emptyList()
        val versionFile = File(root, "version.json")
        val existingEntries = readVersionEntries(versionFile).associateBy { it.path }
        val existingProjectVersion = if (versionFile.exists()) {
            runCatching { JSONObject(versionFile.readText(Charsets.UTF_8)).optInt("projectVersion", 1) }.getOrDefault(1)
        } else 0

        val nowIso = isoUtcNow()
        val directories = mutableListOf<String>()
        val updatedEntries = mutableListOf<VersionFileEntry>()
        var anyFileChanged = false

        root.walkTopDown()
            .onEnter { dir -> dir.name !in dimmedFolders }
            .forEach { file ->
                if (file == root) return@forEach
                val rel = file.relativeTo(root).path.replace('\\', '/')
                if (file.isDirectory) {
                    directories.add("$rel/")
                } else if (rel != ".sync_manifest.json" && rel != "version.json") {
                    val bytes = file.readBytes()
                    val hash = sha1(bytes)
                    val prev = existingEntries[rel]
                    val entry = if (prev == null) {
                        anyFileChanged = true
                        VersionFileEntry(rel, 1, nowIso, hash, bytes.size.toLong())
                    } else if (prev.sha1 != hash) {
                        anyFileChanged = true
                        VersionFileEntry(rel, prev.version + 1, nowIso, hash, bytes.size.toLong())
                    } else {
                        prev
                    }
                    updatedEntries.add(entry)
                }
            }

        val sortedEntries = updatedEntries.sortedBy { it.path }
        val nextProjVersion = if (anyFileChanged) existingProjectVersion + 1 else maxOf(1, existingProjectVersion)

        val rootJson = JSONObject().apply {
            put("projectVersion", nextProjVersion)
            put("updatedAt", nowIso)
            put("directories", JSONArray(directories.sorted()))
            put(
                "files",
                JSONArray().apply {
                    sortedEntries.forEach { e ->
                        put(
                            JSONObject().apply {
                                put("path", e.path)
                                put("version", e.version)
                                put("modifiedAt", e.modifiedAt)
                                put("sha1", e.sha1)
                                put("sizeBytes", e.sizeBytes)
                            }
                        )
                    }
                }
            )
        }
        versionFile.writeText(rootJson.toString(2), Charsets.UTF_8)
        return sortedEntries
    }

    private fun readVersionEntries(file: File): List<VersionFileEntry> {
        if (!file.exists()) return emptyList()
        return parseVersionEntriesFromJson(file.readText(Charsets.UTF_8))
    }

    fun parseVersionEntriesFromJson(rawJson: String): List<VersionFileEntry> {
        if (rawJson.isBlank()) return emptyList()
        return runCatching {
            val obj = JSONObject(rawJson)
            val arr = obj.optJSONArray("files") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.getJSONObject(i)
                    add(
                        VersionFileEntry(
                            path = item.getString("path"),
                            version = item.optInt("version", 1),
                            modifiedAt = item.optString("modifiedAt", ""),
                            sha1 = item.optString("sha1", ""),
                            sizeBytes = item.optLong("sizeBytes", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun compareWithRemoteVersion(projectId: String, remoteVersionJson: String?): List<VersionComparisonItem> {
        val localEntries = syncVersionJson(projectId)
        val remoteMap = if (!remoteVersionJson.isNullOrBlank()) {
            parseVersionEntriesFromJson(remoteVersionJson).associateBy { it.path }
        } else {
            emptyMap()
        }
        return localEntries.map { local ->
            val remoteVer = remoteMap[local.path]?.version ?: 0
            VersionComparisonItem(
                path = local.path,
                localVersion = local.version,
                remoteVersion = remoteVer,
                modifiedAt = local.modifiedAt,
                sizeBytes = local.sizeBytes,
                isNewerOrNew = local.version > remoteVer
            )
        }
    }

    data class GitPushPlan(
        val orderedFiles: List<Pair<String, File>>,
        val skippedByLimitCount: Int,
        val hasVersionJson: Boolean
    )

    fun planGitPush(
        projectId: String,
        mode: GitPushMode,
        selectedPaths: Set<String>,
        remoteVersionJson: String?,
        enforceBatchLimit100: Boolean = true,
        bypassLimitHeavyFiles: Set<String> = emptySet()
    ): GitPushPlan {
        val root = projectDir(projectId)
        val comparisons = compareWithRemoteVersion(projectId, remoteVersionJson)
        val candidatePaths = when (mode) {
            GitPushMode.VERSION_JSON_DIFF -> comparisons.filter { it.isNewerOrNew }.map { it.path }
            GitPushMode.SELECTED_FILES -> selectedPaths.toList().sorted()
            GitPushMode.ALL_FILES -> comparisons.map { it.path }
        }.distinct()

        val finalPaths = if (!enforceBatchLimit100) {
            candidatePaths
        } else {
            val forced = candidatePaths.filter { it in bypassLimitHeavyFiles }
            val normal = candidatePaths.filterNot { it in bypassLimitHeavyFiles }
            val cappedNormal = normal.take(100)
            (cappedNormal + forced).distinct()
        }

        val skippedCount = if (enforceBatchLimit100) {
            val normalCount = candidatePaths.count { it !in bypassLimitHeavyFiles }
            (normalCount - 100).coerceAtLeast(0)
        } else 0

        val ordered = finalPaths.mapNotNull { rel ->
            val f = resolveSafeFile(root, rel)
            if (f != null && f.exists() && !f.isDirectory) rel to f else null
        }

        val hasVersionJson = File(root, "version.json").exists()
        return GitPushPlan(
            orderedFiles = ordered,
            skippedByLimitCount = skippedCount,
            hasVersionJson = hasVersionJson
        )
    }

    /**
     * Builds an intermediate or final version.json reflecting remote state merged with
     * local entries for files that have actually been uploaded up to this checkpoint.
     * Returns null if version.json does not exist in the project.
     */
    fun buildCheckpointVersionJson(
        projectId: String,
        pushedPathsSoFar: Set<String>,
        remoteVersionJson: String?
    ): String? {
        val root = projectDir(projectId)
        val versionFile = File(root, "version.json")
        if (!versionFile.exists()) return null

        val localEntries = readVersionEntries(versionFile).associateBy { it.path }
        val remoteEntries = if (!remoteVersionJson.isNullOrBlank()) {
            parseVersionEntriesFromJson(remoteVersionJson).associateBy { it.path }
        } else {
            emptyMap()
        }

        val mergedMap = linkedMapOf<String, VersionFileEntry>()
        remoteEntries.forEach { (k, v) -> mergedMap[k] = v }
        pushedPathsSoFar.forEach { path ->
            localEntries[path]?.let { mergedMap[path] = it }
        }

        val directories = runCatching {
            JSONObject(versionFile.readText(Charsets.UTF_8)).optJSONArray("directories") ?: JSONArray()
        }.getOrDefault(JSONArray())
        val localProjectVer = runCatching {
            JSONObject(versionFile.readText(Charsets.UTF_8)).optInt("projectVersion", 1)
        }.getOrDefault(1)

        val rootJson = JSONObject().apply {
            put("projectVersion", localProjectVer)
            put("updatedAt", isoUtcNow())
            put("directories", directories)
            put(
                "files",
                JSONArray().apply {
                    mergedMap.values.sortedBy { it.path }.forEach { e ->
                        put(
                            JSONObject().apply {
                                put("path", e.path)
                                put("version", e.version)
                                put("modifiedAt", e.modifiedAt)
                                put("sha1", e.sha1)
                                put("sizeBytes", e.sizeBytes)
                            }
                        )
                    }
                }
            )
        }
        return rootJson.toString(2)
    }

    fun collectFilesForGitPush(
        projectId: String,
        mode: GitPushMode,
        selectedPaths: Set<String>,
        remoteVersionJson: String?
    ): Map<String, File> {
        val root = projectDir(projectId)
        val plan = planGitPush(
            projectId = projectId,
            mode = mode,
            selectedPaths = selectedPaths,
            remoteVersionJson = remoteVersionJson,
            enforceBatchLimit100 = false
        )
        val result = linkedMapOf<String, File>()
        plan.orderedFiles.forEach { (rel, file) -> result[rel] = file }
        val versionFile = File(root, "version.json")
        if (versionFile.exists() && result.isNotEmpty()) {
            result["version.json"] = versionFile
        }
        return result
    }

    private fun isoUtcNow(): String {
        return SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())
    }

    private fun sha1(bytes: ByteArray): String {
        return MessageDigest.getInstance("SHA-1")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
    }

    private fun touchProject(projectId: String) {
        val updated = loadProjects().map {
            if (it.id == projectId) it.copy(lastModifiedMillis = System.currentTimeMillis()) else it
        }
        saveProjects(updated)
    }
}

package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.core.logparser.LogParser
import com.example.data.workspace.WorkspaceManager
import com.example.model.GitPushMode
import com.example.model.LogLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class IdeCoreLogicTest {

    @Test
    fun logParserExtractsGradleAndNdkErrorBlocks() {
        val sampleLog = """
            === Build APK ===
            > Task :app:compileDebugKotlin
            e: file:///app/MainActivity.kt:14:9 Unresolved reference: missingFn
            > Task :app:compileDebugKotlin FAILED
            clang++: error: undefined reference to 'cv::Mat::release()'
            ld.lld: error: failed to link libnative_engine.so
            FAILURE: Build failed with an exception.
        """.trimIndent()

        val (lines, blocks) = LogParser.parseRawLog(sampleLog)
        assertTrue(lines.any { it.level == LogLevel.ERROR })
        assertTrue(blocks.isNotEmpty())
        val formatted = LogParser.formatAllErrorBlocks(blocks, "https://github.com/org/repo/actions/runs/1")
        assertTrue(formatted.contains("undefined reference"))
        assertTrue(formatted.contains("https://github.com/org/repo/actions/runs/1"))
    }

    @Test
    fun workspaceInspectsElfAbiAndSupportsSnapshotRevert() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val manager = WorkspaceManager(app)
        val projects = manager.ensureStarterProject()
        val project = projects.first()

        val bin = manager.inspectBinary(project.id, "app/src/main/jniLibs/arm64-v8a/libnative_engine.so")
        assertNotNull(bin)
        assertTrue(bin!!.detectedAbi!!.contains("arm64-v8a"))
        assertEquals(64, bin.sha256.length)

        val path = "app/src/main/cpp/native-lib.cpp"
        val original = manager.readTextFile(project.id, path)
        val snap = manager.saveSnapshot(project.id, path, "Before test edit")
        assertNotNull(snap)
        manager.writeTextFile(project.id, path, "// modified")
        val revertedPath = manager.revertSnapshot(project.id, snap!!.id)
        assertEquals(path, revertedPath)
        assertEquals(original, manager.readTextFile(project.id, path))
    }

    @Test
    fun versionJsonTracksIncrementingVersionsAndFiltersPushFiles() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val manager = WorkspaceManager(app)
        val emptyProj = manager.createProject("EmptyRepo", "com.example.empty", "octo", "demo", "main", empty = true)

        manager.saveClonedRepositoryFiles(
            emptyProj.id,
            mapOf(
                "README.md" to "# Hello".toByteArray(),
                "src/App.kt" to "fun main() {}".toByteArray()
            )
        )
        val remoteSnapshot = manager.readTextFile(emptyProj.id, "version.json")
        val remotePaths = manager.parseVersionEntriesFromJson(remoteSnapshot).map { it.path }.toSet()
        assertTrue("README.md" in remotePaths)
        assertTrue("src/App.kt" in remotePaths)

        // Modify only src/App.kt locally -> its version increments to 2
        manager.writeTextFile(emptyProj.id, "src/App.kt", "fun main() { println(1) }")
        val comparisons = manager.compareWithRemoteVersion(emptyProj.id, remoteSnapshot)
        val appItem = comparisons.first { it.path == "src/App.kt" }
        val readmeItem = comparisons.first { it.path == "README.md" }
        assertEquals(2, appItem.localVersion)
        assertEquals(1, appItem.remoteVersion)
        assertTrue(appItem.isNewerOrNew)
        assertFalse(readmeItem.isNewerOrNew)

        val diffPush = manager.collectFilesForGitPush(
            projectId = emptyProj.id,
            mode = GitPushMode.VERSION_JSON_DIFF,
            selectedPaths = emptySet(),
            remoteVersionJson = remoteSnapshot
        )
        assertTrue("src/App.kt" in diffPush)
        assertTrue("version.json" in diffPush)
        assertFalse("README.md" in diffPush)

        val selectedPush = manager.collectFilesForGitPush(
            projectId = emptyProj.id,
            mode = GitPushMode.SELECTED_FILES,
            selectedPaths = setOf("README.md"),
            remoteVersionJson = remoteSnapshot
        )
        assertTrue("README.md" in selectedPush)
        assertTrue("version.json" in selectedPush)
        assertFalse("src/App.kt" in selectedPush)

        val allPush = manager.collectFilesForGitPush(
            projectId = emptyProj.id,
            mode = GitPushMode.ALL_FILES,
            selectedPaths = emptySet(),
            remoteVersionJson = remoteSnapshot
        )
        assertTrue("README.md" in allPush)
        assertTrue("src/App.kt" in allPush)
        assertTrue("version.json" in allPush)
    }

    @Test
    fun planGitPushEnforces100FileLimitAndCheckpointVersionJson() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val manager = WorkspaceManager(app)
        val proj = manager.createProject("BatchTest", "com.example.batch", "octo", "batch", "main", empty = true)

        val initialFiles = (1..120).associate { i ->
            "src/File${"%03d".format(i)}.kt" to "val x = $i".toByteArray()
        } + ("libs/heavy.so" to ByteArray(1024))
        manager.saveClonedRepositoryFiles(proj.id, initialFiles)
        val remoteJson = manager.readTextFile(proj.id, "version.json")

        // Modify all 121 files so all are newer locally
        for (i in 1..120) {
            manager.writeTextFile(proj.id, "src/File${"%03d".format(i)}.kt", "val x = ${i + 1000}")
        }
        manager.writeTextFile(proj.id, "libs/heavy.so", "heavy_v2")
        manager.syncVersionJson(proj.id)

        // Default limit: max 100 normal files + pinned heavy file bypasses limit
        val cappedPlan = manager.planGitPush(
            projectId = proj.id,
            mode = GitPushMode.VERSION_JSON_DIFF,
            selectedPaths = emptySet(),
            remoteVersionJson = remoteJson,
            enforceBatchLimit100 = true,
            bypassLimitHeavyFiles = setOf("libs/heavy.so")
        )
        assertEquals(101, cappedPlan.orderedFiles.size)
        assertEquals(20, cappedPlan.skippedByLimitCount)
        assertTrue(cappedPlan.orderedFiles.any { it.first == "libs/heavy.so" })
        assertTrue(cappedPlan.hasVersionJson)

        // Unlimited mode (advanced setting): pushes all 121 files
        val unlimitedPlan = manager.planGitPush(
            projectId = proj.id,
            mode = GitPushMode.VERSION_JSON_DIFF,
            selectedPaths = emptySet(),
            remoteVersionJson = remoteJson,
            enforceBatchLimit100 = false
        )
        assertEquals(121, unlimitedPlan.orderedFiles.size)
        assertEquals(0, unlimitedPlan.skippedByLimitCount)

        // Checkpoint after first 50 files: only first 50 files become v2 in checkpoint version.json
        val first50Paths = unlimitedPlan.orderedFiles.take(50).map { it.first }.toSet()
        val checkpoint50Json = manager.buildCheckpointVersionJson(proj.id, first50Paths, remoteJson)
        assertNotNull(checkpoint50Json)
        val parsed50 = manager.parseVersionEntriesFromJson(checkpoint50Json!!).associateBy { it.path }
        val pushedSample = first50Paths.first()
        val unpushedSample = unlimitedPlan.orderedFiles[60].first
        assertEquals(2, parsed50[pushedSample]!!.version)
        assertEquals(1, parsed50[unpushedSample]!!.version)
    }

    @Test
    fun selfHostedSourceBundleUnpacksCleanlyWithoutSecrets() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val manager = WorkspaceManager(app)
        assertTrue(manager.hasBundledSelfSource())
        assertTrue(manager.countBundledSelfSourceFiles() > 20)

        val selfHost = manager.ensureSelfHostedProject()
        assertNotNull(selfHost)
        assertEquals(WorkspaceManager.SELF_HOST_PROJECT_ID, selfHost!!.id)

        val root = manager.projectDir(selfHost.id)
        assertTrue(java.io.File(root, "gradlew").exists())
        assertTrue(java.io.File(root, "app/build.gradle.kts").exists())
        assertTrue(java.io.File(root, ".github/workflows/build-and-test.yml").exists())
        assertFalse(java.io.File(root, ".env").exists())
        assertFalse(java.io.File(root, "debug.keystore").exists())
        assertFalse(java.io.File(root, "debug.keystore.base64").exists())
        val envExample = java.io.File(root, ".env.example")
        if (envExample.exists()) {
            val content = envExample.readText()
            assertTrue(content.contains("MY_DEFAULT_GITHUB_TOKEN"))
            assertFalse(content.contains("github_" + "pat_"))
        }
        assertTrue(manager.isBinaryPath("app/src/main/res/font/jetbrains_mono.ttf"))
    }

    @Test
    fun vaultTreatsPlaceholderDefaultGithubTokenAsUnsetAndRespectsExplicitOverride() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = app.getSharedPreferences("droidforge_encrypted_vault", android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val vault = com.example.core.security.VaultManager(app)
        assertFalse(vault.getDefaultGithubToken() == "MY_DEFAULT_GITHUB_TOKEN")

        // Explicitly clearing in Vault persists empty string and overrides any BuildConfig default
        prefs.edit().putString("enc_github_token", "").commit()
        assertEquals("", vault.getGithubToken())
        assertFalse(vault.isUsingDefaultGithubToken())
    }

    @Test
    fun defaultSelfHostStickySessionAndDeleteLifecycle() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val manager = WorkspaceManager(app)

        // Fresh default init puts DroidForge Self-Host first
        val defaults = manager.ensureDefaultProjects()
        assertTrue(defaults.isNotEmpty())
        assertEquals(WorkspaceManager.SELF_HOST_PROJECT_ID, defaults.first().id)

        // Before entering any project, lastActiveProjectId is null (stays on Welcome screen)
        assertEquals(null, manager.getLastActiveProjectId())

        // Enter a project -> persisted across fresh WorkspaceManager instances
        manager.setLastActiveProjectId(WorkspaceManager.SELF_HOST_PROJECT_ID)
        assertEquals(WorkspaceManager.SELF_HOST_PROJECT_ID, WorkspaceManager(app).getLastActiveProjectId())

        // Explicit exit -> clears sticky project (returns to Welcome/Hub)
        manager.setLastActiveProjectId(null)
        assertEquals(null, WorkspaceManager(app).getLastActiveProjectId())

        // Open basic starter template on demand
        val starter = manager.ensureStarterTemplateProject()
        assertEquals(WorkspaceManager.STARTER_PROJECT_ID, starter.id)
        manager.setLastActiveProjectId(starter.id)

        // Deleting active project removes it and clears sticky session
        assertTrue(manager.deleteProject(starter.id))
        assertEquals(null, manager.getLastActiveProjectId())
        assertFalse(manager.loadProjects().any { it.id == starter.id })

        // Deleting Self-Host removes it permanently across re-init (user can restore manually)
        assertTrue(manager.deleteProject(WorkspaceManager.SELF_HOST_PROJECT_ID))
        val afterDelete = manager.ensureDefaultProjects()
        assertFalse(afterDelete.any { it.id == WorkspaceManager.SELF_HOST_PROJECT_ID })
    }

    @Test
    fun geminiSseMergerAndHistorySanitizerWorkCorrectly() {
        val client = com.example.data.remote.gemini.GeminiApiClient()
        val merged = mutableListOf<org.json.JSONObject>()

        client.appendSseChunkParts(
            """{"candidates":[{"content":{"parts":[{"thought":true,"text":"Think 1. "}]}}]}""",
            merged
        )
        client.appendSseChunkParts(
            """{"candidates":[{"content":{"parts":[{"thought":true,"text":"Think 2."}]}}]}""",
            merged
        )
        client.appendSseChunkParts(
            """{"candidates":[{"content":{"parts":[{"text":"Hello "}]}}]}""",
            merged
        )
        client.appendSseChunkParts(
            """{"candidates":[{"content":{"parts":[{"text":"world!"}]}}]}""",
            merged
        )
        client.appendSseChunkParts(
            """{"candidates":[{"content":{"parts":[{"functionCall":{"name":"list_files","args":{}},"thoughtSignature":"sig_123"}]}}]}""",
            merged
        )

        assertEquals(3, merged.size)
        assertEquals(true, merged[0].optBoolean("thought", false))
        assertEquals("Think 1. Think 2.", merged[0].getString("text"))
        assertEquals("Hello world!", merged[1].getString("text"))
        assertEquals("list_files", merged[2].getJSONObject("functionCall").getString("name"))
        assertEquals("sig_123", merged[2].getString("thoughtSignature"))

        val history = listOf(
            com.example.model.ChatMessage(id = "m0", isUser = false, text = "Orphan model msg"),
            com.example.model.ChatMessage(id = "m1", isUser = true, text = "Hi"),
            com.example.model.ChatMessage(id = "m2", isUser = false, text = "Đã dừng phản hồi AI."),
            com.example.model.ChatMessage(id = "m3", isUser = true, text = "Retry"),
            com.example.model.ChatMessage(id = "m4", isUser = false, text = "Ok!"),
            com.example.model.ChatMessage(id = "m5", isUser = true, text = "Dangling user")
        )
        val contents = client.buildSanitizedContents(history, "Active project: Demo", "New prompt")
        assertEquals(3, contents.length())
        assertEquals("user", contents.getJSONObject(0).getString("role"))
        assertTrue(contents.getJSONObject(0).getJSONArray("parts").getJSONObject(0).getString("text").contains("Retry"))
        assertEquals("model", contents.getJSONObject(1).getString("role"))
        assertEquals("Ok!", contents.getJSONObject(1).getJSONArray("parts").getJSONObject(0).getString("text"))
        assertEquals("user", contents.getJSONObject(2).getString("role"))
        assertTrue(contents.getJSONObject(2).getJSONArray("parts").getJSONObject(0).getString("text").contains("New prompt"))
    }
}

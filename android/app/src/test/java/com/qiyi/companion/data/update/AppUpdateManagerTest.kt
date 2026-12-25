package com.qiyi.companion.data.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AppUpdateManagerTest {
    private lateinit var tempDir: File
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("qiyi-update-test").toFile()
        server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
        tempDir.deleteRecursively()
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun MockWebServer.loopbackUrl(path: String): String =
        "http://127.0.0.1:$port$path"

    private fun buildManifestJson(
        channel: String = "standard",
        versionCode: Long = 29L,
        versionName: String = "1.10.0",
        minSupportedVersionCode: Long = 0L,
        forceUpdate: Boolean = false,
        apkUrl: String,
        backupUrls: List<String> = emptyList(),
        sha256: String,
        sizeBytes: Long,
        rolloutPercent: Int = 100
    ): String {
        val backupsJson = backupUrls.joinToString(",") { "\"$it\"" }
        return """
            {
              "schemaVersion": 1,
              "channel": "$channel",
              "latestVersionCode": $versionCode,
              "latestVersionName": "$versionName",
              "minSupportedVersionCode": $minSupportedVersionCode,
              "forceUpdate": $forceUpdate,
              "publishedAt": "2026-12-25T10:00:00Z",
              "releaseNotes": "1. 优化体验\n2. 修复问题",
              "apkUrl": "$apkUrl",
              "backupUrls": [$backupsJson],
              "sha256": "$sha256",
              "sizeBytes": $sizeBytes,
              "rolloutPercent": $rolloutPercent
            }
        """.trimIndent()
    }

    // --- 1. URL & Manifest Security Validation ---

    @Test
    fun `validateUrl rejects public cleartext HTTP and embedded credentials`() {
        assertTrue(UpdateValidator.validateUrl("https://dl.example.com/qiyi/standard/latest.json").isSuccess)
        assertTrue(UpdateValidator.validateUrl("http://dl.example.com/qiyi/standard/latest.json", allowCleartextLocal = true).isFailure)
        assertTrue(UpdateValidator.validateUrl("https://user:pass@dl.example.com/latest.json").isFailure)
        assertTrue(UpdateValidator.validateUrl("http://192.168.1.20:8080/latest.json", allowCleartextLocal = false).isFailure)
        assertTrue(UpdateValidator.validateUrl("http://192.168.1.20:8080/latest.json", allowCleartextLocal = true).isSuccess)
        assertTrue(UpdateValidator.validateUrl("http://127.0.0.1:4317/latest.json", allowCleartextLocal = true).isSuccess)
    }

    @Test
    fun `parseAndValidateManifest rejects HTML 200, cross-channel, bad sha256, and malformed JSON`() {
        val validSha = sha256Hex("apk-bytes".toByteArray())
        // Captive portal / proxy HTML returned with HTTP 200
        assertTrue(
            UpdateValidator.parseAndValidateManifest("<html><body>Login</body></html>", "standard").isFailure
        )
        // Truncated / malformed JSON
        assertTrue(
            UpdateValidator.parseAndValidateManifest("{invalid-json", "standard").isFailure
        )
        // Cross-channel mismatch (companionVault manifest handed to standard client)
        val crossChannel = buildManifestJson(
            channel = "companionVault",
            apkUrl = "https://dl.example.com/qiyi/vault/app.apk",
            sha256 = validSha,
            sizeBytes = 9
        )
        assertTrue(
            UpdateValidator.parseAndValidateManifest(crossChannel, "standard").isFailure
        )
        assertTrue(
            UpdateValidator.parseAndValidateManifest(crossChannel, "companionVault").isSuccess
        )
        // Missing / invalid SHA-256
        val badSha = buildManifestJson(
            channel = "standard",
            apkUrl = "https://dl.example.com/qiyi/standard/app.apk",
            sha256 = "not-a-valid-sha",
            sizeBytes = 9
        )
        assertTrue(
            UpdateValidator.parseAndValidateManifest(badSha, "standard").isFailure
        )
        // Public HTTP apkUrl inside manifest rejected even when allowCleartextLocal=true
        val cleartextApk = buildManifestJson(
            channel = "standard",
            apkUrl = "http://evil.example.com/app.apk",
            sha256 = validSha,
            sizeBytes = 9
        )
        assertTrue(
            UpdateValidator.parseAndValidateManifest(cleartextApk, "standard", allowCleartextLocal = true).isFailure
        )
    }

    // --- 2. Availability, Ignore, Force Threshold & Rollout Policy ---

    @Test
    fun `evaluateAvailability handles upToDate, ignore, force threshold, and rollout buckets`() {
        val validSha = sha256Hex("x".toByteArray())
        val manifest = UpdateManifest(
            schemaVersion = 1,
            channel = "standard",
            latestVersionCode = 30L,
            latestVersionName = "1.11.0",
            minSupportedVersionCode = 28L,
            forceUpdate = false,
            apkUrl = "https://dl.example.com/app.apk",
            sha256 = validSha,
            sizeBytes = 1L,
            rolloutPercent = 20
        )

        // Same or higher current version -> UpToDate
        assertTrue(
            UpdateValidator.evaluateAvailability(manifest, currentVersionCode = 30L, ignoredVersionCode = 0L, rolloutBucket = 5, manual = true)
                is UpdateDecision.UpToDate
        )

        // Auto check outside rollout bucket (bucket 50 >= 20%) -> NotRolledOut
        assertTrue(
            UpdateValidator.evaluateAvailability(manifest, currentVersionCode = 28L, ignoredVersionCode = 0L, rolloutBucket = 50, manual = false)
                is UpdateDecision.NotRolledOut
        )

        // Manual check bypasses rollout bucket -> Available (non-forced)
        val manualDecision = UpdateValidator.evaluateAvailability(manifest, currentVersionCode = 28L, ignoredVersionCode = 30L, rolloutBucket = 50, manual = true)
        assertTrue(manualDecision is UpdateDecision.UpdateAvailable && !manualDecision.forced)

        // Auto check with ignored version -> Ignored
        assertTrue(
            UpdateValidator.evaluateAvailability(manifest, currentVersionCode = 28L, ignoredVersionCode = 30L, rolloutBucket = 5, manual = false)
                is UpdateDecision.Ignored
        )

        // Below minSupportedVersionCode (27 < 28) -> Forced even if ignored and outside rollout!
        val forcedDecision = UpdateValidator.evaluateAvailability(manifest, currentVersionCode = 27L, ignoredVersionCode = 30L, rolloutBucket = 99, manual = false)
        assertTrue(forcedDecision is UpdateDecision.UpdateAvailable && forcedDecision.forced)
    }

    // --- 3. End-to-End Fetch, Token Origin Isolation, Resume, Fallback & Tamper Protection ---

    @Test
    fun `engine fetches manifest with token, downloads APK, verifies SHA-256, and reuses cache`() = runTest {
        val payload = ByteArray(64 * 1024) { (it % 251).toByte() }
        val payloadSha = sha256Hex(payload)
        val apkUrl = server.loopbackUrl("/qiyi/vault/qiyi-vault-vc29.apk")
        val manifestUrl = server.loopbackUrl("/qiyi/vault/latest.json")
        val manifestJson = buildManifestJson(
            channel = "companionVault",
            versionCode = 29L,
            versionName = "1.10.0-vault",
            apkUrl = apkUrl,
            sha256 = payloadSha,
            sizeBytes = payload.size.toLong()
        )

        val apkHitCount = AtomicInteger(0)
        val capturedTokens = mutableListOf<String?>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                capturedTokens.add(request.getHeader(UpdateValidator.HEADER_UPDATE_TOKEN))
                return when (request.path) {
                    "/qiyi/vault/latest.json" -> MockResponse().setResponseCode(200).setBody(manifestJson)
                    "/qiyi/vault/qiyi-vault-vc29.apk" -> {
                        apkHitCount.incrementAndGet()
                        MockResponse().setResponseCode(200).setBody(Buffer().write(payload))
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val engine = UpdateEngine(
            httpClient = OkHttpClient(),
            updatesDir = tempDir,
            channel = "companionVault",
            currentVersionCode = 28L,
            apkVerifier = object : ApkPackageVerifier {
                override fun verify(apkFile: File, manifest: UpdateManifest, currentVersionCode: Long) = Result.success(Unit)
            }
        )

        val fetched = engine.fetchManifest(manifestUrl, accessToken = "secret-vault-token", allowCleartextLocal = true)
        assertTrue(fetched.isSuccess)
        val (originUrl, manifest) = fetched.getOrThrow()

        var lastProgress = 0L
        val firstDownload = engine.downloadAndVerifyApk(
            manifestOriginUrl = originUrl,
            manifest = manifest,
            accessToken = "secret-vault-token",
            allowCleartextLocal = true,
            onProgress = { d, _ -> lastProgress = d },
            onVerifying = {}
        )
        assertTrue(firstDownload.isSuccess)
        assertEquals(payload.size.toLong(), lastProgress)
        assertEquals(1, apkHitCount.get())
        assertTrue(capturedTokens.all { it == "secret-vault-token" })

        // Second download reuses verified cached APK without hitting network
        val secondDownload = engine.downloadAndVerifyApk(
            manifestOriginUrl = originUrl,
            manifest = manifest,
            accessToken = "secret-vault-token",
            allowCleartextLocal = true,
            onProgress = { _, _ -> },
            onVerifying = {}
        )
        assertTrue(secondDownload.isSuccess)
        assertEquals(1, apkHitCount.get())
    }

    @Test
    fun `engine supports HTTP 206 Range resume after mid-stream truncation`() = runTest {
        val payload = ByteArray(80 * 1024) { ((it * 7) % 256).toByte() }
        val payloadSha = sha256Hex(payload)
        val cutAt = 32 * 1024
        val apkUrl = server.loopbackUrl("/qiyi/standard/app.apk")
        val manifestOrigin = server.loopbackUrl("/qiyi/standard/latest.json").toHttpUrl()
        val manifest = UpdateValidator.parseAndValidateManifest(
            buildManifestJson(
                channel = "standard",
                versionCode = 29L,
                apkUrl = apkUrl,
                sha256 = payloadSha,
                sizeBytes = payload.size.toLong()
            ),
            expectedChannel = "standard",
            allowCleartextLocal = true
        ).getOrThrow()

        val attemptCounter = AtomicInteger(0)
        var sawRangeHeader: String? = null
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val n = attemptCounter.incrementAndGet()
                return if (n == 1) {
                    // Simulate mid-stream truncation: return only first 32KB
                    MockResponse()
                        .setResponseCode(200)
                        .setBody(Buffer().write(payload, 0, cutAt))
                } else {
                    sawRangeHeader = request.getHeader("Range")
                    val start = sawRangeHeader?.removePrefix("bytes=")?.substringBefore("-")?.toIntOrNull() ?: 0
                    MockResponse()
                        .setResponseCode(206)
                        .addHeader("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
                        .setBody(Buffer().write(payload, start, payload.size - start))
                }
            }
        }

        val engine = UpdateEngine(
            httpClient = OkHttpClient(),
            updatesDir = tempDir,
            channel = "standard",
            currentVersionCode = 28L,
            apkVerifier = object : ApkPackageVerifier {
                override fun verify(apkFile: File, manifest: UpdateManifest, currentVersionCode: Long) = Result.success(Unit)
            }
        )

        val firstTry = engine.downloadAndVerifyApk(
            manifestOriginUrl = manifestOrigin,
            manifest = manifest,
            accessToken = "",
            allowCleartextLocal = true,
            onProgress = { _, _ -> },
            onVerifying = {}
        )
        assertTrue(firstTry.isFailure)

        val secondTry = engine.downloadAndVerifyApk(
            manifestOriginUrl = manifestOrigin,
            manifest = manifest,
            accessToken = "",
            allowCleartextLocal = true,
            onProgress = { _, _ -> },
            onVerifying = {}
        )
        assertTrue(secondTry.isSuccess)
        assertEquals("bytes=$cutAt-", sawRangeHeader)
        assertEquals(payloadSha, UpdateValidator.computeSha256Hex(secondTry.getOrThrow()))
    }

    @Test
    fun `engine fails over to backupUrl and strips update token on cross-origin download`() = runTest {
        val mirrorServer = MockWebServer()
        mirrorServer.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val payload = "valid-mirror-apk-payload".toByteArray()
            val payloadSha = sha256Hex(payload)
            val primaryUrl = server.loopbackUrl("/qiyi/vault/primary.apk")
            val mirrorUrl = mirrorServer.loopbackUrl("/mirror/app.apk")
            val manifestOrigin = server.loopbackUrl("/qiyi/vault/latest.json").toHttpUrl()

            var mirrorTokenHeader: String? = "NOT_HIT"
            server.enqueue(MockResponse().setResponseCode(503))
            mirrorServer.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    mirrorTokenHeader = request.getHeader(UpdateValidator.HEADER_UPDATE_TOKEN)
                    return MockResponse().setResponseCode(200).setBody(Buffer().write(payload))
                }
            }

            val manifest = UpdateValidator.parseAndValidateManifest(
                buildManifestJson(
                    channel = "companionVault",
                    versionCode = 29L,
                    apkUrl = primaryUrl,
                    backupUrls = listOf(mirrorUrl),
                    sha256 = payloadSha,
                    sizeBytes = payload.size.toLong()
                ),
                expectedChannel = "companionVault",
                allowCleartextLocal = true
            ).getOrThrow()

            val engine = UpdateEngine(
                httpClient = OkHttpClient(),
                updatesDir = tempDir,
                channel = "companionVault",
                currentVersionCode = 28L,
                apkVerifier = object : ApkPackageVerifier {
                    override fun verify(apkFile: File, manifest: UpdateManifest, currentVersionCode: Long) = Result.success(Unit)
                }
            )

            val res = engine.downloadAndVerifyApk(
                manifestOriginUrl = manifestOrigin,
                manifest = manifest,
                accessToken = "super-secret-vault-token",
                allowCleartextLocal = true,
                onProgress = { _, _ -> },
                onVerifying = {}
            )
            assertTrue(res.isSuccess)
            // Crucial security assertion: token must NEVER be sent to cross-origin mirror!
            assertNull(mirrorTokenHeader)
        } finally {
            mirrorServer.shutdown()
        }
    }

    @Test
    fun `engine deletes tampered APK on SHA-256 mismatch and rejects signature mismatch`() = runTest {
        val realPayload = "authentic-apk-bytes".toByteArray()
        val tamperedPayload = "tampered!-apk-bytes".toByteArray()
        val expectedSha = sha256Hex(realPayload)
        val apkUrl = server.loopbackUrl("/app.apk")
        val manifestOrigin = server.loopbackUrl("/latest.json").toHttpUrl()

        val manifest = UpdateValidator.parseAndValidateManifest(
            buildManifestJson(
                channel = "standard",
                versionCode = 29L,
                apkUrl = apkUrl,
                sha256 = expectedSha,
                sizeBytes = realPayload.size.toLong()
            ),
            expectedChannel = "standard",
            allowCleartextLocal = true
        ).getOrThrow()

        // 1) SHA-256 tamper detection
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(tamperedPayload)))
        val engine = UpdateEngine(
            httpClient = OkHttpClient(),
            updatesDir = tempDir,
            channel = "standard",
            currentVersionCode = 28L,
            apkVerifier = object : ApkPackageVerifier {
                override fun verify(apkFile: File, manifest: UpdateManifest, currentVersionCode: Long) = Result.success(Unit)
            }
        )
        val tamperRes = engine.downloadAndVerifyApk(
            manifestOriginUrl = manifestOrigin,
            manifest = manifest,
            accessToken = "",
            allowCleartextLocal = true,
            onProgress = { _, _ -> },
            onVerifying = {}
        )
        assertTrue(tamperRes.isFailure)
        assertTrue(tamperRes.exceptionOrNull()?.message.orEmpty().contains("SHA-256"))
        assertFalse(engine.finalApkFile(29L).exists())
        assertTrue(tempDir.listFiles().orEmpty().isEmpty())

        // 2) Signature mismatch detection
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(realPayload)))
        val sigRejectEngine = UpdateEngine(
            httpClient = OkHttpClient(),
            updatesDir = tempDir,
            channel = "standard",
            currentVersionCode = 28L,
            apkVerifier = object : ApkPackageVerifier {
                override fun verify(apkFile: File, manifest: UpdateManifest, currentVersionCode: Long) =
                    Result.failure<Unit>(IllegalStateException("安装包签名证书与当前版本不一致"))
            }
        )
        val sigRes = sigRejectEngine.downloadAndVerifyApk(
            manifestOriginUrl = manifestOrigin,
            manifest = manifest,
            accessToken = "",
            allowCleartextLocal = true,
            onProgress = { _, _ -> },
            onVerifying = {}
        )
        assertTrue(sigRes.isFailure)
        assertTrue(sigRes.exceptionOrNull()?.message.orEmpty().contains("签名证书"))
        assertFalse(sigRejectEngine.finalApkFile(29L).exists())
    }

    @Test
    fun `engine propagates coroutine cancellation cleanly and cleans obsolete cached APKs`() {
        val staleOld = File(tempDir, "standard-vc27.apk").apply { writeText("old") }
        val staleCurrent = File(tempDir, "standard-vc28.apk.part").apply { writeText("cur") }
        val keepNewer = File(tempDir, "standard-vc29.apk").apply { writeText("new") }

        val engine = UpdateEngine(
            httpClient = OkHttpClient(),
            updatesDir = tempDir,
            channel = "standard",
            currentVersionCode = 28L,
            apkVerifier = object : ApkPackageVerifier {
                override fun verify(apkFile: File, manifest: UpdateManifest, currentVersionCode: Long) = Result.success(Unit)
            }
        )
        engine.cleanupObsoleteApks()
        assertFalse(staleOld.exists())
        assertFalse(staleCurrent.exists())
        assertTrue(keepNewer.exists())

        // Verify cancellation aborts stalled network download promptly
        val payload = ByteArray(1024 * 64) { 1 }
        val manifest = UpdateValidator.parseAndValidateManifest(
            buildManifestJson(
                channel = "standard",
                versionCode = 30L,
                apkUrl = server.loopbackUrl("/slow.apk"),
                sha256 = sha256Hex(payload),
                sizeBytes = payload.size.toLong()
            ),
            expectedChannel = "standard",
            allowCleartextLocal = true
        ).getOrThrow()

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .throttleBody(1024, 1, TimeUnit.SECONDS)
                .setBody(Buffer().write(payload))
        )

        var caughtCancellation = false
        runBlocking {
            val job = launch {
                try {
                    engine.downloadAndVerifyApk(
                        manifestOriginUrl = server.loopbackUrl("/latest.json").toHttpUrl(),
                        manifest = manifest,
                        accessToken = "",
                        allowCleartextLocal = true,
                        onProgress = { _, _ -> },
                        onVerifying = {}
                    )
                } catch (_: CancellationException) {
                    caughtCancellation = true
                    throw CancellationException("cancelled")
                }
            }
            kotlinx.coroutines.delay(150L)
            job.cancel()
            job.join()
        }
        assertTrue(caughtCancellation)
        assertFalse(engine.finalApkFile(30L).exists())
    }
}

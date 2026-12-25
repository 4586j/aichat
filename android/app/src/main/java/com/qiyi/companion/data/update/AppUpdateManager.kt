package com.qiyi.companion.data.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.qiyi.companion.BuildConfig
import com.qiyi.companion.MainActivity
import com.qiyi.companion.R
import com.qiyi.companion.data.network.QiYiHttp
import com.qiyi.companion.data.prefs.SecurePreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class UpdateSourceConfig(
    val manifestUrl: String,
    val accessToken: String,
    val isCustomUrl: Boolean
)

/**
 * Pure HTTP + File downloader & validator used by [AppUpdateManager].
 * Kept Android-framework-free so JVM unit/chaos/security tests execute directly against MockWebServer.
 */
class UpdateEngine(
    private val httpClient: OkHttpClient,
    private val updatesDir: File,
    private val channel: String,
    private val currentVersionCode: Long,
    private val apkVerifier: ApkPackageVerifier
) {
    suspend fun fetchManifest(
        manifestUrl: String,
        accessToken: String,
        allowCleartextLocal: Boolean
    ): Result<Pair<HttpUrl, UpdateManifest>> = withContext(Dispatchers.IO) {
        val parsedUrl = UpdateValidator.validateUrl(manifestUrl, allowCleartextLocal)
            .getOrElse { return@withContext Result.failure(it) }

        val client = buildScopedClient(parsedUrl, accessToken)
        val reqBuilder = Request.Builder()
            .url(parsedUrl)
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache")
            .header("Pragma", "no-cache")
        if (accessToken.isNotBlank()) {
            reqBuilder.header(UpdateValidator.HEADER_UPDATE_TOKEN, accessToken.trim())
        }

        val call = client.newCall(reqBuilder.build())
        val job = currentCoroutineContext()[Job]
        val cancelHandle = job?.invokeOnCompletion { if (it != null) call.cancel() }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IOException(UpdateValidator.sanitizeErrorBodyMessage(response.code, parsedUrl.host))
                    )
                }
                val body = response.body
                    ?: return@withContext Result.failure(IOException("更新源返回空响应。"))
                val raw = readLimitedUtf8(body.byteStream(), UpdateValidator.MAX_MANIFEST_BYTES)
                    ?: return@withContext Result.failure(IOException("更新清单体积超出安全限制。"))
                val manifest = UpdateValidator.parseAndValidateManifest(
                    rawBody = raw,
                    expectedChannel = channel,
                    allowCleartextLocal = allowCleartextLocal
                ).getOrElse { return@withContext Result.failure(it) }
                Result.success(parsedUrl to manifest)
            }
        } catch (ce: CancellationException) {
            call.cancel()
            throw ce
        } catch (t: Throwable) {
            Result.failure(IOException("检查更新失败：${t.message ?: "网络连接异常"}", t))
        } finally {
            cancelHandle?.dispose()
        }
    }

    suspend fun downloadAndVerifyApk(
        manifestOriginUrl: HttpUrl,
        manifest: UpdateManifest,
        accessToken: String,
        allowCleartextLocal: Boolean,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
        onVerifying: () -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        updatesDir.mkdirs()
        val finalFile = finalApkFile(manifest.latestVersionCode)

        // Reuse already-downloaded verified APK immediately if intact
        if (finalFile.isFile && finalFile.length() == manifest.sizeBytes) {
            onVerifying()
            val cachedOk = UpdateValidator.verifyDownloadedFileIntegrity(
                finalFile,
                manifest.sha256,
                manifest.sizeBytes
            ).isSuccess && apkVerifier.verify(finalFile, manifest, currentVersionCode).isSuccess
            if (cachedOk) {
                return@withContext Result.success(finalFile)
            }
            finalFile.delete()
        }

        // Verify disk headroom before writing (2x APK + 16MB for Android dex/odex unpack)
        val requiredSpace = maxOf(manifest.sizeBytes * 2L + 16L * 1024L * 1024L, 32L * 1024L * 1024L)
        if (updatesDir.usableSpace in 1L until requiredSpace) {
            return@withContext Result.failure(
                IOException(
                    "设备剩余存储空间不足，至少需要 ${UpdateValidator.formatByteSize(requiredSpace)} 才能下载并安装更新。"
                )
            )
        }

        val partFile = File(updatesDir, "${safeChannelPrefix()}-vc${manifest.latestVersionCode}.apk.part")
        val candidates = manifest.candidateDownloadUrls()
        if (candidates.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("更新清单中缺少可用下载地址。"))
        }

        var lastError: Throwable? = null
        val client = buildScopedClient(manifestOriginUrl, accessToken)

        for (candidateRaw in candidates) {
            currentCoroutineContext().ensureActive()
            val candidateResult = UpdateValidator.validateUrl(candidateRaw, allowCleartextLocal)
            if (candidateResult.isFailure) {
                lastError = candidateResult.exceptionOrNull()
                continue
            }
            val candidateUrl = candidateResult.getOrThrow()

            val downloadResult = downloadSingleUrl(
                client = client,
                downloadUrl = candidateUrl,
                manifestOriginUrl = manifestOriginUrl,
                accessToken = accessToken,
                partFile = partFile,
                expectedSizeBytes = manifest.sizeBytes,
                onProgress = onProgress
            )
            if (downloadResult.isFailure) {
                lastError = downloadResult.exceptionOrNull()
                continue
            }

            onVerifying()
            val integrityResult = UpdateValidator.verifyDownloadedFileIntegrity(
                file = partFile,
                expectedSha256 = manifest.sha256,
                expectedSizeBytes = manifest.sizeBytes
            )
            if (integrityResult.isFailure) {
                partFile.delete()
                lastError = integrityResult.exceptionOrNull()
                continue
            }

            val packageResult = apkVerifier.verify(partFile, manifest, currentVersionCode)
            if (packageResult.isFailure) {
                partFile.delete()
                // Package/signature mismatch is authoritative; stop trying mirrors
                return@withContext Result.failure(packageResult.exceptionOrNull()!!)
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                runCatching {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }.onFailure {
                    partFile.delete()
                    return@withContext Result.failure(IOException("保存更新包失败：${it.message}", it))
                }
            }
            return@withContext Result.success(finalFile)
        }

        Result.failure(lastError ?: IOException("所有更新线路均下载失败，请稍后重试。"))
    }

    fun cleanupObsoleteApks() {
        if (!updatesDir.isDirectory) return
        val files = updatesDir.listFiles().orEmpty()
        val versionRegex = Regex("""-vc(\d+)\.apk(\.part)?$""")
        for (file in files) {
            if (!file.isFile) continue
            val match = versionRegex.find(file.name)
            val vc = match?.groupValues?.getOrNull(1)?.toLongOrNull()
            if (vc == null || vc <= currentVersionCode) {
                runCatching { file.delete() }
            }
        }
    }

    fun finalApkFile(versionCode: Long): File =
        File(updatesDir, "${safeChannelPrefix()}-vc$versionCode.apk")

    private fun safeChannelPrefix(): String =
        channel.lowercase().replace(Regex("[^a-z0-9_-]"), "_").ifBlank { "app" }

    private fun buildScopedClient(manifestOriginUrl: HttpUrl, accessToken: String): OkHttpClient {
        val cleanToken = accessToken.trim()
        return httpClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .addNetworkInterceptor { chain ->
                val req = chain.request()
                // Never forward private update access token across origins (e.g., on cross-host redirects)
                val outReq = if (cleanToken.isNotEmpty() && !UpdateValidator.isSameOrigin(req.url, manifestOriginUrl)) {
                    req.newBuilder().removeHeader(UpdateValidator.HEADER_UPDATE_TOKEN).build()
                } else {
                    req
                }
                chain.proceed(outReq)
            }
            .build()
    }

    private suspend fun downloadSingleUrl(
        client: OkHttpClient,
        downloadUrl: HttpUrl,
        manifestOriginUrl: HttpUrl,
        accessToken: String,
        partFile: File,
        expectedSizeBytes: Long,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<Unit> {
        var attemptFromZero = false
        for (attempt in 0..1) {
            currentCoroutineContext().ensureActive()
            if (attemptFromZero && partFile.exists()) {
                partFile.delete()
            }
            val existingBytes = if (partFile.isFile) partFile.length() else 0L
            if (existingBytes > expectedSizeBytes) {
                partFile.delete()
            } else if (existingBytes == expectedSizeBytes && expectedSizeBytes > 0L) {
                onProgress(expectedSizeBytes, expectedSizeBytes)
                return Result.success(Unit)
            }

            val resumeFrom = if (partFile.isFile) partFile.length() else 0L
            val reqBuilder = Request.Builder()
                .url(downloadUrl)
                .header("Accept", "application/vnd.android.package-archive, application/octet-stream, */*")
            if (resumeFrom > 0L) {
                reqBuilder.header("Range", "bytes=$resumeFrom-")
            }
            if (accessToken.isNotBlank() && UpdateValidator.isSameOrigin(downloadUrl, manifestOriginUrl)) {
                reqBuilder.header(UpdateValidator.HEADER_UPDATE_TOKEN, accessToken.trim())
            }

            val call = client.newCall(reqBuilder.build())
            val job = currentCoroutineContext()[Job]
            val cancelHandle = job?.invokeOnCompletion { if (it != null) call.cancel() }
            var retryFromZero = false
            try {
                call.execute().use { response ->
                    if (response.code == 416 && resumeFrom > 0L && attempt == 0) {
                        retryFromZero = true
                        return@use
                    }
                    if (!response.isSuccessful) {
                        return Result.failure(
                            IOException(UpdateValidator.sanitizeErrorBodyMessage(response.code, downloadUrl.host))
                        )
                    }
                    val body = response.body
                        ?: return Result.failure(IOException("下载响应体为空。"))

                    val isPartial = response.code == 206 && resumeFrom > 0L
                    var written = if (isPartial) resumeFrom else 0L
                    val total = if (expectedSizeBytes > 0L) {
                        expectedSizeBytes
                    } else {
                        val contentLen = body.contentLength()
                        if (contentLen > 0L) written + contentLen else -1L
                    }

                    onProgress(written, total)
                    val buffer = ByteArray(16 * 1024)
                    var lastEmitAt = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(partFile, isPartial).use { output ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buffer)
                                if (n <= 0) break
                                written += n
                                if (written > UpdateValidator.MAX_APK_BYTES ||
                                    (expectedSizeBytes > 0L && written > expectedSizeBytes)
                                ) {
                                    throw IOException("下载文件体积超过清单声明大小，已中止下载。")
                                }
                                output.write(buffer, 0, n)
                                val now = System.currentTimeMillis()
                                if (now - lastEmitAt >= 120L || written == total) {
                                    lastEmitAt = now
                                    onProgress(written, total)
                                }
                            }
                            output.flush()
                        }
                    }

                    if (expectedSizeBytes > 0L && written != expectedSizeBytes) {
                        return Result.failure(
                            IOException(
                                "下载意外中断（已下载 ${UpdateValidator.formatByteSize(written)} / ${UpdateValidator.formatByteSize(expectedSizeBytes)}），点击重试可断点续传。"
                            )
                        )
                    }
                    onProgress(written, total)
                    return Result.success(Unit)
                }
            } catch (ce: CancellationException) {
                call.cancel()
                throw ce
            } catch (t: Throwable) {
                return Result.failure(IOException("下载失败：${t.message ?: "网络连接中断"}", t))
            } finally {
                cancelHandle?.dispose()
            }
            if (retryFromZero) {
                attemptFromZero = true
                continue
            }
        }
        return Result.failure(IOException("下载失败，请重试。"))
    }

    private fun readLimitedUtf8(stream: java.io.InputStream, limitBytes: Long): String? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        var total = 0L
        stream.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > limitBytes) return null
                out.write(buf, 0, n)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }
}

class AndroidApkPackageVerifier(private val context: Context) : ApkPackageVerifier {
    override fun verify(
        apkFile: File,
        manifest: UpdateManifest,
        currentVersionCode: Long
    ): Result<Unit> {
        val pm = context.packageManager
        val archiveInfo = loadArchivePackageInfo(pm, apkFile.absolutePath)
            ?: return Result.failure(IllegalStateException("无法解析下载的 APK 安装包，文件可能已损坏。"))

        if (archiveInfo.packageName != context.packageName) {
            return Result.failure(
                IllegalStateException(
                    "安装包标识不匹配（当前为 ${context.packageName}，安装包为 ${archiveInfo.packageName}），已阻止安装。"
                )
            )
        }

        val apkVersionCode = PackageInfoCompat.getLongVersionCode(archiveInfo)
        if (apkVersionCode <= currentVersionCode) {
            return Result.failure(
                IllegalStateException("下载的安装包版本（$apkVersionCode）不高于当前版本（$currentVersionCode），已阻止降级。")
            )
        }
        if (apkVersionCode != manifest.latestVersionCode) {
            return Result.failure(
                IllegalStateException(
                    "安装包内部版本号（$apkVersionCode）与更新清单声明（${manifest.latestVersionCode}）不一致，已阻止安装。"
                )
            )
        }

        val installedInfo = loadInstalledPackageInfo(pm, context.packageName)
        val installedDigests = installedInfo?.let(::extractSigningCertSha256Set).orEmpty()
        val archiveDigests = extractSigningCertSha256Set(archiveInfo)
        if (installedDigests.isNotEmpty() && archiveDigests.isNotEmpty()) {
            val sharesCert = installedDigests.any { it in archiveDigests }
            if (!sharesCert) {
                return Result.failure(
                    IllegalStateException(
                        "安装包签名证书与当前版本不一致，无法直接覆盖升级。若当前为早期测试签名包，请先在「设置 → 备份与恢复」导出数据，卸载旧版后再安装正式签名版。"
                    )
                )
            }
        }
        return Result.success(Unit)
    }

    @Suppress("DEPRECATION")
    private fun loadArchivePackageInfo(pm: PackageManager, apkPath: String): PackageInfo? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(
                apkPath,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNATURES)
        }

    @Suppress("DEPRECATION")
    private fun loadInstalledPackageInfo(pm: PackageManager, pkg: String): PackageInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(
                pkg,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
        }
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun extractSigningCertSha256Set(info: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo
            if (signingInfo != null) {
                if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners.orEmpty()
                } else {
                    signingInfo.signingCertificateHistory.orEmpty()
                }
            } else {
                emptyArray()
            }
        } else {
            info.signatures.orEmpty()
        }
        val md = MessageDigest.getInstance("SHA-256")
        return sigs.map { sig ->
            md.reset()
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }
}

class AppUpdateManager(
    context: Context,
    private val prefs: SecurePreferences
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val updatesDir = File(appContext.cacheDir, "apk_updates")

    val currentVersionCode: Long = BuildConfig.VERSION_CODE.toLong()
    val currentVersionName: String = BuildConfig.VERSION_NAME
    val updateChannel: String = BuildConfig.UPDATE_CHANNEL
    val defaultManifestUrl: String = BuildConfig.DEFAULT_UPDATE_MANIFEST_URL

    private val engine = UpdateEngine(
        httpClient = QiYiHttp.sharedClient,
        updatesDir = updatesDir,
        channel = updateChannel,
        currentVersionCode = currentVersionCode,
        apkVerifier = AndroidApkPackageVerifier(appContext)
    )

    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    @Volatile
    private var lastManifestOriginUrl: HttpUrl? = null

    @Volatile
    private var activeCheckJob: Job? = null

    @Volatile
    private var activeDownloadJob: Job? = null

    @Volatile
    private var lastNotificationUpdateAt: Long = 0L

    fun cleanupObsoleteApksAsync() {
        scope.launch {
            engine.cleanupObsoleteApks()
        }
    }

    fun resolveSourceConfig(): UpdateSourceConfig {
        val customUrl = prefs.settings.value.customUpdateManifestUrl.trim()
        val effectiveUrl = if (customUrl.isNotEmpty()) customUrl else defaultManifestUrl.trim()
        val savedToken = prefs.getUpdateAccessToken().trim()
        val effectiveToken = if (savedToken.isNotEmpty()) savedToken else BuildConfig.DEFAULT_UPDATE_TOKEN.trim()
        return UpdateSourceConfig(
            manifestUrl = effectiveUrl,
            accessToken = effectiveToken,
            isCustomUrl = customUrl.isNotEmpty()
        )
    }

    fun isUpdateSourceConfigured(): Boolean = resolveSourceConfig().manifestUrl.isNotBlank()

    fun updateSettings(
        autoCheckUpdates: Boolean? = null,
        customManifestUrl: String? = null,
        newAccessToken: String? = null,
        clearAccessToken: Boolean = false
    ) {
        prefs.setUpdateSettings(
            autoCheckUpdates = autoCheckUpdates,
            customManifestUrl = customManifestUrl,
            newAccessToken = newAccessToken,
            clearAccessToken = clearAccessToken
        )
    }

    fun hasBuiltInUpdateToken(): Boolean = BuildConfig.DEFAULT_UPDATE_TOKEN.isNotBlank()

    fun checkForUpdate(manual: Boolean) {
        val current = _state.value
        if (current is AppUpdateState.Downloading || current is AppUpdateState.Verifying) {
            if (manual) {
                bringToForeground()
            }
            return
        }
        if (current is AppUpdateState.ReadyToInstall) {
            if (manual) {
                bringToForeground()
            }
            return
        }

        val source = resolveSourceConfig()
        if (source.manifestUrl.isBlank()) {
            if (manual) {
                _state.value = AppUpdateState.Error(
                    message = "尚未配置更新源地址，请在「设置 → 版本与更新 → 高级更新源」填入更新清单 URL。",
                    manual = true
                )
            }
            return
        }

        val settings = prefs.settings.value
        if (!manual) {
            if (!settings.autoCheckUpdates) return
            val elapsed = System.currentTimeMillis() - settings.lastUpdateCheckAt
            if (settings.lastUpdateCheckAt > 0L && elapsed in 0 until UpdateValidator.AUTO_CHECK_INTERVAL_MS) {
                return
            }
        }

        activeCheckJob?.cancel()
        activeCheckJob = scope.launch {
            _state.value = AppUpdateState.Checking(manual = manual)
            val result = engine.fetchManifest(
                manifestUrl = source.manifestUrl,
                accessToken = source.accessToken,
                allowCleartextLocal = source.isCustomUrl || BuildConfig.DEBUG
            )
            result.onSuccess { (originUrl, manifest) ->
                lastManifestOriginUrl = originUrl
                prefs.setLastUpdateCheckAt(System.currentTimeMillis())
                val decision = UpdateValidator.evaluateAvailability(
                    manifest = manifest,
                    currentVersionCode = currentVersionCode,
                    ignoredVersionCode = prefs.settings.value.ignoredUpdateVersionCode,
                    rolloutBucket = prefs.getOrCreateUpdateRolloutBucket(),
                    manual = manual
                )
                _state.value = when (decision) {
                    is UpdateDecision.UpToDate -> {
                        if (manual) {
                            AppUpdateState.UpToDate(currentVersionName, currentVersionCode, manual = true)
                        } else {
                            AppUpdateState.Idle
                        }
                    }
                    is UpdateDecision.Ignored, is UpdateDecision.NotRolledOut -> AppUpdateState.Idle
                    is UpdateDecision.UpdateAvailable -> {
                        val cachedApk = engine.finalApkFile(decision.manifest.latestVersionCode)
                        if (cachedApk.isFile &&
                            cachedApk.length() == decision.manifest.sizeBytes &&
                            UpdateValidator.verifyDownloadedFileIntegrity(
                                cachedApk,
                                decision.manifest.sha256,
                                decision.manifest.sizeBytes
                            ).isSuccess
                        ) {
                            AppUpdateState.ReadyToInstall(
                                manifest = decision.manifest,
                                forced = decision.forced,
                                apkFile = cachedApk,
                                inBackground = false
                            )
                        } else {
                            AppUpdateState.Available(
                                manifest = decision.manifest,
                                forced = decision.forced,
                                manual = manual
                            )
                        }
                    }
                }
            }.onFailure { err ->
                _state.value = if (manual) {
                    AppUpdateState.Error(
                        message = err.message ?: "检查更新失败，请稍后重试。",
                        manual = true
                    )
                } else {
                    AppUpdateState.Idle
                }
            }
        }
    }

    fun startDownload(background: Boolean = false) {
        val current = _state.value
        val (manifest, forced) = when (current) {
            is AppUpdateState.Available -> current.manifest to current.forced
            is AppUpdateState.Error -> {
                val m = current.manifest ?: return
                m to current.forced
            }
            is AppUpdateState.ReadyToInstall -> {
                _state.value = current.copy(inBackground = background)
                return
            }
            is AppUpdateState.Downloading -> {
                _state.value = current.copy(inBackground = background)
                return
            }
            else -> return
        }

        val source = resolveSourceConfig()
        val originUrl = lastManifestOriginUrl
            ?: UpdateValidator.validateUrl(source.manifestUrl, source.isCustomUrl || BuildConfig.DEBUG).getOrNull()
            ?: return

        activeDownloadJob?.cancel()
        ensureNotificationChannel()
        _state.value = AppUpdateState.Downloading(
            manifest = manifest,
            forced = forced,
            downloadedBytes = 0L,
            totalBytes = manifest.sizeBytes,
            progress = 0f,
            inBackground = background
        )
        postProgressNotification(manifest.latestVersionName, 0, indeterminate = false)

        activeDownloadJob = scope.launch {
            try {
                val result = engine.downloadAndVerifyApk(
                    manifestOriginUrl = originUrl,
                    manifest = manifest,
                    accessToken = source.accessToken,
                    allowCleartextLocal = source.isCustomUrl || BuildConfig.DEBUG,
                    onProgress = { downloaded, total ->
                        val currentBg = (_state.value as? AppUpdateState.Downloading)?.inBackground ?: background
                        val progress = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                        _state.value = AppUpdateState.Downloading(
                            manifest = manifest,
                            forced = forced,
                            downloadedBytes = downloaded,
                            totalBytes = total,
                            progress = progress,
                            inBackground = currentBg
                        )
                        val now = System.currentTimeMillis()
                        if (now - lastNotificationUpdateAt >= 450L || (progress != null && progress >= 1f)) {
                            lastNotificationUpdateAt = now
                            val pct = ((progress ?: 0f) * 100f).toInt().coerceIn(0, 100)
                            postProgressNotification(manifest.latestVersionName, pct, indeterminate = progress == null)
                        }
                    },
                    onVerifying = {
                        val currentBg = (_state.value as? AppUpdateState.Downloading)?.inBackground ?: background
                        _state.value = AppUpdateState.Verifying(
                            manifest = manifest,
                            forced = forced,
                            inBackground = currentBg
                        )
                        postProgressNotification(manifest.latestVersionName, 100, indeterminate = true, verifying = true)
                    }
                )
                result.onSuccess { apkFile ->
                    val currentBg = when (val s = _state.value) {
                        is AppUpdateState.Downloading -> s.inBackground
                        is AppUpdateState.Verifying -> s.inBackground
                        else -> background
                    }
                    _state.value = AppUpdateState.ReadyToInstall(
                        manifest = manifest,
                        forced = forced,
                        apkFile = apkFile,
                        inBackground = currentBg
                    )
                    postReadyNotification(manifest.latestVersionName)
                }.onFailure { err ->
                    cancelNotification()
                    _state.value = AppUpdateState.Error(
                        message = err.message ?: "下载更新失败，请重试。",
                        manifest = manifest,
                        forced = forced,
                        manual = true
                    )
                }
            } catch (_: CancellationException) {
                cancelNotification()
                val cur = _state.value
                if (cur is AppUpdateState.Downloading || cur is AppUpdateState.Verifying) {
                    _state.value = AppUpdateState.Available(manifest = manifest, forced = forced, manual = true)
                }
            }
        }
    }

    fun moveToBackground() {
        when (val s = _state.value) {
            is AppUpdateState.Downloading -> _state.value = s.copy(inBackground = true)
            is AppUpdateState.Verifying -> _state.value = s.copy(inBackground = true)
            is AppUpdateState.ReadyToInstall -> if (!s.forced) _state.value = s.copy(inBackground = true)
            else -> Unit
        }
    }

    fun bringToForeground() {
        when (val s = _state.value) {
            is AppUpdateState.Downloading -> _state.value = s.copy(inBackground = false)
            is AppUpdateState.Verifying -> _state.value = s.copy(inBackground = false)
            is AppUpdateState.ReadyToInstall -> _state.value = s.copy(inBackground = false)
            else -> Unit
        }
    }

    fun cancelDownload() {
        activeDownloadJob?.cancel()
        activeDownloadJob = null
        cancelNotification()
        when (val s = _state.value) {
            is AppUpdateState.Downloading -> _state.value = AppUpdateState.Available(s.manifest, s.forced, manual = true)
            is AppUpdateState.Verifying -> _state.value = AppUpdateState.Available(s.manifest, s.forced, manual = true)
            else -> Unit
        }
    }

    fun ignoreCurrentUpdate() {
        val manifest = when (val s = _state.value) {
            is AppUpdateState.Available -> if (s.forced) return else s.manifest
            is AppUpdateState.ReadyToInstall -> if (s.forced) return else s.manifest
            is AppUpdateState.Error -> if (s.forced) return else s.manifest
            else -> null
        }
        if (manifest != null) {
            prefs.setIgnoredUpdateVersionCode(manifest.latestVersionCode)
        }
        cancelNotification()
        _state.value = AppUpdateState.Idle
    }

    fun dismissDialog() {
        when (val s = _state.value) {
            is AppUpdateState.Available -> if (!s.forced) _state.value = AppUpdateState.Idle
            is AppUpdateState.UpToDate -> _state.value = AppUpdateState.Idle
            is AppUpdateState.Error -> if (!s.forced) _state.value = AppUpdateState.Idle
            is AppUpdateState.ReadyToInstall -> if (!s.forced) _state.value = s.copy(inBackground = true)
            is AppUpdateState.Downloading -> _state.value = s.copy(inBackground = true)
            is AppUpdateState.Verifying -> _state.value = s.copy(inBackground = true)
            else -> Unit
        }
    }

    fun canRequestPackageInstalls(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.packageManager.canRequestPackageInstalls()
        } else {
            true
        }

    fun createUnknownSourcesSettingsIntent(): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${appContext.packageName}")
        )

    fun createInstallApkIntent(apkFile: File): Intent {
        val contentUri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(NOTIFICATION_CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    NOTIFICATION_CHANNEL_ID,
                    "应用版本更新",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "下载栖忆新版本安装包时显示后台进度与安装提醒"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun postProgressNotification(
        versionName: String,
        percent: Int,
        indeterminate: Boolean,
        verifying: Boolean = false
    ) {
        if (!canPostNotifications()) return
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_UPDATE_DIALOG, true)
        }
        val pi = PendingIntent.getActivity(
            appContext,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val contentText = if (verifying) "正在校验安装包安全性…" else "已下载 $percent%"
        val notification = NotificationCompat.Builder(appContext, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("正在更新至栖忆 v$versionName")
            .setContentText(contentText)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, percent, indeterminate)
            .setContentIntent(pi)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, notification) }
    }

    private fun postReadyNotification(versionName: String) {
        if (!canPostNotifications()) return
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_UPDATE_DIALOG, true)
        }
        val pi = PendingIntent.getActivity(
            appContext,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(appContext, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("栖忆 v$versionName 已就绪")
            .setContentText("安全校验通过，轻触立即安装升级")
            .setAutoCancel(true)
            .setOngoing(false)
            .setContentIntent(pi)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, notification) }
    }

    fun cancelNotification() {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.cancel(NOTIFICATION_ID) }
    }

    companion object {
        private const val NOTIFICATION_CHANNEL_ID = "qiyi_app_update"
        private const val NOTIFICATION_ID = 43190
    }
}

package top.kiespro.stdu.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** 应用内 APK 下载与安装状态（主程序与天猫校园配套版共用）。 */
sealed interface ApkDownloadState {
    data object Idle : ApkDownloadState

    data class Downloading(
        val targetId: String,
        val label: String,
        val url: String,
        val fileName: String,
        val expectedSha256: String?,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val speedBytesPerSec: Long = 0L,
    ) : ApkDownloadState {
        val progress: Float?
            get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null
    }

    data class Verifying(
        val targetId: String,
        val label: String,
    ) : ApkDownloadState

    data class ReadyToInstall(
        val targetId: String,
        val label: String,
        val filePath: String,
        val needsUnknownSourcePermission: Boolean = false,
        val autoLaunched: Boolean = false,
    ) : ApkDownloadState

    data class Failed(
        val targetId: String,
        val label: String,
        val url: String,
        val fileName: String,
        val expectedSha256: String?,
        val message: String,
    ) : ApkDownloadState
}

/**
 * 应用内 APK 下载器与系统安装器拉起工具：
 * - 流式写入 `cacheDir/updates/`，无需外部存储权限；
 * - 校验 ZIP/APK 文件头魔数（防止错误 HTML 页被当成 APK）与可选 SHA-256；
 * - 通过 `FileProvider` 拉起系统安装器，并在 Android 8+ 未授权「安装未知应用」时引导授权、返回后自动续装。
 */
class AppApkDownloader(
    private val appContext: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    private val _state = MutableStateFlow<ApkDownloadState>(ApkDownloadState.Idle)
    val state: StateFlow<ApkDownloadState> = _state.asStateFlow()

    @Volatile
    private var activeJob: Job? = null

    fun startDownload(
        targetId: String,
        label: String,
        url: String,
        fileName: String,
        expectedSha256: String? = null,
    ) {
        activeJob?.cancel()
        val safeName = sanitizeApkFileName(fileName)
        val cleanSha = expectedSha256?.trim()?.lowercase()?.takeIf { it.length == 64 }
        val safeUrl = UpdateChecker.toAsciiUrl(url.trim())

        activeJob = scope.launch {
            val updatesDir = File(appContext.cacheDir, "updates").apply { mkdirs() }
            val targetFile = File(updatesDir, safeName)
            val partFile = File(updatesDir, "$safeName.part")

            // 已有同文件且 SHA-256 完全匹配时直接复用，跳过重复下载
            if (cleanSha != null && targetFile.isFile && hasApkZipMagic(targetFile)) {
                _state.value = ApkDownloadState.Verifying(targetId, label)
                if (computeFileSha256(targetFile).equals(cleanSha, ignoreCase = true)) {
                    _state.value = ApkDownloadState.ReadyToInstall(
                        targetId = targetId,
                        label = label,
                        filePath = targetFile.absolutePath,
                        needsUnknownSourcePermission = !canInstallPackages(appContext),
                        autoLaunched = false,
                    )
                    return@launch
                }
            }

            // 清理旧的缓存包，避免占用空间
            updatesDir.listFiles()?.forEach { file ->
                if (file.name != safeName) runCatching { file.delete() }
            }
            if (partFile.exists()) runCatching { partFile.delete() }

            _state.value = ApkDownloadState.Downloading(
                targetId = targetId,
                label = label,
                url = safeUrl,
                fileName = safeName,
                expectedSha256 = cleanSha,
                downloadedBytes = 0L,
                totalBytes = -1L,
            )

            try {
                val request = Request.Builder()
                    .url(safeUrl)
                    .header("User-Agent", "stdu-app-downloader")
                    .build()
                val call = http.newCall(request)
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("下载失败（HTTP ${response.code}）")
                    }
                    val body = response.body ?: throw IOException("服务器未返回安装包内容")
                    val contentType = response.header("Content-Type").orEmpty().lowercase()
                    if ("text/html" in contentType) {
                        throw IOException("链接返回的是网页而非 APK 安装包，请切换线路或用浏览器打开")
                    }
                    val total = body.contentLength()
                    val digest = if (cleanSha != null) MessageDigest.getInstance("SHA-256") else null
                    var downloaded = 0L
                    var magicChecked = false
                    var lastReportMs = SystemClock.elapsedRealtime()
                    var lastReportBytes = 0L
                    val buffer = ByteArray(16 * 1024)

                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            while (true) {
                                if (!isActive) {
                                    call.cancel()
                                    throw CancellationException("用户取消下载")
                                }
                                val read = input.read(buffer)
                                if (read < 0) break
                                if (read == 0) continue

                                if (!magicChecked) {
                                    if (downloaded == 0L && read >= 2) {
                                        if (!isApkZipMagic(buffer[0], buffer[1])) {
                                            throw IOException("下载内容不是有效的 APK 安装包")
                                        }
                                        magicChecked = true
                                    }
                                }
                                output.write(buffer, 0, read)
                                digest?.update(buffer, 0, read)
                                downloaded += read

                                val now = SystemClock.elapsedRealtime()
                                val elapsed = now - lastReportMs
                                if (elapsed >= 150L) {
                                    val deltaBytes = downloaded - lastReportBytes
                                    val speed = if (elapsed > 0) (deltaBytes * 1000L / elapsed) else 0L
                                    lastReportMs = now
                                    lastReportBytes = downloaded
                                    _state.value = ApkDownloadState.Downloading(
                                        targetId = targetId,
                                        label = label,
                                        url = safeUrl,
                                        fileName = safeName,
                                        expectedSha256 = cleanSha,
                                        downloadedBytes = downloaded,
                                        totalBytes = total,
                                        speedBytesPerSec = speed,
                                    )
                                }
                            }
                            output.flush()
                        }
                    }

                    if (downloaded <= 0L || !hasApkZipMagic(partFile)) {
                        throw IOException("安装包不完整，请重试")
                    }
                    if (total > 0L && downloaded != total) {
                        throw IOException("下载中断（已收 ${formatBytes(downloaded)} / ${formatBytes(total)}）")
                    }
                    if (digest != null && cleanSha != null) {
                        _state.value = ApkDownloadState.Verifying(targetId, label)
                        val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                        if (!actualSha.equals(cleanSha, ignoreCase = true)) {
                            throw IOException("安装包校验失败（SHA-256 不匹配），请重试或切换线路")
                        }
                    }
                }

                if (targetFile.exists()) targetFile.delete()
                if (!partFile.renameTo(targetFile)) {
                    partFile.copyTo(targetFile, overwrite = true)
                    partFile.delete()
                }

                _state.value = ApkDownloadState.ReadyToInstall(
                    targetId = targetId,
                    label = label,
                    filePath = targetFile.absolutePath,
                    needsUnknownSourcePermission = !canInstallPackages(appContext),
                    autoLaunched = false,
                )
            } catch (ce: CancellationException) {
                runCatching { partFile.delete() }
                if (_state.value is ApkDownloadState.Downloading || _state.value is ApkDownloadState.Verifying) {
                    _state.value = ApkDownloadState.Idle
                }
                throw ce
            } catch (t: Throwable) {
                runCatching { partFile.delete() }
                _state.value = ApkDownloadState.Failed(
                    targetId = targetId,
                    label = label,
                    url = safeUrl,
                    fileName = safeName,
                    expectedSha256 = cleanSha,
                    message = t.message?.takeIf { it.isNotBlank() } ?: "下载失败，请检查网络后重试",
                )
            }
        }
    }

    fun cancel() {
        activeJob?.cancel()
        activeJob = null
        _state.value = ApkDownloadState.Idle
    }

    fun resetIfFinished() {
        val current = _state.value
        if (current is ApkDownloadState.ReadyToInstall || current is ApkDownloadState.Failed) {
            _state.value = ApkDownloadState.Idle
        }
    }

    /**
     * 拉起系统安装器；若尚未开启「允许安装未知应用」，先引导至系统设置页并记住状态。
     */
    fun triggerInstall(context: Context): Boolean {
        val current = _state.value as? ApkDownloadState.ReadyToInstall ?: return false
        val apkFile = File(current.filePath)
        if (!apkFile.isFile) {
            _state.value = ApkDownloadState.Failed(
                targetId = current.targetId,
                label = current.label,
                url = "",
                fileName = apkFile.name,
                expectedSha256 = null,
                message = "安装包文件已被清理，请重新下载",
            )
            return false
        }

        if (!canInstallPackages(context)) {
            _state.value = current.copy(needsUnknownSourcePermission = true, autoLaunched = true)
            openUnknownSourceSettings(context)
            return false
        }

        _state.value = current.copy(needsUnknownSourcePermission = false, autoLaunched = true)
        return launchApkInstaller(context, apkFile)
    }

    /** 从系统「安装未知应用」授权页返回后自动继续安装。 */
    fun resumePendingInstallIfPermitted(context: Context): Boolean {
        val current = _state.value as? ApkDownloadState.ReadyToInstall ?: return false
        if (!current.needsUnknownSourcePermission) return false
        if (!canInstallPackages(context)) return false
        return triggerInstall(context)
    }

    companion object {
        const val TARGET_APP = "app"
        const val TARGET_TMCAMPUS = "tmcampus"

        fun canInstallPackages(context: Context): Boolean =
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(true)

        fun openUnknownSourceSettings(context: Context) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
        }

        fun launchApkInstaller(context: Context, apkFile: File): Boolean = runCatching {
            val authority = "${context.packageName}.fileprovider"
            val uri = FileProvider.getUriForFile(context, authority, apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)

        internal fun sanitizeApkFileName(raw: String): String {
            val base = raw.substringAfterLast('/').substringBefore('?').substringBefore('#')
                .replace(Regex("""[^A-Za-z0-9._-]"""), "_")
                .trim('_')
                .ifBlank { "update.apk" }
            return if (base.endsWith(".apk", ignoreCase = true)) base else "$base.apk"
        }

        internal fun isApkZipMagic(b0: Byte, b1: Byte): Boolean =
            b0 == 0x50.toByte() && b1 == 0x4B.toByte()

        internal fun hasApkZipMagic(file: File): Boolean = runCatching {
            FileInputStream(file).use { input ->
                val head = ByteArray(2)
                input.read(head) == 2 && isApkZipMagic(head[0], head[1])
            }
        }.getOrDefault(false)

        internal fun computeFileSha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(16 * 1024)
            FileInputStream(file).use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    md.update(buf, 0, read)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        fun formatBytes(bytes: Long): String = when {
            bytes < 0L -> "—"
            bytes < 1024L -> "${bytes} B"
            bytes < 1024L * 1024L -> "%.1f KB".format(bytes / 1024.0)
            else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
        }
    }
}

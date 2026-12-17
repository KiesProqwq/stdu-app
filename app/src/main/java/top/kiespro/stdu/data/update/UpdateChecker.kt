package top.kiespro.stdu.data.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import top.kiespro.stdu.data.network.SharedHttpClient
import java.io.IOException
import java.net.IDN
import java.util.concurrent.TimeUnit

/** 检查更新结果（支持 GitHub Release + 自建镜像双线路下载与内置校验）。 */
data class UpdateInfo(
    /** 去掉前缀 v 的版本号，如 1.2.0 */
    val version: String,
    /** Release 标题，取不到就退回 tag */
    val title: String,
    /** Release 说明正文（Markdown 原文） */
    val notes: String,
    /** GitHub Release 发布页 */
    val pageUrl: String,
    /** GitHub Release 直连 APK（有这个就优先给直接下载） */
    val apkUrl: String?,
    /** 自建镜像线路地址（优先直连 APK，否则为镜像下载页） */
    val mirrorUrl: String? = null,
    /** 自建镜像站精确 APK 直链（可用于应用内直下） */
    val mirrorApkUrl: String? = null,
    /** 安装包 SHA-256（来自镜像站 latest.json，用于应用内下载完整性校验） */
    val sha256: String? = null,
    /** 安装包大小（字节） */
    val sizeBytes: Long? = null,
    /** 是否比当前安装的版本新 */
    val newer: Boolean,
) {
    /** GitHub 线路实际打开地址 */
    val githubDownloadUrl: String get() = apkUrl ?: pageUrl

    /** 用于应用内下载的建议文件名 */
    val apkFileName: String
        get() = listOfNotNull(mirrorApkUrl, apkUrl)
            .map { it.substringAfterLast('/').substringBefore('?') }
            .firstOrNull { it.endsWith(".apk", ignoreCase = true) }
            ?: "tiedatong-v$version-arm64.apk"
}

/**
 * 检查更新：优先读 GitHub 的 releases/latest（自动排除 draft 和 prerelease），
 * 同时附带自建镜像下载线路；GitHub 不可达时自动尝试回退读取镜像站 latest.json。
 */
class UpdateChecker(
    private val apiBase: String = "https://api.github.com",
    private val owner: String = DEFAULT_OWNER,
    private val repo: String = DEFAULT_REPO,
    private val mirrorBaseUrl: String = DEFAULT_MIRROR_BASE,
    private val currentVersion: String,
    private val currentVersionCode: Int = 0,
) {

    private val http = SharedHttpClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun check(): Result<UpdateInfo> = withContext(Dispatchers.IO) {
        val normalizedMirror = normalizeMirrorBase(mirrorBaseUrl)
        val githubResult = runCatching { fetchFromGitHub() }
        if (githubResult.isSuccess) {
            val ghInfo = githubResult.getOrThrow()
            // 顺手补拉镜像站 latest.json，若同版本已就绪则补全国内直连 APK 与 SHA-256 供应用内下载
            val enriched = if (normalizedMirror != null) {
                runCatching { fetchFromMirror(normalizedMirror, fast = true) }
                    .getOrNull()
                    ?.let { mirrorInfo -> mergeMirrorIntoGitHub(ghInfo, mirrorInfo) }
                    ?: ghInfo
            } else {
                ghInfo
            }
            return@withContext Result.success(enriched)
        }

        if (normalizedMirror != null) {
            val mirrorResult = runCatching { fetchFromMirror(normalizedMirror, fast = false) }
            if (mirrorResult.isSuccess) return@withContext mirrorResult
        }
        githubResult
    }

    private fun fetchFromGitHub(): UpdateInfo {
        val request = Request.Builder()
            .url("$apiBase/repos/$owner/$repo/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "stdu-app/$currentVersion")
            .build()
        val body = http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException(
                    when (response.code) {
                        403, 429 -> "请求太频繁，稍后再试"
                        404 -> "还没有发布过版本"
                        else -> "服务器返回 ${response.code}"
                    }
                )
            }
            response.body?.string().orEmpty()
        }
        return parseGitHubRelease(
            body = body,
            owner = owner,
            repo = repo,
            mirrorBaseUrl = mirrorBaseUrl,
            currentVersion = currentVersion,
        )
    }

    private fun fetchFromMirror(normalizedMirrorBase: String, fast: Boolean = false): UpdateInfo {
        val client = if (fast) {
            http.newBuilder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
        } else {
            http
        }
        val request = Request.Builder()
            .url(toAsciiUrl("${normalizedMirrorBase}latest.json"))
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache")
            .header("User-Agent", "stdu-app/$currentVersion")
            .build()
        val body = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("镜像返回 ${response.code}")
            response.body?.string().orEmpty()
        }
        return parseMirrorManifest(
            body = body,
            owner = owner,
            repo = repo,
            mirrorBaseUrl = normalizedMirrorBase,
            currentVersion = currentVersion,
            currentVersionCode = currentVersionCode,
        )
    }

    companion object {
        const val DEFAULT_OWNER = "KiesProqwq"
        const val DEFAULT_REPO = "stdu-app"
        const val DEFAULT_MIRROR_BASE = "https://奶龙铁道大学.icu/update/"

        internal fun parseGitHubRelease(
            body: String,
            owner: String = DEFAULT_OWNER,
            repo: String = DEFAULT_REPO,
            mirrorBaseUrl: String = DEFAULT_MIRROR_BASE,
            currentVersion: String,
        ): UpdateInfo {
            val json = JSONObject(body)
            val tag = json.optString("tag_name").ifBlank { json.optString("name") }
            val version = normalizeVersion(tag)
            if (version.isBlank()) throw IOException("版本号无法识别")
            return UpdateInfo(
                version = version,
                title = json.optString("name").ifBlank { "铁大通 $version" },
                notes = json.optString("body").trim(),
                pageUrl = json.optString("html_url").ifBlank { "https://github.com/$owner/$repo/releases" },
                apkUrl = json.optJSONArray("assets")
                    ?.let { assets ->
                        val apks = (0 until assets.length())
                            .map { assets.getJSONObject(it) }
                            .filter { it.optString("name").endsWith(".apk", ignoreCase = true) }
                        val preferred = apks.firstOrNull {
                            val name = it.optString("name").lowercase()
                            "tiedatong" in name || "stdu" in name
                        } ?: apks.firstOrNull {
                            val name = it.optString("name").lowercase()
                            "tmcampus" !in name && "lspatch" !in name
                        } ?: apks.firstOrNull()
                        preferred
                            ?.optString("browser_download_url")
                            ?.takeIf { it.isNotBlank() }
                    },
                mirrorUrl = normalizeMirrorBase(mirrorBaseUrl)?.let(::toAsciiUrl),
                newer = isNewer(version, currentVersion),
            )
        }

        internal fun parseMirrorManifest(
            body: String,
            owner: String = DEFAULT_OWNER,
            repo: String = DEFAULT_REPO,
            mirrorBaseUrl: String = DEFAULT_MIRROR_BASE,
            currentVersion: String,
            currentVersionCode: Int = 0,
        ): UpdateInfo {
            val json = JSONObject(body)
            val rawVersion = json.optString("versionName").ifBlank { json.optString("version") }
            val version = normalizeVersion(rawVersion)
            if (version.isBlank()) throw IOException("版本号无法识别")
            val remoteCode = json.optInt("versionCode", 0)
            val newer = if (remoteCode > 0 && currentVersionCode > 0) {
                remoteCode > currentVersionCode
            } else {
                isNewer(version, currentVersion)
            }
            val base = normalizeMirrorBase(mirrorBaseUrl)
            val mirrorApk = json.optString("apkUrl").trim()
                .takeIf { it.isNotBlank() }
                ?.let { resolveUrl(base, it) }
            val mirrorPage = json.optString("pageUrl").trim()
                .takeIf { it.isNotBlank() }
                ?.let { resolveUrl(base, it) }
            val githubPage = json.optString("githubUrl").trim()
                .ifBlank { "https://github.com/$owner/$repo/releases/tag/v$version" }
            val githubApk = json.optString("githubApkUrl").trim().takeIf { it.isNotBlank() }
            val mirrorApkAscii = mirrorApk?.let(::toAsciiUrl)
            val sha256 = json.optString("sha256").trim().lowercase().takeIf { it.length == 64 }
            val sizeBytes = json.optLong("size", -1L).takeIf { it > 0L }
            return UpdateInfo(
                version = version,
                title = json.optString("title").ifBlank { "铁大通 $version" },
                notes = json.optString("notes").trim(),
                pageUrl = githubPage,
                apkUrl = githubApk,
                mirrorUrl = (mirrorApk ?: mirrorPage ?: base)?.let(::toAsciiUrl),
                mirrorApkUrl = mirrorApkAscii,
                sha256 = sha256,
                sizeBytes = sizeBytes,
                newer = newer,
            )
        }

        /** 将同版本镜像站直链与 SHA-256 合并到 GitHub Release 结果中；若镜像更新则直接采用镜像结果。 */
        internal fun mergeMirrorIntoGitHub(github: UpdateInfo, mirror: UpdateInfo): UpdateInfo {
            if (isNewer(mirror.version, github.version)) {
                return mirror.copy(apkUrl = mirror.apkUrl ?: github.apkUrl)
            }
            if (mirror.version != github.version) return github
            return github.copy(
                mirrorUrl = mirror.mirrorApkUrl ?: mirror.mirrorUrl ?: github.mirrorUrl,
                mirrorApkUrl = mirror.mirrorApkUrl,
                sha256 = mirror.sha256 ?: github.sha256,
                sizeBytes = mirror.sizeBytes ?: github.sizeBytes,
            )
        }

        private fun normalizeMirrorBase(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isBlank()) return null
            return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
        }

        private fun resolveUrl(base: String?, raw: String): String {
            if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
                return raw
            }
            if (base == null) return raw
            return base + raw.trimStart('/')
        }

        /** 将国际化域名（如中文域名）的 host 转为 Punycode，避免部分浏览器或网络库解析失败。 */
        fun toAsciiUrl(url: String): String {
            val schemeEnd = url.indexOf("://").takeIf { it > 0 } ?: return url
            val hostStart = schemeEnd + 3
            val pathStart = url.indexOfAny(charArrayOf('/', '?', '#'), hostStart)
                .let { if (it < 0) url.length else it }
            val authority = url.substring(hostStart, pathStart)
            val portIndex = authority.lastIndexOf(':').takeIf { it > 0 && authority.indexOf(']') < it }
            val host = if (portIndex != null) authority.substring(0, portIndex) else authority
            val port = if (portIndex != null) authority.substring(portIndex) else ""
            val asciiHost = runCatching { IDN.toASCII(host) }.getOrDefault(host)
            return url.substring(0, hostStart) + asciiHost + port + url.substring(pathStart)
        }

        /** "v1.2.0" / "1.2.0-beta" -> "1.2.0" */
        fun normalizeVersion(raw: String): String =
            raw.trim().removePrefix("v").removePrefix("V")
                .takeWhile { it.isDigit() || it == '.' }
                .trimEnd('.')

        /**
         * 语义化比较：逐段比数字，缺的段按 0 算，所以 1.3 比 1.2.9 新。
         * 解析不出来时退回 false（宁可漏报，也不给用户推一个假更新）。
         */
        fun isNewer(candidate: String, current: String): Boolean {
            val a = candidate.split('.').map { it.toIntOrNull() ?: return false }
            val b = current.split('.').map { it.toIntOrNull() ?: return false }
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }
}

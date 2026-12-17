package top.kiespro.stdu.data.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import top.kiespro.stdu.data.network.SharedHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 本机已安装的天猫校园（com.tmall.campus.and）状态。 */
data class InstalledTmcampus(
    val installed: Boolean,
    val versionName: String?,
    val versionCode: Long = 0L,
)

enum class TmcampusUpdateStatus {
    NOT_INSTALLED,
    OUTDATED,
    UP_TO_DATE,
}

/** 远端「tmcampus 饮水配套版」与本机天猫校园的比对结果。 */
data class TmcampusUpdateInfo(
    val name: String,
    val description: String,
    val remoteVersion: String,
    val installedVersion: String?,
    val status: TmcampusUpdateStatus,
    val fileName: String,
    val displaySize: String?,
    val mirrorApkUrl: String?,
    val githubApkUrl: String?,
    val pageUrl: String,
) {
    val needsUpdate: Boolean get() = status == TmcampusUpdateStatus.OUTDATED
    val primaryDownloadUrl: String? get() = mirrorApkUrl ?: githubApkUrl
}

internal data class RemoteTmcampusRelease(
    val name: String,
    val description: String,
    val version: String,
    val fileName: String,
    val displaySize: String?,
    val mirrorApkUrl: String?,
    val githubApkUrl: String?,
)

/**
 * 天猫校园配套版（tmcampus-*-lspatched.apk）更新检测器：
 * 1. 通过 Android PackageManager 读取本机 `com.tmall.campus.and` 的真实 versionName；
 * 2. 拉取更新中心 `/assets/js/config.js`（网页端数据源）解析 `companions` 里的配套版版本号与下载直链；
 * 3. 若站点配置拉取失败，回退检查 `/update/latest.json` 或 GitHub Releases 附件中的 `tmcampus*.apk`。
 */
class TmcampusUpdateChecker(
    private val siteOrigin: String = DEFAULT_SITE_ORIGIN,
    private val mirrorBaseUrl: String = UpdateChecker.DEFAULT_MIRROR_BASE,
    private val apiBase: String = "https://api.github.com",
    private val owner: String = UpdateChecker.DEFAULT_OWNER,
    private val repo: String = UpdateChecker.DEFAULT_REPO,
) {
    private val http = SharedHttpClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun check(context: Context): Result<TmcampusUpdateInfo> = withContext(Dispatchers.IO) {
        val installed = readInstalled(context)
        runCatching {
            val remote = fetchFromSiteConfig()
                ?: fetchFromMirrorManifest()
                ?: fetchFromGitHubRelease()
                ?: throw IOException("未在更新源找到天猫校园配套版信息")
            evaluate(remote, installed, UpdateChecker.toAsciiUrl(mirrorBaseUrl))
        }
    }

    private fun fetchFromSiteConfig(): RemoteTmcampusRelease? = runCatching {
        val url = UpdateChecker.toAsciiUrl("${siteOrigin.trimEnd('/')}/assets/js/config.js")
        val request = Request.Builder()
            .url(url)
            .header("Cache-Control", "no-cache")
            .header("User-Agent", "stdu-app-tmcampus-checker")
            .build()
        val body = http.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            resp.body?.string().orEmpty()
        }
        parseConfigJs(body, mirrorBaseUrl)
    }.getOrNull()

    private fun fetchFromMirrorManifest(): RemoteTmcampusRelease? = runCatching {
        val base = if (mirrorBaseUrl.endsWith("/")) mirrorBaseUrl else "$mirrorBaseUrl/"
        val request = Request.Builder()
            .url(UpdateChecker.toAsciiUrl("${base}latest.json"))
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache")
            .header("User-Agent", "stdu-app-tmcampus-checker")
            .build()
        val body = http.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            resp.body?.string().orEmpty()
        }
        parseMirrorManifestCompanion(body, mirrorBaseUrl)
    }.getOrNull()

    private fun fetchFromGitHubRelease(): RemoteTmcampusRelease? = runCatching {
        val request = Request.Builder()
            .url("$apiBase/repos/$owner/$repo/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "stdu-app-tmcampus-checker")
            .build()
        val body = http.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            resp.body?.string().orEmpty()
        }
        parseGitHubReleaseCompanion(body, mirrorBaseUrl)
    }.getOrNull()

    companion object {
        const val TMCAMPUS_PACKAGE = "com.tmall.campus.and"
        const val DEFAULT_SITE_ORIGIN = "https://奶龙铁道大学.icu"
        private const val DEFAULT_NAME = "tmcampus 饮水配套版"
        private const val DEFAULT_DESC = "用于抓取天猫校园登录态，搭配铁大通校园直饮水功能使用"

        private val companionsArrayRegex = Regex("""companions\s*:\s*\[([\s\S]*?)\]""")
        private val objectBlockRegex = Regex("""\{([\s\S]*?)\}""")
        private val versionInFileRegex = Regex("""tmcampus[-_]?v?(\d+(?:\.\d+)+)""", RegexOption.IGNORE_CASE)

        /** 读取本机已安装的天猫校园版本（Android 11+ 依赖 Manifest `<queries>` 中的包声明）。 */
        fun readInstalled(context: Context): InstalledTmcampus = try {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(TMCAMPUS_PACKAGE, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(TMCAMPUS_PACKAGE, 0)
            }
            InstalledTmcampus(
                installed = true,
                versionName = info.versionName?.trim()?.takeIf { it.isNotBlank() },
                versionCode = PackageInfoCompat.getLongVersionCode(info),
            )
        } catch (_: PackageManager.NameNotFoundException) {
            InstalledTmcampus(installed = false, versionName = null, versionCode = 0L)
        } catch (_: Throwable) {
            InstalledTmcampus(installed = false, versionName = null, versionCode = 0L)
        }

        internal fun extractVersionFromFileName(fileName: String): String? =
            versionInFileRegex.find(fileName)?.groupValues?.getOrNull(1)?.let(UpdateChecker::normalizeVersion)
                ?.takeIf { it.isNotBlank() }

        internal fun parseConfigJs(
            js: String,
            mirrorBaseUrl: String = UpdateChecker.DEFAULT_MIRROR_BASE,
        ): RemoteTmcampusRelease? {
            val block = companionsArrayRegex.find(js)?.groupValues?.getOrNull(1) ?: return null
            val obj = objectBlockRegex.findAll(block)
                .map { it.groupValues[1] }
                .firstOrNull { "tmcampus" in it.lowercase() }
                ?: return null

            val file = jsStringField(obj, "file") ?: return null
            val version = jsStringField(obj, "version")?.let(UpdateChecker::normalizeVersion)?.takeIf { it.isNotBlank() }
                ?: extractVersionFromFileName(file)
                ?: return null
            val base = normalizeBase(mirrorBaseUrl)
            val mirrorApk = UpdateChecker.toAsciiUrl(resolveUrl(base, file))
            val githubApk = jsStringField(obj, "githubUrl")?.takeIf { it.isNotBlank() }
            return RemoteTmcampusRelease(
                name = jsStringField(obj, "name").orEmpty().ifBlank { DEFAULT_NAME },
                description = jsStringField(obj, "desc").orEmpty().ifBlank { DEFAULT_DESC },
                version = version,
                fileName = file.substringAfterLast('/'),
                displaySize = jsStringField(obj, "size")?.takeIf { it.isNotBlank() },
                mirrorApkUrl = mirrorApk,
                githubApkUrl = githubApk,
            )
        }

        internal fun parseMirrorManifestCompanion(
            body: String,
            mirrorBaseUrl: String = UpdateChecker.DEFAULT_MIRROR_BASE,
        ): RemoteTmcampusRelease? {
            val root = JSONObject(body)
            val node = root.optJSONObject("tmcampus") ?: root.optJSONObject("companion") ?: return null
            val file = node.optString("file").ifBlank { node.optString("apkUrl") }.trim()
            if (file.isBlank()) return null
            val version = UpdateChecker.normalizeVersion(
                node.optString("version").ifBlank { node.optString("versionName") }
            ).ifBlank { extractVersionFromFileName(file).orEmpty() }
            if (version.isBlank()) return null
            val base = normalizeBase(mirrorBaseUrl)
            val mirrorApk = UpdateChecker.toAsciiUrl(resolveUrl(base, file))
            val githubApk = node.optString("githubUrl").ifBlank { node.optString("githubApkUrl") }.trim()
                .takeIf { it.isNotBlank() }
            return RemoteTmcampusRelease(
                name = node.optString("name").ifBlank { DEFAULT_NAME },
                description = node.optString("desc").ifBlank { DEFAULT_DESC },
                version = version,
                fileName = file.substringAfterLast('/'),
                displaySize = node.optString("size").trim().takeIf { it.isNotBlank() },
                mirrorApkUrl = mirrorApk,
                githubApkUrl = githubApk,
            )
        }

        internal fun parseGitHubReleaseCompanion(
            body: String,
            mirrorBaseUrl: String = UpdateChecker.DEFAULT_MIRROR_BASE,
        ): RemoteTmcampusRelease? {
            val json = JSONObject(body)
            val assets = json.optJSONArray("assets") ?: return null
            val asset = (0 until assets.length())
                .map { assets.getJSONObject(it) }
                .firstOrNull {
                    val n = it.optString("name").lowercase()
                    "tmcampus" in n && n.endsWith(".apk")
                } ?: return null
            val fileName = asset.optString("name").trim()
            val version = extractVersionFromFileName(fileName) ?: return null
            val githubApk = asset.optString("browser_download_url").trim().takeIf { it.isNotBlank() }
            val sizeBytes = asset.optLong("size", -1L)
            val base = normalizeBase(mirrorBaseUrl)
            return RemoteTmcampusRelease(
                name = DEFAULT_NAME,
                description = DEFAULT_DESC,
                version = version,
                fileName = fileName,
                displaySize = if (sizeBytes > 0L) AppApkDownloader.formatBytes(sizeBytes) else null,
                mirrorApkUrl = UpdateChecker.toAsciiUrl(resolveUrl(base, fileName)),
                githubApkUrl = githubApk,
            )
        }

        internal fun evaluate(
            remote: RemoteTmcampusRelease,
            installed: InstalledTmcampus,
            pageUrl: String = UpdateChecker.toAsciiUrl(UpdateChecker.DEFAULT_MIRROR_BASE),
        ): TmcampusUpdateInfo {
            val installedVer = installed.versionName?.let(UpdateChecker::normalizeVersion)?.takeIf { it.isNotBlank() }
            val status = when {
                !installed.installed || installedVer == null -> TmcampusUpdateStatus.NOT_INSTALLED
                UpdateChecker.isNewer(remote.version, installedVer) -> TmcampusUpdateStatus.OUTDATED
                else -> TmcampusUpdateStatus.UP_TO_DATE
            }
            return TmcampusUpdateInfo(
                name = remote.name,
                description = remote.description,
                remoteVersion = remote.version,
                installedVersion = installed.versionName,
                status = status,
                fileName = remote.fileName,
                displaySize = remote.displaySize,
                mirrorApkUrl = remote.mirrorApkUrl,
                githubApkUrl = remote.githubApkUrl,
                pageUrl = pageUrl,
            )
        }

        private fun jsStringField(obj: String, key: String): String? {
            val regex = Regex("""\b$key\s*:\s*(['"])((?:\\.|(?!\1).)*)\1""")
            return regex.find(obj)?.groupValues?.getOrNull(2)?.trim()
        }

        private fun normalizeBase(raw: String): String {
            val trimmed = raw.trim()
            return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
        }

        private fun resolveUrl(base: String, raw: String): String {
            if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
                return raw
            }
            return base + raw.trimStart('/')
        }
    }
}

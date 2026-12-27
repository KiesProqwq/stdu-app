package top.kiespro.stdu.ui.update

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.kiespro.stdu.BuildConfig
import top.kiespro.stdu.data.update.ApkDownloadState
import top.kiespro.stdu.data.update.AppApkDownloader
import top.kiespro.stdu.data.update.TmcampusUpdateInfo
import top.kiespro.stdu.data.update.TmcampusUpdateStatus
import top.kiespro.stdu.data.update.UpdateChecker
import top.kiespro.stdu.data.update.UpdateInfo
import top.kiespro.stdu.ui.adaptive.AdaptivePair
import top.kiespro.stdu.ui.theme.*

/**
 * 发现铁大通新版本时的应用内更新弹窗：
 * - 支持双线路（自建镜像直链 + GitHub Release 直链）在应用内直接下载并拉起系统安装器；
 * - 下载中展示实时进度、速度与取消按钮，失败时支持一键重试或浏览器兜底。
 */
@Composable
fun UpdateDialog(
    info: UpdateInfo,
    downloadState: ApkDownloadState,
    onStartDownload: (String) -> Unit,
    onCancelDownload: () -> Unit,
    onInstallReady: () -> Unit,
    onOpenBrowser: (String) -> Unit,
    onLater: () -> Unit,
    onSnooze12Hours: () -> Unit,
) {
    val activeForApp = downloadState.matchesTarget(AppApkDownloader.TARGET_APP)
    val isDownloading = activeForApp &&
        (downloadState is ApkDownloadState.Downloading || downloadState is ApkDownloadState.Verifying)
    val sizeText = info.sizeBytes?.let { " · ${AppApkDownloader.formatBytes(it)}" }.orEmpty()

    AlertDialog(
        onDismissRequest = { if (!isDownloading) onLater() },
        containerColor = CardWhite,
        shape = RoundedCornerShape(20.dp),
        title = {
            Column {
                Text("发现新版本 ${info.version}", color = InkDark, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    "当前版本 ${BuildConfig.VERSION_NAME}$sizeText",
                    color = InkGray,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        },
        text = {
            Column {
                Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                    if (info.notes.isNotBlank()) {
                        Text(cleanNotes(info.notes), color = InkMid, fontSize = 13.sp, lineHeight = 20.sp)
                    } else {
                        Text("这个版本带来了一些改进与修复。", color = InkMid, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(14.dp))
                InAppDownloadSection(
                    targetId = AppApkDownloader.TARGET_APP,
                    downloadState = downloadState,
                    fallbackBrowserUrl = info.mirrorUrl ?: info.githubDownloadUrl,
                    onRetry = { failedUrl -> onStartDownload(failedUrl) },
                    onCancel = onCancelDownload,
                    onInstallReady = onInstallReady,
                    onOpenBrowser = onOpenBrowser,
                    routesContent = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val mirrorDirect = info.mirrorApkUrl
                            if (mirrorDirect != null) {
                                DownloadRouteButton(
                                    title = "国内线路下载",
                                    subtitle = "奶龙铁道大学.icu · 应用内直下安装",
                                    actionLabel = "立即下载",
                                    primary = true,
                                    onClick = { onStartDownload(mirrorDirect) },
                                )
                            } else if (info.mirrorUrl != null) {
                                DownloadRouteButton(
                                    title = "国内线路下载",
                                    subtitle = "奶龙铁道大学.icu/update/（浏览器打开）",
                                    actionLabel = "打开",
                                    primary = info.apkUrl == null,
                                    onClick = { onOpenBrowser(info.mirrorUrl) },
                                )
                            }
                            if (info.apkUrl != null) {
                                DownloadRouteButton(
                                    title = "GitHub 线路下载",
                                    subtitle = "GitHub Release · 应用内直下安装",
                                    actionLabel = "立即下载",
                                    primary = mirrorDirect == null,
                                    onClick = { onStartDownload(info.apkUrl) },
                                )
                            } else {
                                DownloadRouteButton(
                                    title = "GitHub 发布页",
                                    subtitle = "前往 Release 页面下载",
                                    actionLabel = "打开",
                                    primary = false,
                                    onClick = { onOpenBrowser(info.pageUrl) },
                                )
                            }
                        }
                    },
                )
            }
        },
        confirmButton = {
            if (isDownloading) {
                TextButton(onClick = onLater) { Text("后台下载", color = InkGray, fontSize = 13.sp) }
            } else {
                TextButton(onClick = onLater) { Text("以后再说", color = InkGray, fontSize = 13.sp) }
            }
        },
        dismissButton = {
            if (isDownloading) {
                TextButton(onClick = onCancelDownload) { Text("取消下载", color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            } else {
                TextButton(onClick = onSnooze12Hours) { Text("推迟 12 小时", color = InkGray, fontSize = 13.sp) }
            }
        },
    )
}

/**
 * 天猫校园配套版（tmcampus-*-lspatched.apk）更新弹窗：
 * 展示本机已装版本 vs 远端配套版版本，并提供内置下载安装与双线路选择。
 */
@Composable
fun TmcampusUpdateDialog(
    info: TmcampusUpdateInfo,
    downloadState: ApkDownloadState,
    onStartDownload: (String) -> Unit,
    onCancelDownload: () -> Unit,
    onInstallReady: () -> Unit,
    onOpenBrowser: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val activeForCompanion = downloadState.matchesTarget(AppApkDownloader.TARGET_TMCAMPUS)
    val isDownloading = activeForCompanion &&
        (downloadState is ApkDownloadState.Downloading || downloadState is ApkDownloadState.Verifying)
    val statusSub = when (info.status) {
        TmcampusUpdateStatus.OUTDATED -> "本机已装 ${info.installedVersion} · 建议更新至最新修改版"
        TmcampusUpdateStatus.NOT_INSTALLED -> "本机未检测到天猫校园 · 建议下载配套修改版"
        TmcampusUpdateStatus.UP_TO_DATE -> "本机已装 ${info.installedVersion ?: info.remoteVersion} · 已是最新版本"
    }
    val metaLine = listOfNotNull(info.fileName, info.displaySize).joinToString(" · ")

    AlertDialog(
        onDismissRequest = { if (!isDownloading) onDismiss() },
        containerColor = CardWhite,
        shape = RoundedCornerShape(20.dp),
        title = {
            Column {
                Text("${info.name} ${info.remoteVersion}", color = InkDark, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    statusSub,
                    color = if (info.needsUpdate) BrandAccentText else InkGray,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(info.description, color = InkMid, fontSize = 13.sp, lineHeight = 20.sp)
                Text(metaLine, color = InkGray, fontSize = 12.sp)
                Text(
                    "若系统提示签名冲突（如之前安装过官方原版天猫校园），请先卸载旧版天猫校园后再安装本配套版。",
                    color = InkGray,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
                InAppDownloadSection(
                    targetId = AppApkDownloader.TARGET_TMCAMPUS,
                    downloadState = downloadState,
                    fallbackBrowserUrl = info.mirrorApkUrl ?: info.githubApkUrl ?: info.pageUrl,
                    onRetry = { failedUrl -> onStartDownload(failedUrl) },
                    onCancel = onCancelDownload,
                    onInstallReady = onInstallReady,
                    onOpenBrowser = onOpenBrowser,
                    routesContent = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            info.mirrorApkUrl?.let { mirror ->
                                DownloadRouteButton(
                                    title = "国内线路下载",
                                    subtitle = "奶龙铁道大学.icu · 应用内直下安装",
                                    actionLabel = "立即下载",
                                    primary = true,
                                    onClick = { onStartDownload(mirror) },
                                )
                            }
                            info.githubApkUrl?.let { gh ->
                                DownloadRouteButton(
                                    title = "GitHub 线路下载",
                                    subtitle = "GitHub Release · 应用内直下安装",
                                    actionLabel = "立即下载",
                                    primary = info.mirrorApkUrl == null,
                                    onClick = { onStartDownload(gh) },
                                )
                            }
                        }
                    },
                )
            }
        },
        confirmButton = {
            if (isDownloading) {
                TextButton(onClick = onDismiss) { Text("后台下载", color = InkGray, fontSize = 13.sp) }
            } else {
                TextButton(onClick = onDismiss) { Text("关闭", color = InkGray, fontSize = 13.sp) }
            }
        },
        dismissButton = {
            if (isDownloading) {
                TextButton(onClick = onCancelDownload) { Text("取消下载", color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            } else {
                TextButton(onClick = { onOpenBrowser(info.pageUrl) }) {
                    Text("更新页", color = InkGray, fontSize = 13.sp)
                }
            }
        },
    )
}

@Composable
private fun InAppDownloadSection(
    targetId: String,
    downloadState: ApkDownloadState,
    fallbackBrowserUrl: String,
    onRetry: (String) -> Unit,
    onCancel: () -> Unit,
    onInstallReady: () -> Unit,
    onOpenBrowser: (String) -> Unit,
    routesContent: @Composable () -> Unit,
) {
    if (!downloadState.matchesTarget(targetId)) {
        routesContent()
        return
    }

    when (downloadState) {
        is ApkDownloadState.Downloading -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(SageBg)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val pct = downloadState.progress?.let { "${(it * 100).toInt()}%" }.orEmpty()
                AdaptivePair(
                    leading = { Text("正在下载安装包…", color = InkDark, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) },
                ) {
                    if (pct.isNotEmpty()) {
                        Text(pct, color = BrandAccentText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                val prog = downloadState.progress
                if (prog != null) {
                    LinearProgressIndicator(
                        progress = { prog },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                        color = BrandGreen,
                        trackColor = BrandGreenSoft,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                        color = BrandGreen,
                        trackColor = BrandGreenSoft,
                    )
                }
                val downloadedText = AppApkDownloader.formatBytes(downloadState.downloadedBytes)
                val totalText = if (downloadState.totalBytes > 0L) {
                    " / ${AppApkDownloader.formatBytes(downloadState.totalBytes)}"
                } else {
                    ""
                }
                val speedText = if (downloadState.speedBytesPerSec > 0L) {
                    " · ${AppApkDownloader.formatBytes(downloadState.speedBytesPerSec)}/s"
                } else {
                    ""
                }
                Text("$downloadedText$totalText$speedText", color = InkGray, fontSize = 11.sp)
            }
        }

        is ApkDownloadState.Verifying -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(SageBg)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("正在校验安装包完整性…", color = InkDark, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = BrandGreen,
                    trackColor = BrandGreenSoft,
                )
            }
        }

        is ApkDownloadState.ReadyToInstall -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(BrandGreenSoft)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    if (downloadState.needsUnknownSourcePermission) {
                        "需要授权「安装未知应用」"
                    } else {
                        "下载完成，可立即安装"
                    },
                    color = BrandAccentText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (downloadState.needsUnknownSourcePermission) {
                    Text(
                        "请在系统设置中允许铁大通安装未知来源应用，授权后返回本页将自动拉起安装。",
                        color = InkMid,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
                Button(
                    onClick = onInstallReady,
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandGreen, contentColor = BrandOnColor),
                ) {
                    Text(
                        if (downloadState.needsUnknownSourcePermission) "前往系统设置授权" else "立即安装",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        is ApkDownloadState.Failed -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(SageBg)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("下载失败", color = MaterialTheme.colorScheme.error, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(downloadState.message, color = InkMid, fontSize = 12.sp, lineHeight = 17.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (downloadState.url.isNotBlank()) {
                        Button(
                            onClick = { onRetry(downloadState.url) },
                            modifier = Modifier.weight(1f).height(38.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = BrandGreen, contentColor = BrandOnColor),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            Text("重试下载", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            onCancel()
                            onOpenBrowser(fallbackBrowserUrl)
                        },
                        modifier = Modifier.weight(1f).height(38.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text("浏览器下载", fontSize = 12.sp, color = InkDark)
                    }
                }
            }
        }

        ApkDownloadState.Idle -> routesContent()
    }
}

private fun ApkDownloadState.matchesTarget(targetId: String): Boolean = when (this) {
    ApkDownloadState.Idle -> false
    is ApkDownloadState.Downloading -> this.targetId == targetId
    is ApkDownloadState.Verifying -> this.targetId == targetId
    is ApkDownloadState.ReadyToInstall -> this.targetId == targetId
    is ApkDownloadState.Failed -> this.targetId == targetId
}

@Composable
private fun DownloadRouteButton(
    title: String,
    subtitle: String,
    actionLabel: String = "去下载",
    primary: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (primary) BrandGreenSoft else SageBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = if (primary) BrandAccentText else InkDark,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                subtitle,
                color = InkGray,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Text(
            actionLabel,
            color = if (primary) BrandAccentText else InkMid,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/**
 * 关于页里那行「检查更新 / 有新版本」入口。
 */
@Composable
fun UpdateRow(
    checking: Boolean,
    latest: UpdateInfo?,
    hint: String?,
    hintError: Boolean,
    onCheck: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                when {
                    checking -> "正在检查更新…"
                    latest != null -> "发现新版本 ${latest.version}"
                    else -> "检查更新"
                },
                color = if (latest != null) BrandAccentText else InkDark,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            val sub = when {
                latest != null -> "当前 ${BuildConfig.VERSION_NAME} · 点击应用内下载安装"
                checking -> "正在获取最新版本"
                hint != null -> hint
                else -> "当前版本 ${BuildConfig.VERSION_NAME}"
            }
            Text(
                sub,
                color = if (hintError) InkMid else InkGray,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        Spacer(Modifier.padding(horizontal = 4.dp))
        TextButton(onClick = onCheck, enabled = !checking) {
            Text(
                if (latest != null) "更新" else "检查",
                color = if (checking) InkGray else BrandAccentText,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (checking) BrandGreenSoft.copy(alpha = 0.4f) else BrandGreenSoft)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

/**
 * 关于页里的「天猫校园配套版」检查更新入口。
 */
@Composable
fun TmcampusUpdateRow(
    checking: Boolean,
    installedVersion: String?,
    latest: TmcampusUpdateInfo?,
    hint: String?,
    hintError: Boolean,
    onCheckOrOpen: () -> Unit,
) {
    val hasActionableUpdate = latest != null && latest.status != TmcampusUpdateStatus.UP_TO_DATE
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                when {
                    checking -> "正在检查天猫校园配套版…"
                    latest?.status == TmcampusUpdateStatus.OUTDATED -> "天猫校园配套版有新版 ${latest.remoteVersion}"
                    latest?.status == TmcampusUpdateStatus.NOT_INSTALLED -> "下载天猫校园配套版 ${latest.remoteVersion}"
                    else -> "天猫校园配套版更新"
                },
                color = if (latest?.status == TmcampusUpdateStatus.OUTDATED) BrandAccentText else InkDark,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            val sub = when {
                checking -> "正在比对本机与更新中心版本"
                latest?.status == TmcampusUpdateStatus.OUTDATED ->
                    "本机已装 ${latest.installedVersion} · 建议更新至最新修改版"
                latest?.status == TmcampusUpdateStatus.NOT_INSTALLED ->
                    "本机未安装 · 用于搭配校园直饮水"
                hint != null -> hint
                installedVersion != null -> "本机已装天猫校园 $installedVersion"
                else -> "本机未检测到天猫校园"
            }
            Text(
                sub,
                color = if (hintError) InkMid else InkGray,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        Spacer(Modifier.padding(horizontal = 4.dp))
        TextButton(onClick = onCheckOrOpen, enabled = !checking) {
            Text(
                when {
                    latest?.status == TmcampusUpdateStatus.OUTDATED -> "更新"
                    latest?.status == TmcampusUpdateStatus.NOT_INSTALLED -> "下载"
                    else -> "检查"
                },
                color = if (checking) InkGray else BrandAccentText,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (checking) BrandGreenSoft.copy(alpha = 0.4f) else BrandGreenSoft)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

/**
 * 喝水页（天猫校园模式）顶部轻量更新提示条：
 * 检测到本机天猫校园版本落后于配套最新版，或未登录且未安装时显示。
 */
@Composable
fun TmcampusUpdateStrip(
    info: TmcampusUpdateInfo,
    onAction: () -> Unit,
) {
    val isOutdated = info.status == TmcampusUpdateStatus.OUTDATED
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (isOutdated) BrandGreenSoft else CardWhite)
            .clickable(onClick = onAction)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (isOutdated) {
                    "天猫校园配套版有新版 ${info.remoteVersion}"
                } else {
                    "未检测到天猫校园配套版"
                },
                color = if (isOutdated) BrandAccentText else InkDark,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (isOutdated) {
                    "当前已装 ${info.installedVersion} · 建议更新最新版修改版天猫校园"
                } else {
                    "推荐下载 ${info.fileName}${info.displaySize?.let { " · $it" }.orEmpty()}"
                },
                color = InkMid,
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Text(
            text = if (isOutdated) "立即更新" else "去下载",
            color = BrandOnColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(BrandGreen)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/** 打开指定下载链接：转为 ASCII 域名后交给系统浏览器处理 */
fun openUpdateUrl(context: android.content.Context, url: String) {
    val safeUrl = UpdateChecker.toAsciiUrl(url)
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
    }
}

/** 兼容入口：优先镜像站，否则 GitHub 线路 */
fun openUpdatePage(context: android.content.Context, info: UpdateInfo) {
    openUpdateUrl(context, info.mirrorUrl ?: info.githubDownloadUrl)
}

/**
 * Release 正文是 Markdown 原文，这里只剥离标记符号、保留文字：
 * 标题的 `#`、列表的 `- `、行内 `**粗体**`、`` `代码` ``、`[文字](链接)` 都还原成纯文本，
 * 上下文里塞一个 Markdown 渲染器不值得，字数也不多。
 */
private val mdLink = Regex("""\[([^\]]*)]\(([^)]*)\)""")

internal fun cleanNotes(raw: String): String = raw.lineSequence()
    .map { line ->
        line
            // 列表符号必须先转成「·」，否则下一步会把 `*` 当强调符号吃掉
            .replace(Regex("""^\s*[-*+]\s+"""), "· ")
            .replace(Regex("""^\s*#{1,6}\s*"""), "")
            .let { mdLink.replace(it, "$1") }
            .replace(Regex("""(\*\*|__|\*|`|~~)"""), "")
            .trim()
    }
    .filter { it.isNotBlank() }
    .joinToString("\n")

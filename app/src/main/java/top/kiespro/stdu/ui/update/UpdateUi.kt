package top.kiespro.stdu.ui.update

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.kiespro.stdu.BuildConfig
import top.kiespro.stdu.data.update.UpdateChecker
import top.kiespro.stdu.data.update.UpdateInfo
import top.kiespro.stdu.ui.theme.BrandAccentText
import top.kiespro.stdu.ui.theme.BrandGreen
import top.kiespro.stdu.ui.theme.BrandGreenSoft
import top.kiespro.stdu.ui.theme.CardWhite
import top.kiespro.stdu.ui.theme.InkDark
import top.kiespro.stdu.ui.theme.InkGray
import top.kiespro.stdu.ui.theme.InkMid
import top.kiespro.stdu.ui.theme.SageBg

/**
 * 发现新版本时的弹窗。
 *
 * 提供两条下载线路（自建镜像站 + GitHub Release），以及「以后再说 / 不再提示」。
 * 「不再提示」记的是具体版本号，所以下个版本放出来仍会提醒，不会一关就永久静音。
 */
@Composable
fun UpdateDialog(
    info: UpdateInfo,
    onDownloadUrl: (String) -> Unit,
    onLater: () -> Unit,
    onSkipVersion: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onLater,
        containerColor = CardWhite,
        shape = RoundedCornerShape(20.dp),
        title = {
            Column {
                Text("发现新版本 ${info.version}", color = InkDark, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    "当前版本 ${BuildConfig.VERSION_NAME}",
                    color = InkGray,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        },
        text = {
            Column {
                Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                    if (info.notes.isNotBlank()) {
                        Text(cleanNotes(info.notes), color = InkMid, fontSize = 13.sp, lineHeight = 20.sp)
                    } else {
                        Text("这个版本带来了一些改进与修复。", color = InkMid, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    info.mirrorUrl?.let { mirror ->
                        DownloadRouteButton(
                            title = "国内线路下载",
                            subtitle = "奶龙铁道大学.icu/update/",
                            primary = true,
                            onClick = { onDownloadUrl(mirror) },
                        )
                    }
                    DownloadRouteButton(
                        title = if (info.apkUrl != null) "GitHub Release 下载" else "GitHub 发布页",
                        subtitle = if (info.apkUrl != null) "GitHub 直连 APK" else "前往 Release 页面下载",
                        primary = info.mirrorUrl == null,
                        onClick = { onDownloadUrl(info.githubDownloadUrl) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onLater) { Text("以后再说", color = InkGray, fontSize = 13.sp) }
        },
        dismissButton = {
            TextButton(onClick = onSkipVersion) { Text("不再提示", color = InkGray, fontSize = 13.sp) }
        },
    )
}

@Composable
private fun DownloadRouteButton(
    title: String,
    subtitle: String,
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
            "去下载",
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
                color = if (latest != null) BrandGreen else InkDark,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            val sub = when {
                latest != null -> "当前 ${BuildConfig.VERSION_NAME} · 点击选择线路下载"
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
                color = if (checking) InkGray else BrandGreen,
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

/** 打开指定下载链接：转为 ASCII 域名后交给系统浏览器处理 */
fun openUpdateUrl(context: android.content.Context, url: String) {
    val safeUrl = UpdateChecker.toAsciiUrl(url)
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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

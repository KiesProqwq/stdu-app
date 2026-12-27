package top.kiespro.stdu.ui.misc

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import top.kiespro.stdu.data.local.AppSettings
import top.kiespro.stdu.data.model.MiscEntryId
import top.kiespro.stdu.data.news.*
import top.kiespro.stdu.ui.adaptive.LocalAdaptiveLayout
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.profile.LoadingHint
import top.kiespro.stdu.ui.profile.SettingsHint
import top.kiespro.stdu.ui.profile.SettingsSwitchItem
import top.kiespro.stdu.ui.theme.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NewsReminderControls(
    settings: AppSettings,
    onEnabled: (Boolean) -> Unit,
    onChannel: (JwcChannel, Boolean) -> Unit,
    channelPadding: PaddingValues = PaddingValues(start = 52.dp, end = 16.dp),
) {
    val enabled = settings.newsRemindersEnabled
    val hidden = settings.miscVisibilityOverrides[MiscEntryId.JWC_INFO.id] == false
    SettingsSwitchItem(
        title = "讯息待读提醒",
        icon = if (enabled) Icons.Outlined.Notifications else Icons.Outlined.NotificationsOff,
        subtitle = when {
            hidden -> "讯息入口已隐藏，恢复显示后提醒生效"
            enabled -> "按所选栏目统计，同一篇只计一次"
            else -> "关闭后仍可阅读，保留已读记录"
        },
        checked = enabled,
        onChange = onEnabled,
    )
    if (enabled) {
        FlowRow(
            Modifier.fillMaxWidth().padding(channelPadding).padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            JwcChannel.entries.forEach { channel ->
                val selected = channel.id !in settings.mutedNewsChannels
                FilterChip(
                    selected = selected,
                    onClick = { onChannel(channel, !selected) },
                    label = { Text(channel.title, fontSize = 12.sp) },
                    leadingIcon = {
                        if (selected) Icon(Icons.Outlined.Check, null, Modifier.size(15.dp))
                        else Spacer(Modifier.size(15.dp))
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = BrandGreenSoft,
                        selectedLabelColor = BrandAccentText,
                        selectedLeadingIconColor = BrandAccentText,
                    ),
                )
            }
        }
    }
}

@Composable
internal fun NewsReminderDialog(
    settings: AppSettings,
    onEnabled: (Boolean) -> Unit,
    onChannel: (JwcChannel, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SheetColor,
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                NewsReminderControls(settings, onEnabled, onChannel, channelPadding = PaddingValues(horizontal = 14.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("完成", color = BrandAccentText)
            }
        },
    )
}

@Composable
internal fun JwcNewsPanel(
    state: JwcState,
    reminderChannels: Set<JwcChannel>,
    onMarkRead: (List<String>) -> Unit,
    onRefresh: () -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf(JwcChannel.NEWS) }
    val lists = rememberSaveableStateHolder()
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(16.dp)).background(CardWhite).padding(4.dp).selectableGroup(),
        ) {
            JwcChannel.entries.forEach { channel ->
                val active = channel == selected
                val unread = if (channel in reminderChannels) state.feed.unreadCount(setOf(channel)) else 0
                Row(
                    Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
                        .then(if (active) Modifier.background(BrandGreenSoft) else Modifier)
                        .selectable(selected = active, role = Role.Tab) { selected = channel }
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        channel.title,
                        color = if (active) BrandAccentText else InkMid,
                        fontSize = 15.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        modifier = Modifier.weight(1f, fill = false),
                        textAlign = TextAlign.Center,
                    )
                    if (unread > 0) {
                        Text(unread.toString(), color = BrandAccentText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        lists.SaveableStateProvider(selected.id) {
            JwcChannelList(selected, state, selected in reminderChannels, onMarkRead, onRefresh)
        }
    }
}

@Composable
private fun JwcChannelList(
    channel: JwcChannel,
    state: JwcState,
    reminders: Boolean,
    onMarkRead: (List<String>) -> Unit,
    onRefresh: () -> Unit,
) {
    val feed = state.feed
    val entries = feed.items.filter { it.channel == channel }
    val count = feed.unreadCount(setOf(channel))
    var openedUrl by rememberSaveable(channel) { mutableStateOf<String?>(null) }
    val updated = remember(feed.fetchedAt) {
        Instant.ofEpochMilli(feed.fetchedAt).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
    }
    val bottom = LocalAdaptiveLayout.current.bottomBarInset +
        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(bottom = bottom),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (reminders && entries.isNotEmpty()) "教务处 · ${if (count > 0) "$count 条待读" else "全部已读"}"
                        else "石家庄铁道大学教务处",
                        fontSize = 14.sp, fontWeight = FontWeight.Medium, color = InkDark,
                    )
                    if (feed.fetchedAt > 0) {
                        Text("更新于 $updated", fontSize = 12.sp, color = InkGray)
                    }
                }
                if (reminders && count > 0) {
                    TextButton(onClick = { onMarkRead(entries.map { it.url }) }) {
                        Text("本栏全部已读", color = BrandAccentText, fontSize = 13.sp)
                    }
                }
            }
        }
        if (state.refreshing) {
            item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = BrandAccentText, trackColor = BrandGreenSoft) }
        }
        state.error?.let { error ->
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        SettingsHint(if (entries.isEmpty()) error else "$error，已保留本地内容", error = true)
                    }
                    TextButton(onClick = onRefresh, enabled = !state.refreshing) { Text("重试", color = BrandAccentText) }
                }
            }
        }
        if (entries.isEmpty() && !state.refreshing && state.error == null) {
            item { SettingsHint("本栏暂无讯息") }
        }
        items(entries, key = { it.url }) { item ->
            val unread = reminders && item.url !in feed.readUrls
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardWhite)
                    .liquidPress(haptic = HapticType.TAP) { openedUrl = item.url }
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    item.title,
                    fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (reminders && !unread) InkMid else InkDark,
                    fontSize = 16.sp, lineHeight = 23.sp,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (unread) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(BrandAccentText))
                        Text("待读", color = BrandAccentText, fontSize = 12.sp)
                    }
                    Text(item.date, color = InkGray, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(18.dp), tint = InkGray)
                }
            }
        }
        item { NewsLink("访问教务处首页", JWC_HOME) }
    }
    entries.firstOrNull { it.url == openedUrl }?.let { item ->
        NewsArticleSheet(
            item = item,
            cached = feed.articles[item.url],
            onRead = { if (item.url !in feed.readUrls) onMarkRead(listOf(item.url)) },
            onDismiss = { openedUrl = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewsArticleSheet(
    item: JwcItem,
    cached: JwcArticle?,
    onRead: () -> Unit,
    onDismiss: () -> Unit,
) {
    var article by remember(item.url, cached) { mutableStateOf(cached) }
    var failed by remember(item.url) { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    val markRead by rememberUpdatedState(onRead)
    LaunchedEffect(item.url, cached, retry) {
        failed = false
        if (article == null) {
            try {
                article = JwcClient.fetchArticle(item.url)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            }
        }
        if (article?.paragraphs?.isNotEmpty() == true || article?.links?.isNotEmpty() == true) markRead()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = SheetColor,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(item.title, color = InkDark, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 29.sp)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val date = article?.date?.ifBlank { null } ?: item.date
                Text("教务处  $date", color = InkGray, fontSize = 12.sp, modifier = Modifier.weight(1f))
                NewsLink("查看原文", item.url, onRead)
            }
            HorizontalDivider(thickness = 0.5.dp, color = Hairline)
            val content = article
            if (content != null) {
                if (content.hasMedia) SettingsHint("文中含图片、表格或其他媒体，完整排版请查看原文。")
                SelectionContainer {
                    Text(content.paragraphs.joinToString("\n\n"), fontSize = 16.sp, lineHeight = 26.sp, color = InkDark)
                }
                if (content.links.isNotEmpty()) {
                    HorizontalDivider(thickness = 0.5.dp, color = Hairline)
                    Text("附件与链接", color = InkMid, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    content.links.forEach { NewsLink(it.label, it.url) }
                }
            } else if (failed) {
                SettingsHint("正文加载失败，可重试或查看原文。", error = true)
                TextButton(onClick = { retry++ }) { Text("重新加载", color = BrandAccentText) }
            } else {
                LoadingHint("正在加载正文…")
            }
        }
    }
}

@Composable
private fun NewsLink(label: String, url: String, onOpened: () -> Unit = {}) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    Row(
        Modifier.clickable {
            runCatching { uriHandler.openUri(url) }.onSuccess { onOpened() }.onFailure {
                Toast.makeText(context, "无法打开链接，请检查浏览器", Toast.LENGTH_SHORT).show()
            }
        }.heightIn(min = 44.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(16.dp), tint = BrandAccentText)
        Text(label, fontSize = 14.sp, color = BrandAccentText)
    }
}

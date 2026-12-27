package top.kiespro.stdu.ui.community

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.kiespro.stdu.data.community.DirectMessageItem
import top.kiespro.stdu.data.community.FeedbackItem
import top.kiespro.stdu.data.community.GuestbookPost
import top.kiespro.stdu.ui.adaptive.AdaptivePair
import top.kiespro.stdu.ui.profile.DangerFg
import top.kiespro.stdu.ui.profile.LoadingHint
import top.kiespro.stdu.ui.profile.SettingsHint
import top.kiespro.stdu.ui.theme.*

@Composable
internal fun DirectMessagesPage(model: CommunityViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var copiedHint by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { model.loadMessages() }

    // 消息码与操作栏
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text("我的消息 ID", color = InkGray, fontSize = 11.sp)
                Text(
                    state.userId.ifBlank { "生成中…" },
                    color = InkDark,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            TextButton(
                enabled = state.userId.isNotBlank(),
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("stdu_user_id", state.userId))
                    copiedHint = true
                },
            ) {
                Icon(Icons.Outlined.ContentCopy, null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (copiedHint) "已复制" else "复制 ID", fontSize = 12.sp)
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = Hairline)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (state.unreadCount > 0) "${state.unreadCount} 条未读" else "全部消息已读",
                color = if (state.unreadCount > 0) DangerFg else InkGray,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f),
            )
            if (state.unreadCount > 0) {
                TextButton(onClick = model::markAllMessagesRead) {
                    Text("全部标为已读", fontSize = 12.sp)
                }
            }
            TextButton(enabled = !state.messagesLoading, onClick = model::loadMessages) {
                Text("刷新", fontSize = 12.sp)
            }
        }
    }

    if (state.messagesLoading && !state.messagesLoaded) {
        LoadingHint("正在获取消息…")
    }
    state.messagesError?.let { SettingsHint(it, error = true) }

    if (state.messagesLoaded && state.messages.isEmpty() && state.messagesError == null) {
        EmptyStateCard(
            icon = Icons.Outlined.MailOutline,
            title = "暂无定向消息",
            subtitle = "开发者给你的定向回复或全员通知会出现在这里。",
        )
    }

    state.messages.forEach { msg ->
        DirectMessageCard(msg = msg, onClick = { model.markMessageRead(msg.id) })
    }

    SettingsHint("定向消息由开发者后台下发，也可在提交「用户反馈」后于此查收回复；社区编号不关联学号。个人定向消息保留 180 天，平台公告另行管理。")
}

@Composable
private fun DirectMessageCard(msg: DirectMessageItem, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!msg.isRead) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(DangerFg))
            }
            PillBadge(
                text = if (msg.isBroadcast) "全员公告" else "定向消息",
                bg = if (msg.isBroadcast) BrandGreenSoft else Color(0x1A1B7F4B),
                fg = if (msg.isBroadcast) BrandAccentText else Color(0xFF1B7F4B),
            )
            Text(
                msg.title,
                color = InkDark,
                fontSize = 15.sp,
                fontWeight = if (msg.isRead) FontWeight.Medium else FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
        }
        SelectionContainer {
            Text(msg.content, color = InkMid, fontSize = 14.sp, lineHeight = 21.sp)
        }
        AdaptivePair(
            leading = { Text(shortTime(msg.createdAt), color = InkGray, fontSize = 11.sp) },
        ) {
            Text(
                if (msg.isRead) "已读" else "轻触标为已读",
                color = if (msg.isRead) InkGray else BrandAccentText,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
internal fun GuestbookPage(model: CommunityViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    var nickname by rememberSaveable { mutableStateOf("") }
    var nickInitialized by rememberSaveable { mutableStateOf(false) }
    var content by rememberSaveable { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<GuestbookPost?>(null) }
    var pendingReport by remember { mutableStateOf<GuestbookPost?>(null) }
    var reportReason by remember { mutableStateOf("垃圾广告或引流") }
    val reportReasons = remember { listOf("垃圾广告或引流", "辱骂或不雅内容", "泄露个人隐私", "其他违规内容") }

    LaunchedEffect(Unit) { model.loadGuestbook(reset = true) }
    LaunchedEffect(state.savedNickname) {
        if (!nickInitialized && state.savedNickname.isNotBlank()) {
            nickname = state.savedNickname
            nickInitialized = true
        }
    }

    // 发帖区
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("发表公开留言", color = InkDark, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(
            value = nickname,
            onValueChange = { if (it.length <= 20) nickname = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("昵称（留空显示「匿名同学」）", fontSize = 12.sp) },
            shape = RoundedCornerShape(12.dp),
        )
        OutlinedTextField(
            value = content,
            onValueChange = { if (it.length <= 500) content = it },
            modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
            minLines = 3,
            maxLines = 6,
            label = { Text("写下想说的话…", fontSize = 12.sp) },
            supportingText = {
                Text("${content.length} / 500", color = InkGray, fontSize = 11.sp)
            },
            shape = RoundedCornerShape(12.dp),
        )
        AdaptivePair(
            leading = {
                TextButton(enabled = !state.guestbookLoading, onClick = { model.loadGuestbook(reset = true) }) {
                    Icon(Icons.Outlined.Refresh, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("刷新列表", fontSize = 13.sp)
                }
            },
        ) {
            Button(
                enabled = !state.guestbookSubmitting && content.isNotBlank(),
                onClick = {
                    model.postGuestbook(nickname, content) {
                        content = ""
                    }
                },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = BrandGreen, contentColor = BrandOnColor),
            ) {
                if (state.guestbookSubmitting) {
                    CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp, color = BrandOnColor)
                    Spacer(Modifier.width(6.dp))
                }
                Text("发布留言", fontSize = 13.sp)
            }
        }
    }

    state.guestbookError?.let { SettingsHint(it, error = true) }
    state.guestbookHint?.let { SettingsHint(it, error = false) }

    if (state.guestbookLoading && !state.guestbookLoaded) {
        LoadingHint("正在加载留言…")
    }

    val visiblePosts = state.guestbookPosts.filter { post ->
        post.id !in state.hiddenPostIds &&
            (post.isAdmin || post.isMine ||
                ((post.authorKey.isBlank() || post.authorKey !in state.blockedAuthors) &&
                    post.nickname.trim() !in state.blockedNicknames))
    }
    val hasModerationFilters = state.hiddenPostIds.isNotEmpty() || state.blockedAuthors.isNotEmpty() || state.blockedNicknames.isNotEmpty()
    if (hasModerationFilters) {
        val blockedCount = state.blockedAuthors.size + state.blockedNicknames.size
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(CardWhite)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "已本地隐藏 ${state.hiddenPostIds.size} 条留言 / 拉黑 $blockedCount 位用户",
                color = InkGray,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { model.clearGuestbookFilters() }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("恢复显示", fontSize = 12.sp)
            }
        }
    }

    if (state.guestbookLoaded && visiblePosts.isEmpty() && state.guestbookError == null) {
        EmptyStateCard(
            icon = Icons.Outlined.Forum,
            title = "还没有留言",
            subtitle = "快来发表第一条留言吧！支持匿名或自定义昵称。",
        )
    }

    visiblePosts.forEach { post ->
        GuestbookPostCard(
            post = post,
            onDelete = if (post.isMine) ({ pendingDelete = post }) else null,
            onReport = if (!post.isMine && !post.isAdmin) ({
                reportReason = reportReasons.first()
                pendingReport = post
            }) else null,
            onHide = if (!post.isMine && !post.isAdmin) ({ model.hideGuestbookPost(post.id) }) else null,
            onBlockUser = if (!post.isMine && !post.isAdmin && (post.authorKey.isNotBlank() || post.nickname.isNotBlank())) ({
                model.blockGuestbookUser(post)
            }) else null,
        )
    }

    SettingsHint("留言经过服务器违规词与链接过滤。发现违规内容可直接点击右上角菜单举报或拉黑该用户，开发者将在 24 小时内核查处理（联系邮箱：1511936608@qq.com）。")

    if (state.guestbookHasMore) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            TextButton(
                enabled = !state.guestbookLoadingMore,
                onClick = { model.loadGuestbook(reset = false) },
            ) {
                if (state.guestbookLoadingMore) {
                    CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp, color = BrandGreen)
                    Spacer(Modifier.width(6.dp))
                }
                Text("加载更多留言", fontSize = 13.sp)
            }
        }
    }

    pendingReport?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingReport = null },
            title = { Text("举报不当留言") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "提交后将立即为你隐藏该留言，开发者将在 24 小时内核查处理。",
                        color = InkGray,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                    reportReasons.forEach { reason ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { reportReason = reason }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = reportReason == reason, onClick = { reportReason = reason })
                            Spacer(Modifier.width(6.dp))
                            Text(reason, color = InkDark, fontSize = 14.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingReport = null
                    model.reportGuestbookPost(target, reportReason)
                }) { Text("提交举报", color = DangerFg) }
            },
            dismissButton = {
                TextButton(onClick = { pendingReport = null }) { Text("取消") }
            },
            containerColor = CardWhite,
        )
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除这条留言？") },
            text = { Text(target.content.take(80)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    model.deleteMyGuestbookPost(target.id)
                }) { Text("删除", color = DangerFg) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            },
            containerColor = CardWhite,
        )
    }
}

@Composable
private fun GuestbookPostCard(
    post: GuestbookPost,
    onDelete: (() -> Unit)?,
    onReport: (() -> Unit)? = null,
    onHide: (() -> Unit)? = null,
    onBlockUser: (() -> Unit)? = null,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(if (post.isAdmin) BrandGreen else BrandGreenSoft),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    post.nickname.trim().take(1).ifBlank { "匿" },
                    color = if (post.isAdmin) BrandOnColor else BrandAccentText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Column(Modifier.weight(1f)) {
                FlowRow(
                    itemVerticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(post.nickname, color = InkDark, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    if (post.isAdmin) {
                        PillBadge("应用管理员", BrandGreenSoft, BrandAccentText)
                    }
                    if (post.isPinned) {
                        PillBadge("置顶", Color(0x1AD97706), Color(0xFFB45309))
                    }
                    if (post.isMine) {
                        PillBadge("我", Color(0x146E6E73), InkGray)
                    }
                }
                Text(shortTime(post.createdAt), color = InkGray, fontSize = 11.sp)
            }
            if (onDelete != null) {
                TextButton(onClick = onDelete, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                    Text("删除", color = DangerFg, fontSize = 12.sp)
                }
            } else if (onReport != null || onHide != null) {
                Box {
                    IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "举报或屏蔽", tint = InkGray, modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        if (onReport != null) {
                            DropdownMenuItem(
                                text = { Text("举报这条留言", color = DangerFg) },
                                onClick = { menuExpanded = false; onReport() },
                            )
                        }
                        if (onHide != null) {
                            DropdownMenuItem(
                                text = { Text("隐藏这条留言") },
                                onClick = { menuExpanded = false; onHide() },
                            )
                        }
                        if (onBlockUser != null) {
                            DropdownMenuItem(
                                text = { Text("拉黑该用户", color = DangerFg) },
                                onClick = { menuExpanded = false; onBlockUser() },
                            )
                        }
                    }
                }
            }
        }
        SelectionContainer {
            Text(post.content, color = InkDark, fontSize = 14.sp, lineHeight = 21.sp)
        }
    }
}

@Composable
internal fun FeedbackPage(model: CommunityViewModel, defaultCampusId: String, uxOptIn: Boolean) {
    val state by model.state.collectAsStateWithLifecycle()
    val defaultCampus = if (defaultCampusId == top.kiespro.stdu.data.model.CAMPUS_BENBU) "benbu" else "longshan"
    var campus by rememberSaveable(defaultCampus) { mutableStateOf(defaultCampus) }
    var category by rememberSaveable { mutableStateOf("suggestion") }
    var content by rememberSaveable { mutableStateOf("") }
    var contact by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(Unit) { model.loadMyFeedbacks() }

    val campuses = listOf(
        "longshan" to "龙山校区",
        "benbu" to "本部校区",
    )
    val categories = listOf(
        "bug" to "问题反馈",
        "suggestion" to "功能建议",
        "other" to "其他",
    )

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("所在校区", color = InkDark, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            campuses.forEach { (key, label) ->
                FilterChip(
                    selected = campus == key,
                    onClick = { campus = key },
                    label = { Text(label, fontSize = 13.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = BrandGreenSoft,
                        selectedLabelColor = BrandAccentText,
                    ),
                )
            }
        }
        Text("反馈类型", color = InkDark, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            categories.forEach { (key, label) ->
                val selected = category == key
                FilterChip(
                    selected = selected,
                    onClick = { category = key },
                    label = { Text(label, fontSize = 13.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = BrandGreenSoft,
                        selectedLabelColor = BrandAccentText,
                    ),
                )
            }
        }
        OutlinedTextField(
            value = content,
            onValueChange = { if (it.length <= 1000) content = it },
            modifier = Modifier.fillMaxWidth().heightIn(min = 116.dp),
            minLines = 4,
            maxLines = 8,
            label = { Text("请描述遇到的问题或想要的功能…", fontSize = 12.sp) },
            supportingText = {
                Text(
                    if (uxOptIn) "${content.length} / 1000（已开启改进计划，将附带版本号与机型，不含学号密码）"
                    else "${content.length} / 1000（未开启改进计划，附带社区编号、校区和版本号，不附带机型与系统信息）",
                    color = InkGray,
                    fontSize = 11.sp,
                )
            },
            shape = RoundedCornerShape(12.dp),
        )
        OutlinedTextField(
            value = contact,
            onValueChange = { if (it.length <= 80) contact = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("联系方式（选填）", fontSize = 12.sp) },
            placeholder = { Text("QQ / 微信 / 邮箱，不填也可直接提交", fontSize = 12.sp, color = InkGray) },
            shape = RoundedCornerShape(12.dp),
        )
        Text("请将联系方式单独填在这里。反馈关闭满 30 天清除本栏，满 180 天删除反馈及回复。", color = InkGray, fontSize = 12.sp)
        Button(
            onClick = {
                model.submitFeedback(campus, category, content, contact) {
                    content = ""
                }
            },
            enabled = !state.feedbackSubmitting && content.trim().length >= 3,
            modifier = Modifier.fillMaxWidth().height(44.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = BrandGreen, contentColor = BrandOnColor),
        ) {
            if (state.feedbackSubmitting) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = BrandOnColor)
                Spacer(Modifier.width(8.dp))
            }
            Text("提交反馈", fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
    }

    state.feedbackHint?.let { SettingsHint(it, error = state.feedbackHintError) }

    if (state.feedbacksLoading && !state.feedbacksLoaded) {
        LoadingHint("正在读取历史反馈…")
    }

    if (state.feedbacks.isNotEmpty()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("我的反馈记录 (${state.feedbacks.size})", color = InkGray, fontSize = 13.sp, modifier = Modifier.weight(1f))
            TextButton(enabled = !state.feedbacksLoading, onClick = model::loadMyFeedbacks) {
                Text("刷新", fontSize = 12.sp)
            }
        }
        state.feedbacks.forEach { fb -> FeedbackHistoryCard(fb) }
    }
}

@Composable
private fun FeedbackHistoryCard(fb: FeedbackItem) {
    val campusLabel = if (fb.campus == "benbu") "本部校区" else "龙山校区"
    val catLabel = when (fb.category) {
        "bug" -> "问题反馈"
        "suggestion" -> "功能建议"
        else -> "其他"
    }
    val (statusLabel, statusBg, statusFg) = when (fb.status) {
        "replied" -> Triple("已回复", Color(0x1A1B7F4B), Color(0xFF1B7F4B))
        "closed" -> Triple("已关闭", Color(0x146E6E73), InkGray)
        else -> Triple("待处理", BrandGreenSoft, BrandAccentText)
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PillBadge(campusLabel, Color(0x146E6E73), InkMid)
            PillBadge(catLabel, BrandGreenSoft, BrandAccentText)
            PillBadge(statusLabel, statusBg, statusFg)
            Spacer(Modifier.weight(1f))
            Text(shortTime(fb.createdAt), color = InkGray, fontSize = 11.sp)
        }
        Text(fb.content, color = InkDark, fontSize = 14.sp, lineHeight = 20.sp)
        if (!fb.adminReply.isNullOrBlank()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(BrandGreenSoft)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "开发者回复${fb.repliedAt?.let { " · ${shortTime(it)}" }.orEmpty()}",
                    color = BrandAccentText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                SelectionContainer {
                    Text(fb.adminReply, color = InkDark, fontSize = 13.sp, lineHeight = 19.sp)
                }
            }
        }
    }
}

@Composable
private fun EmptyStateCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .padding(vertical = 28.dp, horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, tint = InkGray, modifier = Modifier.size(32.dp))
        Text(title, color = InkDark, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(subtitle, color = InkGray, fontSize = 12.sp, lineHeight = 18.sp)
    }
}

@Composable
private fun PillBadge(text: String, bg: Color, fg: Color) {
    Text(
        text,
        color = fg,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

private fun shortTime(raw: String): String {
    val t = raw.trim()
    return if (t.length >= 16) t.substring(5, 16) else t
}

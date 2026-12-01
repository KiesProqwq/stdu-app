package top.kiespro.stdu.ui.xuexitong

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.kiespro.stdu.data.xuexitong.NoticeFormat
import top.kiespro.stdu.ui.profile.SettingsHint
import top.kiespro.stdu.ui.profile.SettingsItem
import top.kiespro.stdu.ui.profile.SettingsSection
import top.kiespro.stdu.ui.profile.SettingsSwitchItem
import top.kiespro.stdu.ui.profile.SettingsValue
import top.kiespro.stdu.ui.profile.maskAccount
import top.kiespro.stdu.ui.theme.BrandGreen
import top.kiespro.stdu.ui.theme.InkDark
import top.kiespro.stdu.ui.theme.InkGray
import top.kiespro.stdu.ui.water.LifeCard

@Composable
internal fun XuexitongLogin(
    state: XuexitongUiState,
    model: XuexitongViewModel,
    showHeading: Boolean = true,
    submitLabel: String = "登录学习通",
) {
    var showPassword by rememberSaveable { mutableStateOf(false) }
    var showWebLogin by rememberSaveable { mutableStateOf(false) }
    LifeCard {
        if (showHeading) {
            Text("连接学习通", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = InkDark)
            Spacer(Modifier.height(6.dp))
            Text("自动汇总课程作业、签到与课程公告", color = InkGray, fontSize = 12.sp)
            Spacer(Modifier.height(20.dp))
        }
        OutlinedTextField(
            value = state.loginAccount,
            onValueChange = model::account,
            label = { Text("学习通手机号 / 账号") },
            singleLine = true,
            enabled = !state.busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = state.loginPassword,
            onValueChange = model::password,
            label = { Text("密码") },
            singleLine = true,
            enabled = !state.busy,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { showPassword = !showPassword }) {
                    Icon(
                        if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        if (showPassword) "隐藏密码" else "显示密码",
                        tint = InkGray,
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = model::login,
            enabled = !state.busy && state.loginAccount.isNotBlank() && state.loginPassword.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = BrandGreen, contentColor = Color.White),
        ) {
            if (state.busy) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
            } else {
                Text(submitLabel, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = { showWebLogin = true },
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth().height(46.dp),
            shape = RoundedCornerShape(14.dp),
        ) {
            Text(
                "改用网页登录（支持扫码 / 短信验证码）",
                color = NoticeBlue,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "仅读取通知与课程作业，不执行签到或提交作业。凭据与会话经系统密钥加密后保存在本机。",
            color = InkGray,
            fontSize = 11.sp,
            lineHeight = 17.sp,
        )
    }

    if (showWebLogin) {
        XuexitongWebLoginDialog(
            onDismiss = { showWebLogin = false },
            onConfirmCookies = model::loginWithWebCookies,
        )
    }
}

@Composable
internal fun XuexitongNotificationPermissionEffect(model: XuexitongViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) model.setNotifyEnabled(true) else model.notifyPermissionDenied()
    }
    LaunchedEffect(state.loggedIn, state.sessionExpired, state.notifyEnabled) {
        if (!state.loggedIn || state.sessionExpired || !state.notifyEnabled) return@LaunchedEffect
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@LaunchedEffect
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@Composable
internal fun XuexitongAccountPage(state: XuexitongUiState, model: XuexitongViewModel) {
    if (state.loggedIn && !state.sessionExpired) {
        val accountLabel = when {
            state.phone.isNotBlank() -> maskAccount(state.phone)
            state.webLogin -> "网页 / 扫码登录"
            else -> "已连接"
        }
        val homeworkSummary = when {
            state.homeworkBusy -> "同步中…"
            state.courses.isEmpty() -> "尚未同步"
            else -> "${state.courses.size} 门课程 · ${state.homeworks.size} 项作业"
        }
        SettingsSection {
            SettingsValue("账号", accountLabel)
            SettingsValue("登录方式", if (state.webLogin) "网页登录" else "密码登录")
            SettingsValue("课程与作业", homeworkSummary)
            SettingsValue("最近抓取", NoticeFormat.fetchAge(state.lastFetchAt))
            SettingsItem(
                "立即刷新通知与作业",
                Icons.Outlined.Refresh,
                value = if (state.busy || state.homeworkBusy) "抓取中" else null,
                enabled = !state.busy && !state.homeworkBusy,
            ) { model.refresh() }
        }
        SettingsSection("通知") {
            SettingsSwitchItem(
                title = "后台通知",
                icon = Icons.Outlined.Notifications,
                subtitle = "每 ${top.kiespro.stdu.data.xuexitong.XuexitongNoticeScheduler.PERIOD_MINUTES} 分钟检查新通知",
                checked = state.notifyEnabled,
                onChange = model::setNotifyEnabled,
            )
        }
        SettingsHint("已读状态仅保存在本机；通知内容只来自学习通通知中心，不含私信。")
        SettingsSection(danger = true) {
            SettingsItem(
                "退出学习通账户",
                Icons.AutoMirrored.Outlined.Logout,
                enabled = !state.busy,
                danger = true,
            ) { model.logout() }
        }
    } else {
        if (state.sessionExpired) {
            SettingsHint("学习通登录已失效，请重新输入密码或改用网页登录。", error = true)
        }
        XuexitongLogin(
            state = state,
            model = model,
            submitLabel = if (state.sessionExpired) "重新登录学习通" else "登录学习通",
        )
        if (state.loggedIn) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                Text(
                    "退出学习通账户",
                    color = NoticeMeta,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clickable(enabled = !state.busy) { model.logout() }
                        .padding(8.dp),
                )
            }
        }
    }
    state.message?.let { SettingsHint(it, state.error) }
}

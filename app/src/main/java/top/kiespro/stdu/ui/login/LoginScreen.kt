package top.kiespro.stdu.ui.login

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.kiespro.stdu.ui.MainViewModel
import top.kiespro.stdu.ui.adaptive.AdaptiveCenteredContainer
import top.kiespro.stdu.ui.adaptive.LocalAdaptiveLayout
import top.kiespro.stdu.ui.adaptive.WindowWidthClass
import top.kiespro.stdu.ui.theme.*

@Composable
fun LoginScreen(viewModel: MainViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val adaptive = LocalAdaptiveLayout.current
    val isWide = adaptive.widthClass != WindowWidthClass.Compact
    val scrollModifier = Modifier
        .fillMaxSize()
        .statusBarsPadding()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 26.dp)

    Box(
        Modifier
            .fillMaxSize()
            .background(top.kiespro.stdu.ui.theme.SageBg)
    ) {
        if (isWide) {
            Box(
                modifier = scrollModifier
                    .displayCutoutPadding()
                    .navigationBarsPadding(),
            ) {
                AdaptiveCenteredContainer(maxWidth = 520.dp) {
                    LoginScreenContent(
                        viewModel = viewModel,
                        loginBusy = state.loginBusy,
                        topSpacer = if (adaptive.isCompactHeight) 24.dp else 64.dp,
                    )
                }
            }
        } else {
            LoginScreenContent(
                viewModel = viewModel,
                loginBusy = state.loginBusy,
                topSpacer = 64.dp,
                modifier = scrollModifier,
            )
        }
    }
}

@Composable
private fun LoginScreenContent(
    viewModel: MainViewModel,
    loginBusy: Boolean,
    topSpacer: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Spacer(Modifier.height(topSpacer))

        // 品牌区
        Box(
            Modifier.size(64.dp).clip(CircleShape).background(BrandGreenSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.CalendarMonth,
                contentDescription = null,
                tint = BrandIcon,
                modifier = Modifier.size(30.dp),
            )
        }
        Spacer(Modifier.height(14.dp))
        Text("铁大通", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = InkDark)
        Text("登录石家庄铁道大学统一身份认证，同步你的课表", fontSize = 13.sp, color = InkMid)
        Spacer(Modifier.height(26.dp))

        Text("第三方非官方应用 · KiesPro 独立开发", fontSize = 13.sp, color = InkMid)
        TeachingLoginForm(viewModel)

        Spacer(Modifier.height(18.dp))
        Text(
            "账号密码由本机直连学校官方认证系统（*.stdu.edu.cn），不经过开发者服务器中转；\n不勾选「记住密码」或使用网页/扫码登录时，本机仅保存登录会话",
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = InkGray,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        top.kiespro.stdu.ui.profile.LegalLinks()
        TextButton(
            onClick = { viewModel.reopenWelcome() },
            enabled = !loginBusy,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        ) {
            Text("欢迎与初次设置", fontSize = 12.sp, color = InkMid)
        }
    }
}

@Composable
internal fun TeachingLoginForm(viewModel: MainViewModel, submitLabel: String = "登录") {
    val state by viewModel.state.collectAsStateWithLifecycle()

    var account by rememberSaveable { mutableStateOf(state.settings.account) }
    var password by rememberSaveable { mutableStateOf("") }
    var showPassword by rememberSaveable { mutableStateOf(false) }
    var remember by rememberSaveable { mutableStateOf(false) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var baseUrl by rememberSaveable { mutableStateOf(state.settings.baseUrl) }
    var showWebLogin by rememberSaveable { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(CardWhite)
            .padding(20.dp)
    ) {
        FieldLabel("学号")
        OutlinedTextField(
            value = account,
            onValueChange = { account = it },
            placeholder = { Text("请输入学号", color = InkGray) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            modifier = Modifier.fillMaxWidth(),
            colors = focusColors(),
        )

        Spacer(Modifier.height(14.dp))
        FieldLabel("密码")
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            placeholder = { Text("请输入统一身份认证密码", color = InkGray) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                Icon(
                    if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    contentDescription = "显示/隐藏密码",
                    tint = InkGray,
                    modifier = Modifier
                        .size(20.dp)
                        .clickable { showPassword = !showPassword },
                )
            },
            modifier = Modifier.fillMaxWidth(),
            colors = focusColors(),
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { remember = !remember }
                .padding(top = 4.dp),
        ) {
            Checkbox(
                checked = remember,
                onCheckedChange = { remember = it },
                colors = CheckboxDefaults.colors(
                    checkedColor = BrandGreen,
                    checkmarkColor = BrandOnColor,
                    uncheckedColor = InkGray,
                ),
            )
            Text("在本机加密记住密码以便自动重连（不勾选仅保存会话）", fontSize = 13.sp, color = InkMid)
        }

        TextButton(onClick = { advanced = !advanced }) {
            Text(
                if (advanced) "收起服务器设置" else "服务器设置",
                fontSize = 12.sp,
                color = InkGray,
            )
        }
        AnimatedVisibility(visible = advanced) {
            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                label = { Text("教务系统地址", fontSize = 12.sp, color = InkMid) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = focusColors(),
            )
        }

        Spacer(Modifier.height(14.dp))

        Button(
            onClick = {
                viewModel.login(account.trim(), password, baseUrl.trim(), remember)
            },
            enabled = !state.loginBusy,
            shape = RoundedCornerShape(24.dp),
            colors = ButtonDefaults.buttonColors(containerColor = BrandGreen, contentColor = BrandOnColor),
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) {
            if (state.loginBusy) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                Text(submitLabel, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        state.loginError?.let { message ->
            val errBg = if (IsDark) Color(0xFF3A1F21) else Color(0xFFFDECEC)
            val errFg = if (IsDark) Color(0xFFFFB4AB) else Color(0xFFB3261E)
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(errBg)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    message,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Medium,
                    color = errFg,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // 其他登录方式（外网/流量通用）
        Spacer(Modifier.height(18.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HorizontalDivider(Modifier.weight(1f), thickness = 0.5.dp, color = Hairline)
            Text("其他登录方式", fontSize = 11.sp, color = InkGray)
            HorizontalDivider(Modifier.weight(1f), thickness = 0.5.dp, color = Hairline)
        }
        Spacer(Modifier.height(12.dp))
        val altBtnBg = if (IsDark) Color(0xFF252832) else Color(0xFFF2F5FA)
        Row(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(altBtnBg)
                .clickable(enabled = !state.loginBusy) { showWebLogin = true }
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(Icons.Outlined.Language, null, tint = BrandIcon, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                "网页 / 短信 / WebVPN 登录",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = InkDark,
                maxLines = 1,
            )
        }
    }

    if (showWebLogin) {
        StduWebLoginDialog(
            onDismiss = { showWebLogin = false },
            onConfirmCookies = { cookies ->
                viewModel.completeWebViewLogin(cookies, baseUrl.trim(), syncAfter = true)
            },
        )
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(
        text,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = InkMid,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

@Composable
private fun focusColors() = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
    focusedTextColor = InkDark,
    unfocusedTextColor = InkDark,
    focusedBorderColor = BrandAccentText,
    unfocusedBorderColor = Hairline,
    cursorColor = BrandAccentText,
    unfocusedContainerColor = CardWhite,
    focusedContainerColor = CardWhite,
    focusedPlaceholderColor = InkGray,
    unfocusedPlaceholderColor = InkGray,
    focusedLabelColor = BrandAccentText,
    unfocusedLabelColor = InkMid,
)

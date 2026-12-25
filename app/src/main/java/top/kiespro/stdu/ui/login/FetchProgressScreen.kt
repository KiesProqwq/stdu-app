package top.kiespro.stdu.ui.login

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.kiespro.stdu.ui.adaptive.AdaptiveCenteredContainer
import top.kiespro.stdu.ui.adaptive.LocalAdaptiveLayout
import top.kiespro.stdu.ui.adaptive.WindowWidthClass
import top.kiespro.stdu.ui.theme.*

/**
 * 登录后的首次课表获取进度页：进度条 + 实时日志，获取完成才进入主界面。
 * 失败时停留本页，提供「重试」与「跳过（用缓存进入）」。
 */
@Composable
fun FetchProgressScreen(
    logs: List<String>,
    failed: Boolean,
    onRetry: () -> Unit,
    onSkip: () -> Unit,
) {
    // 日志区自动滚到最底部（最新一条始终可见）
    val logScroll = rememberScrollState()
    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) logScroll.animateScrollTo(logScroll.maxValue)
    }

    val errorBg = if (IsDark) Color(0xFF3A1F21) else Color(0xFFFDECEC)
    val errorFg = if (IsDark) Color(0xFFFF9B96) else Color(0xFFC62828)
    val trackColor = if (IsDark) Color(0xFF2B2E36) else Color(0xFFE4E8F0)
    val logBoxBg = if (IsDark) Color(0xFF14161B) else Color(0xFFF2F4F8)
    val logPrimary = if (IsDark) Color(0xFFF2F4F8) else Color(0xFF1D1D1F)
    val logSecondary = if (IsDark) Color(0xFFAAB2C0) else Color(0xFF5A6172)

    val isWide = LocalAdaptiveLayout.current.widthClass != WindowWidthClass.Compact

    Box(
        Modifier
            .fillMaxSize()
            .background(SageBg)
            .statusBarsPadding()
            .then(if (isWide) Modifier.displayCutoutPadding().navigationBarsPadding() else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        val cardContent: @Composable () -> Unit = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 26.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(CardWhite)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (failed) {
                    Box(
                        Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(errorBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.ErrorOutline,
                            contentDescription = null,
                            tint = errorFg,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("课表获取失败", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = InkDark)
                    Text("请检查网络与账号密码后重试", fontSize = 13.sp, color = InkMid)
                } else {
                    Box(
                        Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(BrandGreenSoft),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.CloudDownload,
                            contentDescription = null,
                            tint = BrandIcon,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("正在获取课表", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = InkDark)
                    Text("正在从教务系统同步最新课表，请稍候", fontSize = 13.sp, color = InkMid)
                }

                Spacer(Modifier.height(18.dp))
                if (!failed) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = BrandGreen,
                        trackColor = trackColor,
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { 1f },
                        modifier = Modifier.fillMaxWidth(),
                        color = errorFg,
                        trackColor = trackColor,
                    )
                }

                // 实时日志（最新在底部，自动滚动）
                Spacer(Modifier.height(14.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(logBoxBg)
                        .verticalScroll(logScroll)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .height(132.dp),
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    val shown = remember(logs) { logs.takeLast(8) }
                    shown.forEachIndexed { i, line ->
                        val isLast = i == shown.lastIndex
                        Text(
                            line,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            fontFamily = FontFamily.Monospace,
                            color = when {
                                failed && isLast -> errorFg
                                isLast -> logPrimary
                                else -> logSecondary
                            },
                            fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                }

                if (failed) {
                    Spacer(Modifier.height(20.dp))
                    Row(Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = onSkip,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Text("跳过进入", color = InkDark)
                        }
                        Spacer(Modifier.size(12.dp))
                        Button(
                            onClick = onRetry,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = BrandGreen, contentColor = BrandOnColor),
                        ) {
                            Text("重试")
                        }
                    }
                } else {
                    Spacer(Modifier.height(16.dp))
                    CircularProgressIndicator(
                        color = BrandAccentText,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
        if (isWide) {
            AdaptiveCenteredContainer(maxWidth = 520.dp) { cardContent() }
        } else {
            cardContent()
        }
    }
}

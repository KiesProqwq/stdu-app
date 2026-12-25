package top.kiespro.stdu.ui.campusnet

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.WifiFind
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import top.kiespro.stdu.ui.glass.GlassElevation
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidGlassSurface
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.theme.BrandGreen
import top.kiespro.stdu.ui.theme.BrandOnColor
import top.kiespro.stdu.ui.theme.GlassEdge
import top.kiespro.stdu.ui.theme.InkDark
import top.kiespro.stdu.ui.theme.InkGray
import top.kiespro.stdu.ui.theme.InkMid
import top.kiespro.stdu.ui.theme.IsDark
import top.kiespro.stdu.ui.theme.SheetColor

private val AmberAccentLight = Color(0xFFD97706)
private val AmberAccentDark = Color(0xFFFBBF24)
private val AmberSoftLight = Color(0x1FF59E0B)
private val AmberSoftDark = Color(0x2EF59E0B)

/**
 * 全局顶部非侵入式校园网待认证玻璃横幅：
 * 仅在 ON_RESUME 轻量探测到 Wi-Fi 处于 Captive Portal 且本会话未关闭时展示。
 */
@Composable
fun CampusNetBanner(
    visible: Boolean,
    busy: Boolean,
    needsManualHandling: Boolean,
    message: String?,
    backdrop: Backdrop?,
    onPrimaryAction: () -> Unit,
    onOpenPanel: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val amberAccent = if (IsDark) AmberAccentDark else AmberAccentLight
    val amberSoft = if (IsDark) AmberSoftDark else AmberSoftLight
    val bannerShape = RoundedCornerShape(18.dp)
    val surfaceModifier = if (backdrop != null) {
        Modifier.liquidGlassSurface(
            backdrop = backdrop,
            elevation = GlassElevation.Elevated,
            corner = 18.dp,
            shadowAlpha = if (IsDark) 0.24f else 0.12f,
        )
    } else {
        Modifier
            .clip(bannerShape)
            .background(SheetColor)
            .border(BorderStroke(1.dp, GlassEdge), bannerShape)
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically { -it } + fadeIn(),
        exit = slideOutVertically { -it } + fadeOut(),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .then(surfaceModifier)
                .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(amberSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.WifiFind,
                    contentDescription = null,
                    tint = amberAccent,
                    modifier = Modifier.size(19.dp),
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(enabled = !busy, onClick = onOpenPanel),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = if (busy) "正在认证校园网…" else "校园网待认证 · 一键登录",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkDark,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subText = when {
                    !message.isNullOrBlank() -> message
                    needsManualHandling -> "凭据待确认，点此前往校园网认证"
                    else -> "检测到校园 Wi-Fi 需认证，点右侧直接联网"
                }
                Text(
                    text = subText,
                    fontSize = 11.sp,
                    color = if (!message.isNullOrBlank()) amberAccent else InkMid,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(BrandGreen)
                    .liquidPress(
                        enabled = !busy,
                        pressedScale = 0.94f,
                        haptic = HapticType.CONFIRM,
                        onClick = onPrimaryAction,
                    )
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = BrandOnColor,
                    )
                } else {
                    Text(
                        text = if (needsManualHandling) "去处理" else "认证",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = BrandOnColor,
                    )
                }
            }

            Spacer(Modifier.width(2.dp))

            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .liquidPress(
                        pressedScale = 0.9f,
                        haptic = HapticType.TAP,
                        onClick = onDismiss,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "关闭校园网认证提示",
                    tint = InkGray,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

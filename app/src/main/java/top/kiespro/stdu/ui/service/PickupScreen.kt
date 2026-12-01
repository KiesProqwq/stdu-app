package top.kiespro.stdu.ui.service

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.AddToHomeScreen
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.kiespro.stdu.ui.misc.PickupDestination
import top.kiespro.stdu.ui.misc.PickupLauncher
import top.kiespro.stdu.ui.theme.*
import top.kiespro.stdu.ui.water.LifeCard
import top.kiespro.stdu.ui.water.LifeHeader
import top.kiespro.stdu.ui.water.LifePage
import top.kiespro.stdu.ui.water.LifeTheme
import top.kiespro.stdu.ui.water.ServiceKind

/**
 * 校园快递取件页：
 * - 第一眼焦点位置突出「拼多多身份码」，支持一键直达、待取列表与桌面快捷方式；
 * - 次级紧凑卡片提供淘宝身份码及快捷方式。
 */
@Composable
fun PickupScreen(embedded: Boolean = false) {
    val context = LocalContext.current
    val pickupKind = ServiceKind.Pickup
    val pillBg = if (IsDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f)

    LifeTheme(pickupKind) {
        LifePage(embedded = embedded) {
            if (!embedded) LifeHeader("快递", "驿站取件身份码直达", Icons.Outlined.LocalShipping, pickupKind)

            // 第一眼主视觉：拼多多取件身份码（高频主入口）
            LifeCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(pickupKind.soft),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.QrCode2,
                            contentDescription = null,
                            tint = pickupKind.ink,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "拼多多身份码",
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold,
                                color = InkDark,
                            )
                            Text(
                                text = "常用",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = pickupKind.ink,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(pickupKind.soft)
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                        Text(
                            text = "直达多多买菜驿站取件码，扫码即出库",
                            fontSize = 12.sp,
                            color = InkGray,
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))

                Button(
                    onClick = { PickupLauncher.open(context, PickupDestination.PINDUODUO_ID_CODE) },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = pickupKind.action,
                        contentColor = Color.White,
                    ),
                ) {
                    Icon(Icons.Outlined.QrCode2, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("立即打开拼多多身份码", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FilledTonalButton(
                        onClick = { PickupLauncher.open(context, PickupDestination.PINDUODUO_PENDING) },
                        modifier = Modifier.weight(1f).height(42.dp),
                        shape = RoundedCornerShape(13.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = pillBg,
                            contentColor = InkDark,
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Icon(Icons.Outlined.LocalShipping, null, Modifier.size(16.dp), tint = pickupKind.ink)
                        Spacer(Modifier.width(6.dp))
                        Text("待取快递", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                    FilledTonalButton(
                        onClick = { PickupLauncher.pinShortcut(context, PickupDestination.PINDUODUO_ID_CODE) },
                        modifier = Modifier.weight(1f).height(42.dp),
                        shape = RoundedCornerShape(13.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = pillBg,
                            contentColor = InkDark,
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.AddToHomeScreen, null, Modifier.size(16.dp), tint = pickupKind.ink)
                        Spacer(Modifier.width(6.dp))
                        Text("添加到桌面", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            // 其他快递平台（紧凑行卡片）
            Text(
                text = "其他平台",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = InkMid,
                modifier = Modifier.padding(horizontal = 2.dp),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(CardWhite)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (IsDark) Color(0xFF3A2B1D) else Color(0xFFFFF2E6)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.QrCode2,
                        contentDescription = null,
                        tint = if (IsDark) Color(0xFFFFBE82) else Color(0xFFE86A17),
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("淘宝身份码", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = InkDark)
                    Text("直达淘宝取件身份码", fontSize = 12.sp, color = InkGray)
                }
                IconButton(
                    onClick = { PickupLauncher.pinShortcut(context, PickupDestination.TAOBAO_ID_CODE) },
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.AddToHomeScreen,
                        contentDescription = "添加淘宝身份码到桌面",
                        tint = InkGray,
                        modifier = Modifier.size(20.dp),
                    )
                }
                FilledTonalButton(
                    onClick = { PickupLauncher.open(context, PickupDestination.TAOBAO_ID_CODE) },
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = pillBg,
                        contentColor = InkDark,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp),
                ) {
                    Text("打开", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            Text(
                text = "添加桌面快捷方式后，取件时无需打开铁大通即可一步亮码；若无法创建，请在系统设置中开启铁大通的「桌面快捷方式」权限。",
                fontSize = 12.sp,
                color = InkGray,
                lineHeight = 18.sp,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

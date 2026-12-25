package top.kiespro.stdu.ui.service

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocalLaundryService
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.kiespro.stdu.ui.adaptive.AdaptiveCenteredContainer
import top.kiespro.stdu.ui.adaptive.LocalAdaptiveLayout
import top.kiespro.stdu.ui.glass.AppSprings
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidPress
import top.kiespro.stdu.ui.laundry.LaundryScreen
import top.kiespro.stdu.ui.laundry.LaundryViewModel
import top.kiespro.stdu.ui.theme.*
import top.kiespro.stdu.ui.water.ServiceKind
import top.kiespro.stdu.ui.water.WaterScreen
import top.kiespro.stdu.ui.water.WaterViewModel
import kotlin.math.roundToInt

/** 服务页选中的服务，切换 Tab 后保留。 */
object ServiceSelection {
    var index by mutableIntStateOf(0)
}

/**
 * 校园服务：喝水、洗衣与快递合到一页，用底栏同款液态玻璃分段栏切换。
 */
@Composable
fun ServiceScreen(waterModel: WaterViewModel, laundryModel: LaundryViewModel) {
    val adaptive = LocalAdaptiveLayout.current
    val compactHeight = adaptive.isCompactHeight
    Box(
        Modifier
            .fillMaxSize()
            .background(appBackground())
            .statusBarsPadding(),
    ) {
        AdaptiveCenteredContainer(
            maxWidth = 760.dp,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(Modifier.fillMaxSize()) {
                Text(
                    "校园服务",
                    modifier = Modifier
                        .padding(horizontal = 20.dp)
                        .padding(top = if (compactHeight) 4.dp else 8.dp),
                    fontSize = if (compactHeight) 24.sp else 34.sp,
                    fontWeight = FontWeight.Bold,
                    color = InkDark,
                    letterSpacing = 0.3.sp,
                )
                ServiceSwitcher(
                    selected = ServiceSelection.index,
                    onSelect = { ServiceSelection.index = it },
                    compact = compactHeight,
                    modifier = Modifier
                        .padding(horizontal = 20.dp)
                        .padding(
                            top = if (compactHeight) 10.dp else 16.dp,
                            bottom = if (compactHeight) 6.dp else 10.dp,
                        ),
                )
                Box(Modifier.weight(1f)) {
                    AnimatedContent(
                        targetState = ServiceSelection.index,
                        transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(160)) },
                        label = "service",
                    ) { index ->
                        when (index) {
                            0 -> WaterScreen(waterModel, embedded = true)
                            1 -> LaundryScreen(laundryModel, embedded = true)
                            else -> PickupScreen(embedded = true)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ServiceSwitcher(
    selected: Int,
    onSelect: (Int) -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val items = listOf(
        Triple(ServiceKind.Drinking, Icons.Outlined.WaterDrop, "喝水"),
        Triple(ServiceKind.Laundry, Icons.Outlined.LocalLaundryService, "洗衣"),
        Triple(ServiceKind.Pickup, Icons.Outlined.LocalShipping, "快递"),
    )
    val barHeight = if (compact) 40.dp else 44.dp
    val trackRadius = if (compact) 20.dp else 22.dp
    val lensRadius = trackRadius - 3.dp
    BoxWithConstraints(
        modifier.fillMaxWidth().height(barHeight),
    ) {
        val density = LocalDensity.current
        val lensWidth = with(density) { (constraints.maxWidth - 6.dp.toPx()) / items.size.toFloat() }
        val position = remember { Animatable(selected.toFloat()) }
        LaunchedEffect(selected) {
            position.animateTo(selected.toFloat(), AppSprings.Fluid)
        }
        val trackShape = RoundedCornerShape(trackRadius)
        Box(
            Modifier
                .fillMaxSize()
                .clip(trackShape)
                .background(if (IsDark) Color.White.copy(alpha = 0.08f) else GlassControlColor)
                .background(if (IsDark) Color.White.copy(alpha = 0.04f) else Color.Black.copy(alpha = 0.035f))
                .border(1.dp, GlassEdge, trackShape),
        )
        Box(
            Modifier
                .padding(3.dp)
                .offset { IntOffset((lensWidth * position.value).roundToInt(), 0) }
                .width(with(density) { lensWidth.toDp() })
                .fillMaxHeight()
                .shadow(6.dp, RoundedCornerShape(lensRadius))
                .clip(RoundedCornerShape(lensRadius))
                .background(if (IsDark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.92f)),
        )
        Row(Modifier.fillMaxSize()) {
            items.forEachIndexed { index, (kind, icon, label) ->
                val active = index == selected
                Row(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .liquidPress(
                            pressedScale = 0.96f,
                            pressedAlpha = 0.94f,
                            haptic = if (active) HapticType.NONE else HapticType.TICK,
                            role = Role.Tab,
                        ) { onSelect(index) },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, null, Modifier.size(18.dp), tint = if (active) kind.ink else InkGray)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        label,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (active) InkDark else InkMid,
                    )
                }
            }
        }
    }
}

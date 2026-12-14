package top.kiespro.stdu.ui.service

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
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
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import top.kiespro.stdu.ui.glass.AppSprings
import top.kiespro.stdu.ui.glass.GlassElevation
import top.kiespro.stdu.ui.glass.HapticType
import top.kiespro.stdu.ui.glass.liquidGlassSurface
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
    val backdrop = rememberLayerBackdrop()
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().layerBackdrop(backdrop).background(appBackground()))
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Text(
                "校园服务",
                modifier = Modifier.padding(horizontal = 20.dp).padding(top = 8.dp),
                fontSize = 34.sp,
                fontWeight = FontWeight.Bold,
                color = InkDark,
                letterSpacing = 0.3.sp,
            )
            ServiceSwitcher(
                selected = ServiceSelection.index,
                onSelect = { ServiceSelection.index = it },
                backdrop = backdrop,
                modifier = Modifier.padding(horizontal = 20.dp).padding(top = 16.dp, bottom = 10.dp),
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

@Composable
private fun ServiceSwitcher(
    selected: Int,
    onSelect: (Int) -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
) {
    val items = listOf(
        Triple(ServiceKind.Drinking, Icons.Outlined.WaterDrop, "喝水"),
        Triple(ServiceKind.Laundry, Icons.Outlined.LocalLaundryService, "洗衣"),
        Triple(ServiceKind.Pickup, Icons.Outlined.LocalShipping, "快递"),
    )
    BoxWithConstraints(
        modifier.fillMaxWidth().height(44.dp),
    ) {
        val density = LocalDensity.current
        val lensWidth = with(density) { (constraints.maxWidth - 6.dp.toPx()) / items.size.toFloat() }
        val position = remember { Animatable(selected.toFloat()) }
        LaunchedEffect(selected) {
            position.animateTo(selected.toFloat(), AppSprings.Fluid)
        }
        Box(
            Modifier.fillMaxSize().liquidGlassSurface(
                backdrop = backdrop,
                elevation = GlassElevation.Control,
                corner = 22.dp,
                shadowAlpha = 0.10f,
                onSurface = {
                    drawRect(if (IsDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.035f))
                },
            ),
        ) {}
        Box(
            Modifier
                .padding(3.dp)
                .offset { IntOffset((lensWidth * position.value).roundToInt(), 0) }
                .width(with(density) { lensWidth.toDp() })
                .fillMaxHeight()
                .shadow(6.dp, RoundedCornerShape(19.dp))
                .clip(RoundedCornerShape(19.dp))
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

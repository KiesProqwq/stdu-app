package top.kiespro.stdu.ui.water

import androidx.compose.ui.graphics.Color
import top.kiespro.stdu.ui.theme.BrandGreen
import top.kiespro.stdu.ui.theme.BrandGreenSoft
import top.kiespro.stdu.ui.theme.IsDark

/** 服务页主题色（喝水 / 洗衣 / 快递）。 */
internal enum class ServiceKind {
    Drinking, Laundry, Pickup;

    val action: Color get() = when (this) {
        Drinking -> BrandGreen
        Laundry -> Color(0xFF0D8A7B)
        Pickup -> Color(0xFFD94126)
    }
    val ink: Color get() = if (!IsDark) action else when (this) {
        Drinking -> Color(0xFFA8CFFF)
        Laundry -> Color(0xFF7CE0D3)
        Pickup -> Color(0xFFFFA596)
    }
    val soft: Color get() = when (this) {
        Drinking -> BrandGreenSoft
        Laundry -> if (IsDark) Color(0xFF123330) else Color(0xFFE6F6F4)
        Pickup -> if (IsDark) Color(0xFF3A231F) else Color(0xFFFDECE8)
    }
}

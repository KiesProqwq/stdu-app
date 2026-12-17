package top.kiespro.stdu.data.food

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import top.kiespro.stdu.data.network.SharedHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.floor
import kotlin.random.Random

@Serializable
data class FoodShop(
    val id: Int,
    val title: String,
    val address: String = "",
    val score: String = "",
    val sailed: String = "",
    val sendPrice: String = "",
    val deliveryPrice: String = "",
    val businessHours: String = "",
    val isInBusiness: Boolean = true,
    val isRest: Boolean = false,
    val categoryIds: List<Int> = emptyList(),
) {
    val isOpen: Boolean get() = isInBusiness && !isRest
    val isFloor1: Boolean get() = LongshanFoodApi.CID_FLOOR_1 in categoryIds
    val isFloor2: Boolean get() = LongshanFoodApi.CID_FLOOR_2 in categoryIds

    val locationBadge: String
        get() = when {
            isFloor1 -> "一楼美食"
            isFloor2 -> "二楼美食"
            else -> "校园周边"
        }
}

@Serializable
data class CachedLongshanFood(
    val fetchedAt: Long = 0L,
    val shops: List<FoodShop> = emptyList(),
)

enum class FoodWheelScope(
    val label: String,
    val shortLabel: String,
) {
    CANTEEN_F1_F2("食堂一二楼", "一二楼"),
    FLOOR_1("一楼美食", "一楼"),
    FLOOR_2("二楼美食", "二楼"),
    ALL("全量商户", "全量"),
}

object LongshanFoodRules {
    /** 全量商户中固定排除的店铺 ID（金铲铲小馆 id=20191） */
    val EXCLUDED_SHOP_IDS: Set<Int> = setOf(20191)
    val EXCLUDED_SHOP_TITLES: Set<String> = setOf("金铲铲小馆")

    fun isBlacklisted(shop: FoodShop): Boolean =
        shop.id in EXCLUDED_SHOP_IDS || shop.title.trim() in EXCLUDED_SHOP_TITLES

    /**
     * 按规则过滤候选店铺：
     * 1) 过滤休息中商户（isInBusiness == false 或 isRest == true）
     * 2) 过滤黑名单商户（金铲铲小馆 id=20191）
     * 3) 按所选范围筛选（默认食堂一二楼，不含全量商户）
     * 4) 过滤用户本次手动排除的店铺并按 ID 去重
     */
    fun filterEligibleShops(
        shops: List<FoodShop>,
        scope: FoodWheelScope,
        excludedIds: Set<Int> = emptySet(),
    ): List<FoodShop> {
        val seen = HashSet<Int>()
        return shops.filter { shop ->
            if (!shop.isOpen) return@filter false
            if (isBlacklisted(shop)) return@filter false
            if (shop.id in excludedIds) return@filter false
            val matchesScope = when (scope) {
                FoodWheelScope.CANTEEN_F1_F2 -> shop.isFloor1 || shop.isFloor2
                FoodWheelScope.FLOOR_1 -> shop.isFloor1
                FoodWheelScope.FLOOR_2 -> shop.isFloor2
                FoodWheelScope.ALL -> true
            }
            matchesScope && seen.add(shop.id)
        }
    }

    fun countOpenShops(shops: List<FoodShop>, scope: FoodWheelScope): Int =
        filterEligibleShops(shops, scope).size
}

object FoodWheelMath {
    private val PAREN_SUFFIX_REGEX = Regex("""[（(][^）)]*(一楼|二楼|三楼|四楼|新店|开业)[^）)]*[）)]""")
    private val EXTRA_SPACES_REGEX = Regex("""\s+""")

    fun normalizeAngle(deg: Float): Float {
        val mod = deg % 360f
        return if (mod < 0f) mod + 360f else mod
    }

    /**
     * 顶部指针固定在 270°（12 点钟方向）；扇区 i 位于 [rotation + i*slice, rotation + (i+1)*slice)。
     * 返回当前位于指针下方的扇区索引。
     */
    fun sliceIndexAtRotation(rotationDeg: Float, sliceCount: Int): Int {
        if (sliceCount <= 0) return -1
        val sliceAngle = 360f / sliceCount
        val localAngle = normalizeAngle(270f - rotationDeg)
        return floor(localAngle / sliceAngle).toInt().coerceIn(0, sliceCount - 1)
    }

    /**
     * 计算使转盘顺/逆时针旋转若干整圈后精准停在 [targetIndex] 扇区内的目标角度。
     * [innerFraction] 取值 (0.14f..0.86f) 以避开死压分割线并保留贴边悬念。
     */
    fun computeSpinTargetDegrees(
        currentRotation: Float,
        targetIndex: Int,
        sliceCount: Int,
        extraTurns: Int = 7,
        clockwise: Boolean = true,
        innerFraction: Float = 0.5f,
    ): Float {
        require(sliceCount > 0) { "sliceCount must be positive" }
        val clampedIdx = targetIndex.coerceIn(0, sliceCount - 1)
        val clampedFrac = innerFraction.coerceIn(0.14f, 0.86f)
        val turns = extraTurns.coerceAtLeast(3)
        val sliceAngle = 360f / sliceCount
        val desiredLocal = (clampedIdx + clampedFrac) * sliceAngle
        val desiredMod = normalizeAngle(270f - desiredLocal)
        val currentMod = normalizeAngle(currentRotation)
        return if (clockwise) {
            val deltaMod = normalizeAngle(desiredMod - currentMod)
            currentRotation + turns * 360f + deltaMod
        } else {
            val deltaMod = normalizeAngle(currentMod - desiredMod)
            currentRotation - turns * 360f - deltaMod
        }
    }

    /** 严格等概率均匀随机抽取目标扇区 */
    fun pickRandomTarget(
        sliceCount: Int,
        random: Random = Random.Default,
    ): Int {
        if (sliceCount <= 1) return 0
        return random.nextInt(sliceCount)
    }

    /** 扇区内部紧凑店名：去楼层括号与开业缀饰并按扇区密度裁切，完整店名显示在顶部滚动条与结果卡 */
    fun formatSliceLabel(title: String, sliceCount: Int): String {
        val cleaned = title
            .replace(PAREN_SUFFIX_REGEX, "")
            .replace("·", " ")
            .replace(EXTRA_SPACES_REGEX, " ")
            .trim()
            .ifBlank { title.trim() }
        val maxLen = when {
            sliceCount <= 10 -> 8
            sliceCount <= 18 -> 7
            sliceCount <= 28 -> 6
            else -> 5
        }
        return if (cleaned.length <= maxLen) cleaned else cleaned.take(maxLen - 1) + "…"
    }
}

class LongshanFoodApi(
    private val baseUrl: String = DEFAULT_ENDPOINT,
    private val client: OkHttpClient = defaultClient(),
) {
    suspend fun fetchAllShops(): List<FoodShop> = withContext(Dispatchers.IO) {
        val collected = LinkedHashMap<Int, FoodShop>()
        var page = 1
        var pageTotal = 1
        while (page <= pageTotal && page <= MAX_PAGES) {
            val (shops, totalPages) = fetchPage(cid = CID_ALL, page = page, pageSize = DEFAULT_PAGE_SIZE)
            shops.forEach { shop -> collected.putIfAbsent(shop.id, shop) }
            pageTotal = totalPages.coerceAtLeast(1)
            if (shops.isEmpty()) break
            page++
        }
        if (collected.isEmpty()) {
            throw IOException("未获取到龙山校区商户数据")
        }
        collected.values.toList()
    }

    private fun fetchPage(cid: Int, page: Int, pageSize: Int): Pair<List<FoodShop>, Int> {
        val url = baseUrl.toHttpUrl().newBuilder()
            .addQueryParameter("i", "1")
            .addQueryParameter("m", "we7_wmall")
            .addQueryParameter("c", "entry")
            .addQueryParameter("do", "mobile")
            .addQueryParameter("lang", "zh-cn")
            .addQueryParameter("ctrl", "wmall")
            .addQueryParameter("ac", "home")
            .addQueryParameter("op", "search")
            .addQueryParameter("ta", "index")
            .addQueryParameter("from", "wxapp")
            .addQueryParameter("device", "wxapp")
            .addQueryParameter("u", "wxapp")
            .addQueryParameter("lv", "v6")
            .addQueryParameter("lat", LONGSHAN_LAT)
            .addQueryParameter("lng", LONGSHAN_LNG)
            .addQueryParameter("cid", cid.toString())
            .addQueryParameter("child_id", "0")
            .addQueryParameter("page", page.toString())
            .addQueryParameter("psize", pageSize.toString())
            .build()

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("商户数据拉取失败 (HTTP ${response.code})")
            }
            if (raw.isBlank()) {
                throw IOException("商户接口返回空响应")
            }
            return parseSearchResponse(raw)
        }
    }

    companion object {
        const val DEFAULT_ENDPOINT = "https://zs.intequick.com/app/wxapp.php"
        const val CID_ALL = 0
        const val CID_FLOOR_1 = 1194
        const val CID_FLOOR_2 = 1195
        const val CID_FLOOR_4 = 1196
        private const val LONGSHAN_LAT = "37.882035"
        private const val LONGSHAN_LNG = "114.368983"
        private const val DEFAULT_PAGE_SIZE = 100
        private const val MAX_PAGES = 10
        private const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/144.0.0.0 Safari/537.36"

        fun defaultClient(): OkHttpClient = SharedHttpClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()

        internal fun parseSearchResponse(raw: String): Pair<List<FoodShop>, Int> {
            val root = runCatching { JSONObject(raw) }
                .getOrElse { throw IOException("商户接口返回格式异常") }
            val outerMessage = root.optJSONObject("message")
                ?: throw IOException("商户接口缺少 message 字段")
            val errno = outerMessage.optInt("errno", -1)
            if (errno != 0) {
                val errText = outerMessage.optString("message").takeIf { it.isNotBlank() }
                    ?: "接口返回错误 (errno=$errno)"
                throw IOException(errText)
            }
            val inner = outerMessage.optJSONObject("message")
                ?: throw IOException("商户接口缺少响应体")
            val storesObj = inner.optJSONObject("stores")
                ?: throw IOException("商户接口缺少 stores 字段")
            val pageTotal = optIntFlexible(storesObj, "pagetotal", 1).coerceAtLeast(1)
            val arr = storesObj.optJSONArray("stores") ?: JSONArray()
            val list = ArrayList<FoodShop>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = optIntFlexible(obj, "id", 0)
                val title = obj.optString("title").trim()
                if (id <= 0 || title.isEmpty()) continue
                val cp1 = optIntFlexible(obj, "cate_parentid1", 0)
                val cp2 = optIntFlexible(obj, "cate_parentid2", 0)
                val categories = buildList {
                    if (cp1 > 0) add(cp1)
                    if (cp2 > 0 && cp2 != cp1) add(cp2)
                }
                val inBusiness = optIntFlexible(obj, "is_in_business", 1) == 1
                val rest = optIntFlexible(obj, "is_rest", 0) == 1
                list += FoodShop(
                    id = id,
                    title = title,
                    address = obj.optString("address").trim(),
                    score = obj.optString("score").trim(),
                    sailed = obj.optString("sailed").trim(),
                    sendPrice = obj.optString("send_price").trim(),
                    deliveryPrice = obj.optString("delivery_price").trim(),
                    businessHours = obj.optString("business_hours_cn").trim(),
                    isInBusiness = inBusiness,
                    isRest = rest,
                    categoryIds = categories,
                )
            }
            return list to pageTotal
        }

        private fun optIntFlexible(obj: JSONObject, key: String, fallback: Int): Int {
            val value = obj.opt(key) ?: return fallback
            return when (value) {
                is Number -> value.toInt()
                is Boolean -> if (value) 1 else 0
                is String -> value.trim().toIntOrNull() ?: value.trim().toDoubleOrNull()?.toInt() ?: fallback
                else -> fallback
            }
        }
    }
}

package top.kiespro.stdu.data.water

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import top.kiespro.stdu.data.local.Crypto
import java.text.SimpleDateFormat
import java.util.*

/**
 * Dual-provider store preserving both:
 * - `water_account` (original life-798 SharedPreferences, 100% backwards-compatible)
 * - `tmall_water_account` (Tmall Campus SharedPreferences)
 */
class WaterStore(context: Context) {
    private val prefs798 = context.getSharedPreferences("water_account", Context.MODE_PRIVATE)
    private val prefsTmall = context.getSharedPreferences("tmall_water_account", Context.MODE_PRIVATE)

    fun activeProvider(): WaterProvider {
        val saved = prefsTmall.getString("active_provider", null)
        if (saved != null) return WaterProvider.fromId(saved)
        return when {
            hasTmallSession() -> WaterProvider.TMALL
            has798Session() -> WaterProvider.LIFE798
            else -> WaterProvider.TMALL
        }
    }

    fun setActiveProvider(provider: WaterProvider) {
        prefsTmall.edit().putString("active_provider", provider.id).apply()
    }

    // ---------------- 天猫校园 (TMallKey) ----------------

    fun tmallCookies(): Map<String, String> {
        val raw = prefsTmall.getString("cookies", null)?.let { runCatching { Crypto.decrypt(it) }.getOrNull() }
            ?: return emptyMap()
        return WaterSessionImport.parseCookieJson(raw).orEmpty()
    }

    fun hasTmallSession(): Boolean = !tmallCookies()["cookie2"].isNullOrBlank()

    fun tmallAccountId(): String = prefsTmall.getString("account_id", "").orEmpty()
        .ifBlank { WaterSessionImport.accountId(tmallCookies()) }

    fun saveTmallCookies(jar: Map<String, String>) {
        val json = JSONObject().apply { jar.forEach { (k, v) -> put(k, v) } }.toString()
        val account = WaterSessionImport.accountId(jar)
        val ok = prefsTmall.edit()
            .putString("cookies", Crypto.encrypt(json))
            .putString("account_id", account)
            .putLong("saved_at", System.currentTimeMillis())
            .commit()
        check(ok) { "天猫校园登录态保存失败，请重试" }
    }

    fun clearTmallSession() {
        prefsTmall.edit()
            .remove("cookies")
            .remove("account_id")
            .remove("saved_at")
            .remove("active_device_id")
            .remove("active_device_name")
            .remove("active_device_address")
            .remove("active_device_at")
            .apply()
    }

    fun activeTmallDevice(): WaterDevice? {
        val id = prefsTmall.getString("active_device_id", "").orEmpty()
        if (id.isBlank()) return null
        val startedAt = prefsTmall.getLong("active_device_at", 0L)
        if (System.currentTimeMillis() - startedAt > ACTIVE_TMALL_TTL_MS) {
            clearActiveTmallDevice()
            return null
        }
        return WaterDevice(
            id = id,
            name = prefsTmall.getString("active_device_name", "").orEmpty().ifBlank { "饮水机 $id" },
            address = prefsTmall.getString("active_device_address", "").orEmpty(),
            provider = WaterProvider.TMALL,
        )
    }

    fun saveActiveTmallDevice(device: WaterDevice) {
        prefsTmall.edit()
            .putString("active_device_id", device.id)
            .putString("active_device_name", device.name)
            .putString("active_device_address", device.address)
            .putLong("active_device_at", System.currentTimeMillis())
            .apply()
    }

    fun clearActiveTmallDevice() {
        prefsTmall.edit()
            .remove("active_device_id")
            .remove("active_device_name")
            .remove("active_device_address")
            .remove("active_device_at")
            .apply()
    }

    fun selectedIdTmall(): String = prefsTmall.getString("selected", "").orEmpty()

    fun saveDevicesTmall(devices: List<WaterDevice>, selected: String) {
        val array = JSONArray()
        devices.forEach {
            array.put(JSONObject().put("id", it.id).put("name", it.name).put("address", it.address))
        }
        prefsTmall.edit().putString("devices", array.toString()).putString("selected", selected).apply()
    }

    fun devicesTmall(): List<WaterDevice> = runCatching {
        val array = JSONArray(prefsTmall.getString("devices", "[]"))
        (0 until array.length()).map {
            array.getJSONObject(it).let { d ->
                WaterDevice(
                    id = d.getString("id"),
                    name = d.getString("name"),
                    address = d.optString("address"),
                    provider = WaterProvider.TMALL,
                )
            }
        }
    }.getOrDefault(emptyList())

    // ---------------- 淘宝闪购 0.1 元饮水券（独立 .ele.me 会话） ----------------

    fun elemeVoucherCookies(): Map<String, String> {
        val raw = prefsTmall.getString("eleme_voucher_cookies", null)
            ?.let { runCatching { Crypto.decrypt(it) }.getOrNull() }
            ?: return emptyMap()
        return WaterSessionImport.parseCookieJson(raw).orEmpty()
    }

    fun hasElemeVoucherSession(): Boolean = elemeVoucherCookies().isNotEmpty()

    fun elemeVoucherUserId(): String = prefsTmall.getString("eleme_voucher_uid", "").orEmpty()

    fun saveElemeVoucherSession(cookies: Map<String, String>, userId: String) {
        val json = JSONObject().apply { cookies.forEach { (k, v) -> put(k, v) } }.toString()
        val ok = prefsTmall.edit()
            .putString("eleme_voucher_cookies", Crypto.encrypt(json))
            .putString("eleme_voucher_uid", userId)
            .putBoolean("voucher_dismissed", false)
            .commit()
        check(ok) { "淘宝闪购登录态保存失败，请重试" }
    }

    fun isVoucherDismissed(): Boolean = prefsTmall.getBoolean("voucher_dismissed", false)

    fun setVoucherDismissed(dismissed: Boolean) {
        prefsTmall.edit().putBoolean("voucher_dismissed", dismissed).apply()
    }

    fun clearElemeVoucherSession() {
        prefsTmall.edit()
            .remove("eleme_voucher_cookies")
            .remove("eleme_voucher_uid")
            .remove("voucher_claimed_date")
            .remove("voucher_note")
            .apply()
    }

    fun isVoucherClaimedToday(today: String = todayDate()): Boolean =
        prefsTmall.getString("voucher_claimed_date", "") == today

    fun voucherNote(): String = prefsTmall.getString("voucher_note", "").orEmpty()

    fun markVoucherClaimed(note: String, today: String = todayDate()) {
        prefsTmall.edit()
            .putString("voucher_claimed_date", today)
            .putString("voucher_note", note)
            .apply()
    }

    fun todayDate(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    // ---------------- 慧生活798 (life-798) ----------------

    fun token798(): String = prefs798.getString("token", null)
        ?.let { runCatching { Crypto.decrypt(it) }.getOrNull() }
        .orEmpty()

    fun has798Session(): Boolean = token798().isNotBlank()

    fun phone798(): String = prefs798.getString("phone", "").orEmpty()

    fun saveLogin798(token: String, phone: String) {
        val editor = prefs798.edit().putString("token", Crypto.encrypt(token)).putString("phone", phone)
        if (phone != phone798()) editor.remove("devices").remove("selected")
        check(editor.commit()) { "慧生活798登录信息保存失败，请重试" }
    }

    fun expire798() {
        prefs798.edit().remove("token").apply()
    }

    fun selectedId798(): String = prefs798.getString("selected", "").orEmpty()

    fun saveDevices798(devices: List<WaterDevice>, selected: String) {
        val array = JSONArray()
        devices.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name)) }
        prefs798.edit().putString("devices", array.toString()).putString("selected", selected).apply()
    }

    fun devices798(): List<WaterDevice> = runCatching {
        val array = JSONArray(prefs798.getString("devices", "[]"))
        (0 until array.length()).map {
            array.getJSONObject(it).let { d ->
                WaterDevice(
                    id = d.getString("id"),
                    name = d.getString("name"),
                    provider = WaterProvider.LIFE798,
                )
            }
        }
    }.getOrDefault(emptyList())

    // ---------------- Shared Cooldown & Widget Helpers ----------------

    fun markControlAttempt() {
        check(prefs798.edit().putLong("last_control_attempt", System.currentTimeMillis()).commit()) {
            "启动状态保存失败"
        }
    }

    fun controlCooldownRemaining(): Long =
        (CONTROL_COOLDOWN_MS - (System.currentTimeMillis() - prefs798.getLong("last_control_attempt", 0L)))
            .coerceIn(0L, CONTROL_COOLDOWN_MS)

    companion object {
        const val CONTROL_COOLDOWN_SECONDS = 15
        const val CONTROL_COOLDOWN_MS = CONTROL_COOLDOWN_SECONDS * 1000L
        private const val ACTIVE_TMALL_TTL_MS = 15 * 60 * 1000L
    }

    data class WidgetWaterOption(
        val widgetDeviceId: String,
        val displayName: String,
        val accountKey: String,
        val provider: WaterProvider,
    )

    fun bindableWidgetDevices(): List<WidgetWaterOption> {
        val out = mutableListOf<WidgetWaterOption>()
        if (hasTmallSession()) {
            val acc = tmallAccountId()
            devicesTmall().forEach { d ->
                out += WidgetWaterOption(d.widgetDeviceId, "${d.name}（天猫校园）", acc, WaterProvider.TMALL)
            }
        }
        if (has798Session()) {
            val acc = phone798()
            devices798().forEach { d ->
                out += WidgetWaterOption(d.widgetDeviceId, "${d.name}（慧生活798）", acc, WaterProvider.LIFE798)
            }
        }
        return out
    }

    fun resolveWidgetTarget(widgetDeviceId: String, accountKey: String): WaterDevice? {
        val (provider, rawId) = WaterDevice.parseWidgetDeviceId(widgetDeviceId)
        return when (provider) {
            WaterProvider.TMALL -> if (hasTmallSession() && tmallAccountId() == accountKey) {
                devicesTmall().firstOrNull { it.id == rawId }
            } else null
            WaterProvider.LIFE798 -> if (has798Session() && phone798() == accountKey) {
                devices798().firstOrNull { it.id == rawId }
            } else null
        }
    }
}

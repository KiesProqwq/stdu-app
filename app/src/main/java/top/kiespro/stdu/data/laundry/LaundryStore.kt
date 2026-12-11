package top.kiespro.stdu.data.laundry

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import top.kiespro.stdu.data.local.Crypto

/**
 * Local encrypted store for Yihe laundry account credentials and favorite washing machines.
 */
class LaundryStore(context: Context) {
    private val prefs = context.getSharedPreferences("yihe_laundry", Context.MODE_PRIVATE)

    fun loadAccount(): YiheAccount? {
        val encPhone = prefs.getString("phone_enc", null) ?: return null
        val phone = runCatching { Crypto.decrypt(encPhone) }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val accId = prefs.getInt("acc_id", 0)
        if (accId <= 0) return null
        return YiheAccount(
            phone = phone,
            accId = accId,
            ispId = prefs.getInt("isp_id", 0),
            balanceLi = prefs.getInt("balance_li", 0),
            giftBalanceLi = prefs.getInt("gift_balance_li", 0),
            accName = prefs.getString("acc_name", "").orEmpty(),
            accStatusId = prefs.getInt("acc_status_id", 1),
        )
    }

    fun saveAccount(account: YiheAccount) {
        val ok = prefs.edit()
            .putString("phone_enc", Crypto.encrypt(account.phone))
            .putInt("acc_id", account.accId)
            .putInt("isp_id", account.ispId)
            .putInt("balance_li", account.balanceLi)
            .putInt("gift_balance_li", account.giftBalanceLi)
            .putString("acc_name", account.accName)
            .putInt("acc_status_id", account.accStatusId)
            .commit()
        check(ok) { "洗衣账户保存失败，请重试" }
    }

    fun clearAccount() {
        prefs.edit()
            .remove("phone_enc")
            .remove("acc_id")
            .remove("isp_id")
            .remove("balance_li")
            .remove("gift_balance_li")
            .remove("acc_name")
            .remove("acc_status_id")
            .apply()
    }

    fun isNoticeDismissed(): Boolean = prefs.getBoolean("notice_dismissed", false)

    fun setNoticeDismissed(dismissed: Boolean) {
        prefs.edit().putBoolean("notice_dismissed", dismissed).apply()
    }

    fun isLoginPromptDismissed(): Boolean = prefs.getBoolean("login_prompt_dismissed", false)

    fun setLoginPromptDismissed(dismissed: Boolean) {
        prefs.edit().putBoolean("login_prompt_dismissed", dismissed).apply()
    }

    fun loadDevices(): List<YiheDevice> = runCatching {
        val arr = JSONArray(prefs.getString("devices", "[]"))
        (0 until arr.length()).mapNotNull { idx ->
            val o = arr.optJSONObject(idx) ?: return@mapNotNull null
            val devMac = o.optString("devMac").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val modesArr = o.optJSONArray("modes") ?: JSONArray()
            val modes = (0 until modesArr.length()).mapNotNull { mIdx ->
                val mo = modesArr.optJSONObject(mIdx) ?: return@mapNotNull null
                YiheMode(
                    chooseIdx = mo.optInt("chooseIdx", mIdx + 1),
                    label = mo.optString("label"),
                    priceLi = mo.optInt("priceLi", 0),
                )
            }
            YiheDevice(
                devMac = devMac,
                devId = o.optInt("devId", 0),
                ispId = o.optInt("ispId", YiheLaundryApi.DEFAULT_STDU_ISP_ID),
                ispName = o.optString("ispName"),
                areaName = o.optString("areaName"),
                devName = o.optString("devName").ifBlank { devMac },
                txTypeId = o.optInt("txTypeId", 2),
                devPicId = o.optInt("devPicId", 4),
                modeId = o.optInt("modeId", 7),
                modes = modes,
            )
        }
    }.getOrDefault(emptyList())

    fun saveDevices(devices: List<YiheDevice>) {
        val arr = JSONArray()
        devices.forEach { d ->
            val modesArr = JSONArray()
            d.modes.forEach { m ->
                modesArr.put(
                    JSONObject()
                        .put("chooseIdx", m.chooseIdx)
                        .put("label", m.label)
                        .put("priceLi", m.priceLi),
                )
            }
            arr.put(
                JSONObject()
                    .put("devMac", d.devMac)
                    .put("devId", d.devId)
                    .put("ispId", d.ispId)
                    .put("ispName", d.ispName)
                    .put("areaName", d.areaName)
                    .put("devName", d.devName)
                    .put("txTypeId", d.txTypeId)
                    .put("devPicId", d.devPicId)
                    .put("modeId", d.modeId)
                    .put("modes", modesArr),
            )
        }
        prefs.edit().putString("devices", arr.toString()).apply()
    }
}

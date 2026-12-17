package top.kiespro.stdu.data.outing

import kotlinx.serialization.Serializable

/** 门户 188 项办事目录中的单条服务入口（对应 portal.stdu.edu.cn/api/service/all） */
@Serializable
data class PortalServiceItem(
    val fwid: String = "",
    val fwmc: String = "",
    val fwmcyw: String = "",
    val fwdz: String = "",
    val fwlb: String = "",
    val slbm: String = "",
)

/**
 * 龙山外出登记（wcdj）自动预填表单快照。
 * - `submitFields` 保存提交 `POST /zftal-xgxt-web/form-manage/add/wcdj.zf` 所需的全量原始键值（含代码值与隐藏字段）；
 * - `displayFields` 保存界面展示用的可读标签（如学院名、班级名、楼栋名，脱敏字段展示时再掩码）。
 */
data class OutingFormDraft(
    val formCode: String = "wcdj",
    val formId: String = "",
    val saveUrl: String = "/form-manage/add/wcdj.zf",
    val submitFields: Map<String, String> = emptyMap(),
    val displayFields: Map<String, String> = emptyMap(),
    val warmTip: String = "",
    val leaveApplyUrl: String = DEFAULT_LEAVE_APPLY_URL,
    val loadedAt: Long = 0L,
) {
    val studentId: String get() = submitFields["xh"].orEmpty()
    val name: String get() = submitFields["xm"].orEmpty()
    val genderLabel: String get() = displayFields["xb"].orEmpty().ifBlank {
        when (submitFields["xb"]) {
            "1" -> "男"
            "2" -> "女"
            else -> submitFields["xb"].orEmpty()
        }
    }
    val idCardMasked: String get() = maskIdCard(submitFields["zjhm"].orEmpty())
    val phoneMasked: String get() = maskPhone(submitFields["sjhm"].orEmpty())
    val grade: String get() = submitFields["nj"].orEmpty()
    val collegeLabel: String get() = displayFields["bmdm"].orEmpty().ifBlank { submitFields["bmdm"].orEmpty() }
    val majorLabel: String get() = displayFields["zydm"].orEmpty().ifBlank { submitFields["zydm"].orEmpty() }
    val classLabel: String get() = displayFields["bjdm"].orEmpty().ifBlank { submitFields["bjdm"].orEmpty() }
    val politicalLabel: String get() = displayFields["zzmmdm"].orEmpty().ifBlank { submitFields["zzmmdm"].orEmpty() }
    val buildingLabel: String get() = displayFields["yld"].orEmpty().ifBlank { submitFields["yld"].orEmpty() }
    val roomNo: String get() = submitFields["yqs"].orEmpty()
    val schoolYear: String get() = submitFields["xn"].orEmpty()
    val termLabel: String get() = displayFields["xq"].orEmpty().ifBlank {
        when (submitFields["xq"]) {
            "01", "1" -> "第一学期"
            "02", "2" -> "第二学期"
            else -> submitFields["xq"].orEmpty()
        }
    }
    val applyTime: String get() = submitFields["sqsj"].orEmpty()

    companion object {
        const val DEFAULT_LEAVE_APPLY_URL = "https://xgxt.stdu.edu.cn/apply/qjsq"

        fun maskIdCard(raw: String): String {
            val s = raw.trim()
            if (s.length <= 10) return s
            return s.take(6) + "*".repeat(s.length - 10) + s.takeLast(4)
        }

        fun maskPhone(raw: String): String {
            val s = raw.trim()
            if (s.length < 7) return s
            return s.take(3) + "*".repeat(s.length - 7) + s.takeLast(4)
        }
    }
}

/** 单条外出登记记录（来自 `/form-manage/result/wcdj.zf` 或本地提交回执） */
@Serializable
data class OutingRecord(
    val id: String = "",
    val createTime: String = "",
    val applyTime: String = "",
    val departTime: String = "",
    val returnTime: String = "",
    val reason: String = "",
    val destination: String = "",
)

/** 用户常用快速外出模板（本地保存，一键填入事由与地点） */
@Serializable
data class OutingPreset(
    val id: String,
    val label: String,
    val reason: String,
    val destination: String,
    val durationMinutes: Int = 60,
)

@Serializable
data class OutingLocalState(
    val account: String = "",
    val presets: List<OutingPreset> = defaultOutingPresets(),
    val lastReason: String = "",
    val lastDestination: String = "",
    val recentRecords: List<OutingRecord> = emptyList(),
)

fun defaultOutingPresets(): List<OutingPreset> = listOf(
    OutingPreset("preset_meal", "买饭 · 校门口", "买饭", "学校门口", 30),
    OutingPreset("preset_shop", "购物 · 周边商超", "购买生活用品", "周边商超", 90),
    OutingPreset("preset_city", "办事 · 市区", "个人事务外出", "石家庄市区", 180),
)

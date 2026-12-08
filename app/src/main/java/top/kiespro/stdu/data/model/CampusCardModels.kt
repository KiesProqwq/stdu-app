package top.kiespro.stdu.data.model

import kotlinx.serialization.Serializable

/** 门户一卡通基本信息（对应 portal.stdu.edu.cn/api/yikat/info） */
@Serializable
data class CampusCardInfo(
    val cardNo: String = "",
    val balance: Double = 0.0,
    val fetchedAt: Long = 0L,
)

/** 门户一卡通单笔消费流水（对应 portal.stdu.edu.cn/api/yikat/consumerList） */
@Serializable
data class CampusCardTransaction(
    val type: String = "",
    val time: String = "",
    val location: String = "",
    val amount: String = "",
)

/** 消费流水分页结果 */
data class CampusCardConsumerPage(
    val totalCount: Int,
    val currentPage: Int,
    val pageSize: Int,
    val items: List<CampusCardTransaction>,
)

/** 月度消费趋势点（对应 portal.stdu.edu.cn/api/yikat/yikat/oneCardConsumptionInfoList） */
@Serializable
data class CampusCardMonthlySpend(
    val month: String = "",
    val consumption: Double = 0.0,
)

/** 一卡通本地缓存（支持离线及外网触发门户人机校验时回退展示） */
@Serializable
data class CachedCampusCard(
    val account: String = "",
    val info: CampusCardInfo? = null,
    val trendMonths: Int = 6,
    val trend: List<CampusCardMonthlySpend> = emptyList(),
    val transactions: List<CampusCardTransaction> = emptyList(),
    val transactionsTotal: Int = 0,
    val transactionTypes: List<String> = emptyList(),
    val fetchedAt: Long = 0L,
)

/**
 * 随行校园门禁身份码固定模板（一次导入即可永久离线生成实时身份码）。
 * 明文格式：`zz8|<studentId>|<yyyyMMddHHmmss>|<cardAccount>|<flag1>|<cardPhyId>|<flag2>|<name>|`
 */
@Serializable
data class CampusCardIdentityProfile(
    val studentId: String = "",
    val name: String = "",
    val cardAccount: String = "",
    val cardPhyId: String = "",
    val flag1: String = "1",
    val flag2: String = "0",
    val prefix: String = "zz8",
    val schoolName: String = "铁道大学",
    /** 可选时钟偏移校准（秒），默认 0；若闸机与门户服务器时钟存在固定偏差时可按需微调 */
    val clockOffsetSeconds: Long = 0L,
    val importedAt: Long = 0L,
) {
    val isComplete: Boolean
        get() = studentId.isNotBlank() && cardAccount.isNotBlank() && cardPhyId.isNotBlank() && name.isNotBlank()
}

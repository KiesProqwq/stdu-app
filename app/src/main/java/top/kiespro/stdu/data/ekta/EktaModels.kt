package top.kiespro.stdu.data.ekta

import kotlinx.serialization.Serializable

/** 第二课堂学生基础资料与汇总指标 */
@Serializable
data class EktaProfile(
    val id: Long = 0L,
    val code: String = "",
    val name: String = "",
    val collegeName: String = "",
    val majorName: String = "",
    val className: String = "",
    val grade: Int = 0,
    val schoolName: String = "",
    val hours: Double = 0.0,
    val score: Double = 0.0,
    val credit: Double = 100.0,
    val noFaithNum: Int = 0,
    val faithUpdateTime: Long = 0L,
    val waysConvert: Int = 1,
    val hourUnit: String = "学时",
)

/** 五育单项已获学时明细 */
@Serializable
data class EktaHoursRecord(
    val relationId: Long = 0L,
    val name: String = "",
    val hours: Double = 0.0,
    val amount: Double = 0.0,
    val sourceType: Int = 0,
    val classifyId: String = "",
    val time: Long = 0L,
) {
    val sourceLabel: String
        get() = when (sourceType) {
            1 -> "活动"
            2 -> "奖励申报"
            7 -> "专项活动"
            else -> "二课记录"
        }
}

/** 五育分类（德/智/体/美/劳）学时汇总与明细列表 */
@Serializable
data class EktaClassifyHours(
    val classifyId: Int,
    val classifyName: String,
    val classifyHours: Double = 0.0,
    val classifyScore: Double = 0.0,
    val minHours: Double = 32.0,
    val minScore: Double = 2.0,
    val termMinHours: Double = 4.0,
    val termMinScore: Double = 0.25,
    val records: List<EktaHoursRecord> = emptyList(),
)

/** 本地持久化缓存的成绩单快照（仅用于冷启动秒显） */
@Serializable
data class EktaCachedTranscript(
    val account: String = "",
    val fetchedAt: Long = 0L,
    val profile: EktaProfile? = null,
    val classifies: List<EktaClassifyHours> = emptyList(),
)

/** 通用分页返回 */
data class EktaPage<T>(
    val total: Int,
    val pageNum: Int,
    val pageSize: Int,
    val list: List<T>,
) {
    val hasMore: Boolean get() = pageNum * pageSize < total && list.isNotEmpty()
}

data class EktaFilterOption(
    val id: Int,
    val name: String,
)

/** 活动广场列表条目 */
data class EktaActivityItem(
    val id: Long,
    val name: String,
    val classifyName: String = "",
    val hours: Double = 0.0,
    val activityStatus: Int = 0,
    val enrollStartTime: Long = 0L,
    val enrollEndTime: Long = 0L,
    val startTime: Long = 0L,
    val endTime: Long = 0L,
    val enrollCount: Int = 0,
    val peopleLimit: Int = 0,
    val isAbleEnroll: Int = 0,
    val address: String = "",
    val organizationName: String = "",
    val organizationStatus: Int = 0,
    val limitTypeName: String = "",
    val gradeLimit: String = "",
    val honestLimit: String = "",
) {
    val statusLabel: String
        get() = ektaActivityStatusLabel(activityStatus)

    val canEnrollNow: Boolean
        get() = isAbleEnroll == 1
}

/**
 * 活动广场「仅看我能报」精细筛选规则：
 * 1) 服务端 isAbleEnroll == 1、处于报名中(status == 5)、名额未满；
 * 2) 自动剔除“其他班级发布了活动但忘记配置 collegeLimit / organizationLimit”导致服务端误标可报名的外班内部活动。
 */
object EktaActivityFilterRules {
    /** 匹配常见铁大班级组织名，如 力2601-2_2026、信2608-2、土2601-6_2026、管2603-1_2026 */
    private val CLASS_ORG_REGEX = Regex("""^[\u4e00-\u9fa5]{1,6}\d{4}-\d+(?:_\d{4})?$""")
    /** 匹配标题或组织名中嵌入的班级编号，如 电2601-3班、力2601-2 */
    private val EMBEDDED_CLASS_CODE_REGEX = Regex("""[\u4e00-\u9fa5]{1,4}\d{4}-\d+""")
    private val GRADE_CLASS_TITLE_REGEX = Regex("""\d{4}级\d+班""")

    fun isOtherClassLeakedActivity(
        item: EktaActivityItem,
        userClassName: String,
    ): Boolean {
        val myClass = normalizeClassToken(userClassName)
        val org = item.organizationName.trim()
        if (org.isNotEmpty() && CLASS_ORG_REGEX.matches(org)) {
            val orgClass = normalizeClassToken(org)
            if (myClass.isEmpty()) return true
            return !orgClass.equals(myClass, ignoreCase = true)
        }
        val embedded = EMBEDDED_CLASS_CODE_REGEX.find(org)?.value
            ?: EMBEDDED_CLASS_CODE_REGEX.find(item.name)?.value
        if (embedded != null) {
            val code = normalizeClassToken(embedded)
            if (myClass.isEmpty()) return true
            if (!code.equals(myClass, ignoreCase = true)) return true
        }
        if (GRADE_CLASS_TITLE_REGEX.containsMatchIn(item.name) && myClass.isNotEmpty()) {
            if (!org.contains(myClass, ignoreCase = true) && !item.name.contains(myClass, ignoreCase = true)) {
                return true
            }
        }
        return false
    }

    fun isTrulyEnrollable(
        item: EktaActivityItem,
        userClassName: String,
    ): Boolean {
        if (!item.canEnrollNow) return false
        if (item.activityStatus != 5) return false
        if (item.peopleLimit > 0 && item.enrollCount >= item.peopleLimit) return false
        if (isOtherClassLeakedActivity(item, userClassName)) return false
        return true
    }

    private fun normalizeClassToken(raw: String): String =
        raw.trim().substringBefore("_").removeSuffix("班").trim()
}

enum class EktaRegistrationStatus(val label: String) {
    PENDING("报名待审核"),
    APPROVED("报名已通过"),
    REJECTED("报名被驳回"),
    CANCEL_PENDING("取消待审核"),
    CANCELLED("已取消报名"),
    CANCEL_REJECTED("取消被驳回"),
}

private fun registrationStatus(applyStatus: Int, cancelStatus: Int): EktaRegistrationStatus? = when {
    cancelStatus == 1 -> EktaRegistrationStatus.CANCEL_PENDING
    cancelStatus == 2 -> EktaRegistrationStatus.CANCELLED
    cancelStatus == 3 -> EktaRegistrationStatus.CANCEL_REJECTED
    applyStatus == 1 -> EktaRegistrationStatus.PENDING
    applyStatus == 2 -> EktaRegistrationStatus.APPROVED
    applyStatus == 3 -> EktaRegistrationStatus.REJECTED
    else -> null
}

/** 我的报名、服务端报名核验与防违约提醒共用的活动记录 */
@Serializable
data class EktaMyActivity(
    val id: Long,
    val name: String,
    val classifyName: String = "",
    val address: String = "",
    val organizationName: String = "",
    val hours: Double = 0.0,
    val startTime: Long = 0L,
    val endTime: Long = 0L,
    val status: Int = 0,
    val applyStatus: Int = 0,
    val signType: Int = 0,
    val signWay: String = "",
    val signSwitch: Int = 0,
    val attendanceType: Int = 0,
    val cancelStatus: Int = 0,
    val grantHours: Double? = null,
) {
    val registrationStatus: EktaRegistrationStatus?
        get() = registrationStatus(applyStatus, cancelStatus)

    val applyStatusLabel: String
        get() = registrationStatus?.label ?: "报名状态未知"

    val statusLabel: String
        get() = ektaActivityStatusLabel(status)

    fun toActivityItem() = EktaActivityItem(
        id = id,
        name = name,
        classifyName = classifyName,
        hours = hours,
        activityStatus = status,
        startTime = startTime,
        endTime = endTime,
        address = address,
        organizationName = organizationName,
    )

    val eligibleForSignReminder: Boolean
        get() = applyStatus == 2 && cancelStatus != 2 && status in 5..7

    /** 已通过报名、未取消且活动尚未结束（待开始或进行中） */
    val isUnattended: Boolean
        get() = eligibleForSignReminder

    val isOngoing: Boolean
        get() = isUnattended && status == 7

    val isUpcoming: Boolean
        get() = isUnattended && status in 5..6

    /** 报名待审核且尚未结束 */
    val isPendingApproval: Boolean
        get() = applyStatus == 1 && cancelStatus != 2 && status in 5..7

    fun needsSignReminder(nowMs: Long): Boolean = eligibleForSignReminder && endTime > nowMs
}

/** 已报名活动概览计数，用于顶部角标、杂项入口和「已报名」页概览卡 */
data class EktaRegistrationSummary(
    val unattendedCount: Int = 0,
    val ongoingCount: Int = 0,
    val upcomingCount: Int = 0,
    val pendingCount: Int = 0,
) {
    companion object {
        fun from(activities: List<EktaMyActivity>): EktaRegistrationSummary {
            var unattended = 0
            var ongoing = 0
            var upcoming = 0
            var pending = 0
            activities.forEach { act ->
                when {
                    act.isUnattended -> {
                        unattended++
                        if (act.isOngoing) ongoing++ else if (act.isUpcoming) upcoming++
                    }
                    act.isPendingApproval -> pending++
                }
            }
            return EktaRegistrationSummary(
                unattendedCount = unattended,
                ongoingCount = ongoing,
                upcomingCount = upcoming,
                pendingCount = pending,
            )
        }
    }
}

data class EktaAttachment(
    val id: Long,
    val name: String,
    val size: Long,
    val url: String,
)

data class EktaActivityNotice(
    val id: Long,
    val title: String,
    val content: String,
    val time: Long,
)

/** 报名附加材料项（/activity/material/list） */
data class EktaMaterialField(
    val fieldId: Long,
    val fieldName: String,
    val fieldType: Int = 1,
    val isTeam: Int = 0,
    val value: String = "",
    val valueTitle: String = "",
)

/** 活动详情（整合非成员与已报名成员视角） */
data class EktaActivityDetail(
    val id: Long,
    val name: String,
    val classifyName: String = "",
    val hours: Double = 0.0,
    val activityStatus: Int = 0,
    val enrollStartTime: Long = 0L,
    val enrollEndTime: Long = 0L,
    val startTime: Long = 0L,
    val endTime: Long = 0L,
    val joinMemberCount: Int = 0,
    val peopleLimit: Int = 0,
    val address: String = "",
    val organizationName: String = "",
    val organizer: String = "",
    val managerName: String = "",
    val contact: String = "",
    val introduce: String = "",
    val limitTypeName: String = "",
    val signWay: String = "",
    val signAudit: Int = 0,
    val attendanceType: Int = 0,
    val isLeave: Int = 0,
    val isSubmitWork: Int = 0,
    val honestLimit: Int? = null,
    val memberIdentity: Int = 0,
    val applyStatus: Int = 0,
    val cancelStatus: Int = 0,
    val collegeNames: List<String> = emptyList(),
    val organizationNames: List<String> = emptyList(),
    val attachments: List<EktaAttachment> = emptyList(),
    val notices: List<EktaActivityNotice> = emptyList(),
    val materials: List<EktaMaterialField> = emptyList(),
) {
    val statusLabel: String
        get() = ektaActivityStatusLabel(activityStatus)

    val registrationStatus: EktaRegistrationStatus?
        get() = registrationStatus(applyStatus, cancelStatus)

    val isEnrolled: Boolean
        get() = cancelStatus != 2 && applyStatus != 3 && (memberIdentity >= 1 || applyStatus == 1 || applyStatus == 2)

    val enrollStatusLabel: String
        get() = registrationStatus?.label ?: if (memberIdentity >= 1) "已报名" else "未报名"

    val canCancelEnrollment: Boolean
        get() = isEnrolled && activityStatus in 4..6 && cancelStatus != 1

    val canScan: Boolean
        get() = isEnrolled && activityStatus in 5..7 && applyStatus != 1
}

/** 报名 / 取消报名的服务端二次核验结果 */
data class EktaEnrollVerification(
    val enrolled: Boolean,
    val verifiedByServer: Boolean,
    val identity: Int = 0,
    val applyStatus: Int = 0,
    val message: String,
)

/** 扫码签到/签退解析载荷 */
data class EktaQrSignPayload(
    val activityId: String,
    val userId: String,
    /** 1 = 签到（waitSign），2 = 签退（sign） */
    val type: Int,
    val sp: String,
) {
    val actionLabel: String
        get() = when (type) {
            1 -> "签到"
            2 -> "签退"
            else -> "签到/签退"
        }
}

sealed interface EktaQrParseResult {
    data class SignInOut(val payload: EktaQrSignPayload) : EktaQrParseResult
    data class ActivityShare(val activityId: Long) : EktaQrParseResult
    data class Invalid(val reason: String) : EktaQrParseResult
}

fun ektaActivityStatusLabel(status: Int): String = when (status) {
    1 -> "活动待审核"
    3 -> "活动被驳回"
    4 -> "报名未开始"
    5 -> "报名中"
    6 -> "待开始"
    7 -> "进行中"
    8 -> "已结束"
    9 -> "完结审核中"
    10 -> "完结被驳回"
    11, 12 -> "已完结"
    else -> "状态 $status"
}

/** 诚信等级区间 */
data class EktaCreditTier(
    val grade: String,
    val minScore: Int,
    val maxScore: Int,
    val minViolateNumber: Int,
    val maxViolateNumber: Int?,
)

/** 诚信分概览与黑名单规则 */
data class EktaCreditSummary(
    val credit: Double = 100.0,
    val faithUpdateTime: Long = 0L,
    val blacklistActive: Boolean = false,
    val blacklistDays: Int = 10,
    val blacklistThreshold: Int = 5,
    val tiers: List<EktaCreditTier> = emptyList(),
) {
    val currentGrade: String
        get() {
            val matched = tiers.firstOrNull { credit >= it.minScore && credit <= it.maxScore }
                ?: tiers.firstOrNull { credit >= it.minScore }
            return matched?.grade ?: when {
                credit >= 100.0 -> "完美"
                credit >= 90.0 -> "优异"
                credit >= 80.0 -> "良好"
                credit >= 70.0 -> "中等"
                credit >= 60.0 -> "一般"
                else -> "较差"
            }
        }
}

/** 诚信记录（type=1 待履约 / type=2 守信记录 / type=3 违约扣分） */
data class EktaCreditRecord(
    val relationId: Long,
    val relationName: String,
    val classifyName: String = "",
    val sourceType: Int = 2,
    val amount: Double = 0.0,
    val operator: String = "",
    val startTime: Long = 0L,
    val endTime: Long = 0L,
    val ctime: Long = 0L,
    val status: Int = 0,
    val attendanceType: Int = 0,
    val appealId: String = "",
    val appealStatus: Int = 0,
    val comment: String = "",
) {
    val appealStatusLabel: String?
        get() = when (appealStatus) {
            1 -> "申诉待审核"
            2 -> "申诉已通过"
            3 -> "申诉被驳回"
            else -> null
        }

    val canAppeal: Boolean
        get() = appealStatus == 0 || appealStatus == 3
}

/** 奖励项目申报记录（/project/request/list1） */
data class EktaRewardRecord(
    val id: Long,
    val projectName: String,
    val optionName: String = "",
    val classifyName: String = "",
    val hours: Double = 0.0,
    val optionHours: Double = 0.0,
    val status: Int = 0,
    val startTime: Long = 0L,
    val endTime: Long = 0L,
    val ltime: Long = 0L,
    val remark: String = "",
    val limitTypeName: String = "",
) {
    val statusLabel: String
        get() = when (status) {
            0 -> "已撤销"
            1 -> "待审核"
            2 -> "已通过"
            3 -> "被驳回"
            else -> "状态 $status"
        }
}

/** 可在线申报的奖励项目目录条目（/project/home/page/list） */
data class EktaDeclarableProject(
    val id: Long,
    val name: String,
    val classifyName: String = "",
    val applyMembers: Int = 0,
    val optionsCount: Int = 0,
    val status: Int = 1,
    val limitTypeName: String = "",
    val closeApplyRemark: String = "",
)

/** 单个可申报奖项选项（/project/detail/info -> optionList） */
data class EktaProjectOption(
    val id: Long,
    val name: String,
    val hours: Double = 0.0,
    val awardsValid: Int = 1,
    val applyNumber: Int = 1,
    val applyCount: Int = 0,
) {
    val exhausted: Boolean get() = applyNumber > 0 && applyCount >= applyNumber

    val quotaHint: String
        get() {
            val period = when (awardsValid) {
                1 -> "每学期"
                2 -> "每学年"
                else -> "在校期"
            }
            return "${period}可申 $applyNumber 次，已申 $applyCount 次"
        }
}

data class EktaProjectDetail(
    val id: Long,
    val name: String,
    val explains: String = "",
    val options: List<EktaProjectOption> = emptyList(),
)

/** 已上传的申报证明材料（POST /import/upload/image） */
data class EktaUploadedProof(
    val url: String,
    val name: String,
    val size: Long,
    /** 1=图片, 3=doc/docx, 4=xls/xlsx, 5=pdf, 6=其他 */
    val type: Int = 1,
)

/** 二课系统通知条目（/message/notice/list） */
data class EktaNoticeItem(
    val id: Long,
    val subTypeName: String = "",
    val content: String = "",
    val ctime: Long = 0L,
    val isRead: Boolean = false,
)

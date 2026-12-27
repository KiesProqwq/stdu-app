package top.kiespro.stdu.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import top.kiespro.stdu.data.academic.TermCalculator
import top.kiespro.stdu.data.academic.TermSpec
import top.kiespro.stdu.data.model.*
import top.kiespro.stdu.data.news.JwcChannel
import java.time.LocalDate

const val DEFAULT_BASE_URL = "https://jw.stdu.edu.cn"

data class AppSettings(
    val account: String = "",
    val passwordEnc: String = "",
    /** 加密保存的统一身份认证 / SSO 会话 Cookie（JSON），支持扫码与网页登录持久化 */
    val stduCookiesEnc: String = "",
    /** 登录方式：password / wechat / webview */
    val loginChannel: String = "password",
    val baseUrl: String = DEFAULT_BASE_URL,
    val rememberPassword: Boolean = true,
    val autoSync: Boolean = true,
    val predictiveBack: Boolean = false,
    /** 外观：system / light / dark */
    val themeMode: String = "system",
    /** 自定义主题主色 ARGB（默认 #174B8E） */
    val themeColorArgb: Int = top.kiespro.stdu.ui.theme.DEFAULT_THEME_SEED_ARGB,
    /** Android 12+ Material You 壁纸动态取色 */
    val useDynamicColor: Boolean = false,
    val welcomeInitialized: Boolean = false,
    val welcomeCompleted: Boolean = false,
    val welcomeStep: Int = 0,
    /** 0 表示自动推算学期起始日 */
    val termStartEpochDay: Long = 0L,
    val termStartXnm: Int = 0,
    val termStartTerm: Int = 0,
    val lastXnm: Int = 0,
    val lastTerm: Int = 0,
    val lastSyncAt: Long = 0L,
    val periodTimesJson: String = "",
    val periodProfilesJson: String = "",
    val activePeriodProfileId: String = PROFILE_STANDARD_800,
    /** 全局所在校区："2"=龙山校区，"1"=石家庄铁道大学本部校区，空表示自动推算 */
    val campusId: String = "",
    /** 学期总周数（默认 16 周） */
    val termWeeks: Int = 16,
    /** 课表是否显示周六周日（默认开） */
    val showWeekend: Boolean = true,
    /** 上课前 20 分钟灵动岛提醒（Android 16+ 原生 Live Updates / 低版本常驻进度通知，默认开） */
    val courseLiveIslandEnabled: Boolean = true,
    /** 首页顶部问候语是否显示称呼（默认关，仅显示“午安。”等时间问候） */
    val showGreetingName: Boolean = false,
    /** 首页问候自定义称呼（留空时，若开启显示称呼则默认使用教务姓名或“同学”） */
    val greetingName: String = "",
    /** 杂项页精简紧凑布局：隐藏各项描述文字并收紧间距（默认关） */
    val compactMiscLayout: Boolean = false,
    val newsRemindersEnabled: Boolean = true,
    val mutedNewsChannels: Set<String> = emptySet(),
    /** 门禁身份码防截屏保护（FLAG_SECURE）：默认开启，防止长期卡号模板截屏泄露 */
    val identityQrPreventScreenshot: Boolean = true,
    /** 杂项页大分类顺序（分类 ID 列表；空列表表示默认顺序） */
    val miscSectionOrder: List<String> = emptyList(),
    /** 杂项页小分类顺序（入口 ID 列表，仅影响各分类内部排序；空列表表示默认顺序） */
    val miscEntryOrder: List<String> = emptyList(),
    /** 杂项页显隐覆写（入口 ID → 是否显示；未覆写时按当前校区默认规则） */
    val miscVisibilityOverrides: Map<String, Boolean> = emptyMap(),
    /** 本地隐藏的课程（stableKey 集合，仅影响显示，不影响同步数据） */
    val hiddenCourses: Set<String> = emptySet(),
    /** 桌面 Widget 课程显示简称（课名→简称） */
    val nameOverrides: Map<String, String> = emptyMap(),
    /** 每门课的本地标签：类型 / 学分 / 硬核标记（统计页画像用） */
    val courseMeta: Map<String, CourseMeta> = emptyMap(),
    /** 总学费（元），用于学费回本统计 */
    val tuitionFee: Int = 6000,
    /** 用户手动添加的课程（本地，与教务课表合并显示） */
    val customCourses: List<top.kiespro.stdu.data.model.CustomCourse> = emptyList(),
    /** 统计页「空闲时间块分析」：用户手动添加的每周重复事务占用 */
    val busyBlocks: List<BusyBlock> = emptyList(),
    /** 推迟更新提醒的截止时间戳（毫秒）；早于此时间时不自动弹出更新提示，手动检查仍弹出 */
    val updateSnoozeUntilAt: Long = 0L,
    /** 上次检查更新的时间（毫秒） */
    val lastUpdateCheckAt: Long = 0L,
    /** 用户已查看或关闭过更新日志提示的最高 versionCode（0 表示尚未记录） */
    val lastSeenChangelogVersionCode: Int = 0,
    /** 匿名社区与消息收信标识（基于应用签名隔离的 ANDROID_ID 单向哈希，重装不变，不关联学号） */
    val communityUserId: String = "",
    /** 老版本随机 UUID 升级到稳定设备哈希后的待合并旧 ID（服务端合并成功后自动清空） */
    val pendingLegacyCommunityUserId: String = "",
    /** 公开留言室上次使用的昵称（留空即匿名同学） */
    val guestbookNickname: String = "",
    /** 是否已弹出过「用户体验改进计划」首次授权询问 */
    val uxImprovementPrompted: Boolean = false,
    /** 是否同意加入「用户体验改进计划」（默认关闭：未授权时仅匿名统计使用人数，不收集机型与设置） */
    val uxImprovementEnabled: Boolean = false,
    /** 是否已明示同意隐私政策与用户协议（同意前不触发社区联网同步） */
    val legalAccepted: Boolean = false,
    /** 用户主动删除社区与反馈数据后暂停后台社区心跳，直到重新进入社区启用 */
    val communitySyncPaused: Boolean = false,
) {
    val hasAuthCredential: Boolean get() = passwordEnc.isNotBlank() || stduCookiesEnc.isNotBlank()

    fun hasTermStartFor(term: TermSpec): Boolean {
        if (termStartEpochDay <= 0) return false
        val ownerXnm = termStartXnm.takeIf { it > 0 } ?: lastXnm
        val ownerTerm = termStartTerm.takeIf { it > 0 } ?: lastTerm
        return ownerXnm == term.xnm && ownerTerm == term.term
    }

    fun termStartFor(term: TermSpec): LocalDate =
        if (hasTermStartFor(term)) runCatching { LocalDate.ofEpochDay(termStartEpochDay) }
            .getOrElse { TermCalculator.defaultTermStart(term.xnm, term.term) }
        else TermCalculator.defaultTermStart(term.xnm, term.term)

    fun periodProfiles(): List<PeriodProfile> {
        val builtins = builtinPeriodProfiles()
        val saved = if (periodProfilesJson.isBlank()) emptyList()
        else runCatching {
            json.decodeFromString(ListSerializer(PeriodProfile.serializer()), periodProfilesJson)
        }.getOrDefault(emptyList())
        val savedById = saved.associateBy { it.id }
        val mergedBuiltins = builtins.map { b ->
            savedById[b.id]?.let { custom ->
                if (isLegacy12PeriodBuiltin(b.id, custom.periods)) b
                else b.copy(periods = padPeriods(custom.periods, b.periods))
            } ?: b
        }
        val builtinIds = builtins.mapTo(HashSet()) { it.id }
        val customs = saved.filter { it.id !in builtinIds }.map { it.copy(periods = it.periods.sortedBy { p -> p.period }, builtin = false) }
        return mergedBuiltins + customs
    }

    fun activePeriodProfile(): PeriodProfile {
        val all = periodProfiles()
        return all.firstOrNull { it.id == activePeriodProfileId } ?: all.first()
    }

    /** 解析生效校区：优先用户全局设定，其次按课表校区自动推算，默认龙山校区 */
    fun effectiveCampusId(scheduleHasLongshan: Boolean? = null): String {
        if (campusId == CAMPUS_LONGSHAN || campusId == CAMPUS_BENBU) return campusId
        if (scheduleHasLongshan != null) return if (scheduleHasLongshan) CAMPUS_LONGSHAN else CAMPUS_BENBU
        return CAMPUS_LONGSHAN
    }

    fun periodTimes(): List<PeriodTime> {
        if (periodProfilesJson.isNotBlank() || activePeriodProfileId != PROFILE_STANDARD_800) {
            return activePeriodProfile().periods
        }
        if (periodTimesJson.isBlank()) return defaultPeriodTimes()
        val saved = runCatching {
            json.decodeFromString(ListSerializer(PeriodTime.serializer()), periodTimesJson)
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return defaultPeriodTimes()
        if (isLegacy12PeriodBuiltin(PROFILE_STANDARD_800, saved)) return defaultPeriodTimes()
        return padPeriods(saved, defaultPeriodTimes())
    }

    /** 自动迁移旧版 12 节预设到最新的校本部 13 节 / 龙山校区 11 节官方作息 */
    private fun isLegacy12PeriodBuiltin(profileId: String, periods: List<PeriodTime>): Boolean =
        periods.size == 12 && (
            (profileId == PROFILE_STANDARD_800 && periods.any { it.period == 5 && it.startHour == 14 }) ||
                (profileId == top.kiespro.stdu.data.model.PROFILE_SHIFT_810 &&
                    periods.any { it.period == 11 && it.startHour == 20 && it.startMinute == 45 })
            )

    fun newsReminderChannels(): Set<JwcChannel> {
        if (!newsRemindersEnabled || miscVisibilityOverrides[MiscEntryId.JWC_INFO.id] == false) return emptySet()
        return JwcChannel.entries.filterTo(mutableSetOf()) { it.id !in mutedNewsChannels }
    }

    private fun padPeriods(saved: List<PeriodTime>, fallback: List<PeriodTime>): List<PeriodTime> {
        if (saved.size >= fallback.size) return saved.sortedBy { it.period }
        val existing = saved.mapTo(HashSet()) { it.period }
        return (saved + fallback.filter { it.period !in existing }).sortedBy { it.period }
    }
}

private val json = Json { ignoreUnknownKeys = true }

private val HIDDEN_SERIALIZER = ListSerializer(String.serializer())
private val strMapSerializer = MapSerializer(String.serializer(), String.serializer())
private val boolMapSerializer = MapSerializer(String.serializer(), Boolean.serializer())
private val metaMapSerializer = MapSerializer(String.serializer(), CourseMeta.serializer())

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "timetable_settings")

class SettingsStore(private val context: Context) {

    private object Keys {
        val account = stringPreferencesKey("account")
        val passwordEnc = stringPreferencesKey("password_enc")
        val stduCookiesEnc = stringPreferencesKey("stdu_cookies_enc")
        val loginChannel = stringPreferencesKey("login_channel")
        val baseUrl = stringPreferencesKey("base_url")
        val rememberPassword = booleanPreferencesKey("remember_password")
        val autoSync = booleanPreferencesKey("auto_sync")
        val predictiveBack = booleanPreferencesKey("predictive_back")
        val themeMode = stringPreferencesKey("theme_mode")
        val themeColorArgb = intPreferencesKey("theme_color_argb")
        val useDynamicColor = booleanPreferencesKey("use_dynamic_color")
        val welcomeInitialized = booleanPreferencesKey("welcome_initialized")
        val welcomeCompleted = booleanPreferencesKey("welcome_completed")
        val welcomeStep = intPreferencesKey("welcome_step")
        val termStart = longPreferencesKey("term_start_epoch_day")
        val termStartXnm = intPreferencesKey("term_start_xnm")
        val termStartTerm = intPreferencesKey("term_start_term")
        val lastXnm = intPreferencesKey("last_xnm")
        val lastTerm = intPreferencesKey("last_term")
        val lastSyncAt = longPreferencesKey("last_sync_at")
        val periodTimes = stringPreferencesKey("period_times_json")
        val periodProfiles = stringPreferencesKey("period_profiles_json")
        val activePeriodProfileId = stringPreferencesKey("active_period_profile_id")
        val campusId = stringPreferencesKey("campus_id")
        val termWeeks = intPreferencesKey("term_weeks")
        val showWeekend = booleanPreferencesKey("show_weekend")
        val courseLiveIslandEnabled = booleanPreferencesKey("course_live_island_enabled")
        val showGreetingName = booleanPreferencesKey("show_greeting_name")
        val greetingName = stringPreferencesKey("greeting_name")
        val compactMiscLayout = booleanPreferencesKey("compact_misc_layout")
        val newsRemindersEnabled = booleanPreferencesKey("news_reminders_enabled")
        val mutedNewsChannels = stringSetPreferencesKey("muted_news_channels")
        val identityQrPreventScreenshot = booleanPreferencesKey("identity_qr_prevent_screenshot")
        val miscSectionOrder = stringPreferencesKey("misc_section_order_json")
        val miscEntryOrder = stringPreferencesKey("misc_entry_order_json")
        val miscVisibilityOverrides = stringPreferencesKey("misc_visibility_overrides_json")
        val hiddenCourses = stringPreferencesKey("hidden_courses_json")
        val nameOverrides = stringPreferencesKey("name_overrides_json")
        val courseMeta = stringPreferencesKey("course_meta_json")
        val tuitionFee = intPreferencesKey("tuition_fee")
        val customCourses = stringPreferencesKey("custom_courses_json")
        val busyBlocks = stringPreferencesKey("busy_blocks_json")
        val updateSnoozeUntilAt = longPreferencesKey("update_snooze_until_at")
        val lastUpdateCheckAt = longPreferencesKey("last_update_check_at")
        val lastSeenChangelogVersionCode = intPreferencesKey("last_seen_changelog_version_code")
        val communityUserId = stringPreferencesKey("community_user_id")
        val pendingLegacyCommunityUserId = stringPreferencesKey("pending_legacy_community_user_id")
        val guestbookNickname = stringPreferencesKey("guestbook_nickname")
        val uxImprovementPrompted = booleanPreferencesKey("ux_improvement_prompted")
        val uxImprovementEnabled = booleanPreferencesKey("ux_improvement_enabled")
        val legalAccepted = booleanPreferencesKey("legal_accepted")
        val communitySyncPaused = booleanPreferencesKey("community_sync_paused")
    }

    val flow: Flow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            account = p[Keys.account].orEmpty(),
            passwordEnc = p[Keys.passwordEnc].orEmpty(),
            stduCookiesEnc = p[Keys.stduCookiesEnc].orEmpty(),
            loginChannel = p[Keys.loginChannel]?.takeIf { it.isNotBlank() } ?: "password",
            baseUrl = p[Keys.baseUrl]?.takeIf { it.isNotBlank() } ?: DEFAULT_BASE_URL,
            rememberPassword = p[Keys.rememberPassword] ?: true,
            autoSync = p[Keys.autoSync] ?: true,
            predictiveBack = p[Keys.predictiveBack] ?: false,
            themeMode = p[Keys.themeMode] ?: "system",
            themeColorArgb = p[Keys.themeColorArgb] ?: top.kiespro.stdu.ui.theme.DEFAULT_THEME_SEED_ARGB,
            useDynamicColor = p[Keys.useDynamicColor] ?: false,
            welcomeInitialized = p[Keys.welcomeInitialized] ?: false,
            welcomeCompleted = p[Keys.welcomeCompleted] ?: false,
            welcomeStep = (p[Keys.welcomeStep] ?: 0).coerceIn(0, WelcomeProgress.LAST_STEP),
            termStartEpochDay = p[Keys.termStart] ?: 0L,
            termStartXnm = p[Keys.termStartXnm] ?: 0,
            termStartTerm = p[Keys.termStartTerm] ?: 0,
            lastXnm = p[Keys.lastXnm] ?: 0,
            lastTerm = p[Keys.lastTerm] ?: 0,
            lastSyncAt = p[Keys.lastSyncAt] ?: 0L,
            periodTimesJson = p[Keys.periodTimes].orEmpty(),
            periodProfilesJson = p[Keys.periodProfiles].orEmpty(),
            activePeriodProfileId = p[Keys.activePeriodProfileId]?.takeIf { it.isNotBlank() } ?: PROFILE_STANDARD_800,
            campusId = p[Keys.campusId].orEmpty(),
            termWeeks = (p[Keys.termWeeks] ?: 16).coerceIn(4, 30),
            showWeekend = p[Keys.showWeekend] ?: true,
            courseLiveIslandEnabled = p[Keys.courseLiveIslandEnabled] ?: true,
            showGreetingName = p[Keys.showGreetingName] ?: false,
            greetingName = p[Keys.greetingName].orEmpty(),
            compactMiscLayout = p[Keys.compactMiscLayout] ?: false,
            newsRemindersEnabled = p[Keys.newsRemindersEnabled] ?: true,
            mutedNewsChannels = p[Keys.mutedNewsChannels].orEmpty(),
            identityQrPreventScreenshot = p[Keys.identityQrPreventScreenshot] ?: true,
            miscSectionOrder = p[Keys.miscSectionOrder]
                ?.let { raw -> runCatching { json.decodeFromString(HIDDEN_SERIALIZER, raw) }.getOrNull() }
                ?: emptyList(),
            miscEntryOrder = p[Keys.miscEntryOrder]
                ?.let { raw -> runCatching { json.decodeFromString(HIDDEN_SERIALIZER, raw) }.getOrNull() }
                ?: emptyList(),
            miscVisibilityOverrides = p[Keys.miscVisibilityOverrides]
                ?.let { raw -> runCatching { json.decodeFromString(boolMapSerializer, raw) }.getOrNull() }
                ?: emptyMap(),
            hiddenCourses = p[Keys.hiddenCourses]
                ?.let { raw -> runCatching { json.decodeFromString(HIDDEN_SERIALIZER, raw) }.getOrNull() }
                ?.toSet()
                ?: emptySet(),
            courseMeta = p[Keys.courseMeta]
                ?.let { raw ->
                    runCatching {
                        json.decodeFromString(metaMapSerializer, raw)
                    }.getOrNull()
                }
                ?: emptyMap(),
            tuitionFee = p[Keys.tuitionFee] ?: 6000,
            customCourses = p[Keys.customCourses]
                ?.let { raw ->
                    runCatching {
                        Json.decodeFromString(ListSerializer(top.kiespro.stdu.data.model.CustomCourse.serializer()), raw)
                    }.getOrNull()
                }
                ?: emptyList(),
            nameOverrides = p[Keys.nameOverrides]
                ?.let { raw ->
                    runCatching {
                        Json.decodeFromString(strMapSerializer, raw)
                    }.getOrNull()
                }
                ?: emptyMap(),
            busyBlocks = p[Keys.busyBlocks]
                ?.let { raw ->
                    runCatching {
                        json.decodeFromString(ListSerializer(BusyBlock.serializer()), raw)
                    }.getOrNull()
                }
                ?: emptyList(),
            updateSnoozeUntilAt = p[Keys.updateSnoozeUntilAt] ?: 0L,
            lastUpdateCheckAt = p[Keys.lastUpdateCheckAt] ?: 0L,
            lastSeenChangelogVersionCode = p[Keys.lastSeenChangelogVersionCode] ?: 0,
            communityUserId = p[Keys.communityUserId].orEmpty(),
            pendingLegacyCommunityUserId = p[Keys.pendingLegacyCommunityUserId].orEmpty(),
            guestbookNickname = p[Keys.guestbookNickname].orEmpty(),
            uxImprovementPrompted = p[Keys.uxImprovementPrompted] ?: false,
            uxImprovementEnabled = p[Keys.uxImprovementEnabled] ?: false,
            legalAccepted = p[Keys.legalAccepted] ?: (p[Keys.welcomeCompleted] ?: false),
            communitySyncPaused = p[Keys.communitySyncPaused] ?: false,
        )
    }

    suspend fun first(): AppSettings = flow.first()

    suspend fun initializeWelcome(hasExistingProfile: Boolean, currentVersionCode: Int = 0) = context.dataStore.edit { p ->
        if (p[Keys.welcomeInitialized] != true) {
            val progress = WelcomeProgress.resolve(false, false, 0, hasExistingProfile)
            p[Keys.welcomeInitialized] = true
            p[Keys.welcomeCompleted] = progress.completed
            p[Keys.welcomeStep] = progress.step
            if (progress.completed && p[Keys.legalAccepted] == null) {
                p[Keys.legalAccepted] = true
            }
            // 全新安装默认记录当前版本，避免首装误显示「已更新」；旧版升级保持 0 以触发更新日志提示
            if (!hasExistingProfile && currentVersionCode > 0 && p[Keys.lastSeenChangelogVersionCode] == null) {
                p[Keys.lastSeenChangelogVersionCode] = currentVersionCode
            }
        }
    }

    suspend fun setWelcomeStep(step: Int) = context.dataStore.edit {
        it[Keys.welcomeStep] = step.coerceIn(0, WelcomeProgress.LAST_STEP)
    }

    suspend fun completeWelcome() = context.dataStore.edit {
        it[Keys.welcomeInitialized] = true
        it[Keys.welcomeCompleted] = true
        it[Keys.welcomeStep] = WelcomeProgress.LAST_STEP
    }

    suspend fun restartWelcome() = context.dataStore.edit {
        it[Keys.welcomeInitialized] = true
        it[Keys.welcomeCompleted] = false
        it[Keys.welcomeStep] = 0
    }

    suspend fun saveCredentials(account: String, password: String?, baseUrl: String, remember: Boolean) {
        val encryptedPassword = if (password != null && remember) {
            runCatching { Crypto.encrypt(password) }.getOrNull()?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        context.dataStore.edit { p ->
            val sameAccount = p[Keys.account] == account
            p[Keys.account] = account
            if (password != null && remember) {
                if (encryptedPassword != null) {
                    p[Keys.passwordEnc] = encryptedPassword
                } else if (!sameAccount) {
                    p.remove(Keys.passwordEnc)
                }
                // 加密失败且同账号时保留旧密文，避免写入空串覆盖或让未加 try/catch 的登录协程崩溃
            } else {
                p.remove(Keys.passwordEnc)
            }
            p[Keys.loginChannel] = "password"
            p[Keys.baseUrl] = baseUrl
            p[Keys.rememberPassword] = remember
        }
    }

    /** 保存统一身份认证 / SSO 会话 Cookie（用于微信扫码、网页/WebVPN 登录及密码登录后的会话复用）。 */
    suspend fun saveSessionCookies(
        account: String,
        cookiesJson: String,
        channel: String? = null,
        baseUrl: String? = null,
    ) {
        val encryptedCookies = if (cookiesJson.isNotBlank()) {
            try {
                Crypto.encrypt(cookiesJson).also {
                    check(it.isNotBlank()) { "会话凭据加密结果为空，请重试" }
                }
            } catch (e: Exception) {
                throw IllegalStateException("会话凭据加密保存失败，请重试", e)
            }
        } else {
            null
        }
        context.dataStore.edit { p ->
            if (account.isNotBlank()) p[Keys.account] = account
            if (encryptedCookies != null) {
                p[Keys.stduCookiesEnc] = encryptedCookies
            } else {
                p.remove(Keys.stduCookiesEnc)
            }
            if (!channel.isNullOrBlank()) p[Keys.loginChannel] = channel
            if (!baseUrl.isNullOrBlank()) p[Keys.baseUrl] = baseUrl
        }
    }

    suspend fun setBaseUrl(value: String) = context.dataStore.edit { it[Keys.baseUrl] = value }
    suspend fun setAutoSync(value: Boolean) = context.dataStore.edit { it[Keys.autoSync] = value }
    suspend fun setPredictiveBack(value: Boolean) = context.dataStore.edit { it[Keys.predictiveBack] = value }
    suspend fun setThemeMode(value: String) = context.dataStore.edit { it[Keys.themeMode] = value }
    suspend fun setThemeColorArgb(value: Int) = context.dataStore.edit { it[Keys.themeColorArgb] = value }
    suspend fun setUseDynamicColor(value: Boolean) = context.dataStore.edit { it[Keys.useDynamicColor] = value }
    suspend fun setCampusId(value: String) = context.dataStore.edit { p ->
        if (value.isBlank()) {
            p.remove(Keys.campusId)
        } else {
            p[Keys.campusId] = value
            defaultPeriodProfileIdForCampus(value)?.let { profileId ->
                applyPeriodProfile(p, profileId)
            }
        }
    }
    suspend fun setShowGreetingName(value: Boolean) = context.dataStore.edit {
        it[Keys.showGreetingName] = value
    }
    suspend fun setCompactMiscLayout(value: Boolean) = context.dataStore.edit {
        it[Keys.compactMiscLayout] = value
    }
    suspend fun setNewsRemindersEnabled(value: Boolean) = context.dataStore.edit {
        it[Keys.newsRemindersEnabled] = value
    }
    suspend fun setNewsChannelReminder(channel: JwcChannel, enabled: Boolean) = context.dataStore.edit {
        val muted = it[Keys.mutedNewsChannels].orEmpty()
        it[Keys.mutedNewsChannels] = if (enabled) muted - channel.id else muted + channel.id
    }
    suspend fun setIdentityQrPreventScreenshot(value: Boolean) = context.dataStore.edit {
        it[Keys.identityQrPreventScreenshot] = value
    }
    suspend fun setMiscSectionOrder(order: List<String>) = context.dataStore.edit {
        if (order.isEmpty()) it.remove(Keys.miscSectionOrder)
        else it[Keys.miscSectionOrder] = json.encodeToString(HIDDEN_SERIALIZER, order)
    }
    suspend fun setMiscEntryOrder(order: List<String>) = context.dataStore.edit {
        if (order.isEmpty()) it.remove(Keys.miscEntryOrder)
        else it[Keys.miscEntryOrder] = json.encodeToString(HIDDEN_SERIALIZER, order)
    }
    suspend fun setMiscEntryVisible(entry: MiscEntryId, visible: Boolean, campusId: String) = context.dataStore.edit { p ->
        val current = p[Keys.miscVisibilityOverrides]
            ?.let { raw -> runCatching { json.decodeFromString(boolMapSerializer, raw) }.getOrNull() }
            ?: emptyMap()
        val next = MiscLayoutPolicy.toggleVisibility(entry, visible, campusId, current)
        if (next.isEmpty()) p.remove(Keys.miscVisibilityOverrides)
        else p[Keys.miscVisibilityOverrides] = json.encodeToString(boolMapSerializer, next)
    }
    suspend fun resetMiscLayout() = context.dataStore.edit {
        it.remove(Keys.miscSectionOrder)
        it.remove(Keys.miscEntryOrder)
        it.remove(Keys.miscVisibilityOverrides)
    }
    suspend fun setGreetingName(name: String, enableShowIfNonBlank: Boolean = false) = context.dataStore.edit {
        val clean = name.trim().take(20)
        if (clean.isEmpty()) it.remove(Keys.greetingName)
        else {
            it[Keys.greetingName] = clean
            if (enableShowIfNonBlank) it[Keys.showGreetingName] = true
        }
    }
    suspend fun setTermStartEpochDay(value: Long, term: TermSpec) = context.dataStore.edit {
        it[Keys.termStart] = value
        it[Keys.termStartXnm] = term.xnm
        it[Keys.termStartTerm] = term.term
    }

    suspend fun setLastSync(xnm: Int, term: Int, at: Long) = context.dataStore.edit {
        val previousRank = (it[Keys.lastXnm] ?: 0) * 3 + (it[Keys.lastTerm] ?: 0)
        val incomingRank = xnm * 3 + term
        if (incomingRank > previousRank || (incomingRank == previousRank && at >= (it[Keys.lastSyncAt] ?: 0L))) {
            if ((it[Keys.termStart] ?: 0L) > 0 && it[Keys.termStartXnm] == null && previousRank > 0) {
                it[Keys.termStartXnm] = it[Keys.lastXnm] ?: 0
                it[Keys.termStartTerm] = it[Keys.lastTerm] ?: 0
            }
            it[Keys.lastXnm] = xnm
            it[Keys.lastTerm] = term
            it[Keys.lastSyncAt] = at
        }
    }

    suspend fun setPeriodTimes(list: List<PeriodTime>) = context.dataStore.edit { p ->
        val sorted = list.sortedBy { it.period }
        p[Keys.periodTimes] = json.encodeToString(ListSerializer(PeriodTime.serializer()), sorted)
        val curId = p[Keys.activePeriodProfileId]?.takeIf { it.isNotBlank() } ?: PROFILE_STANDARD_800
        val current = decodeProfiles(p[Keys.periodProfiles]).toMutableList()
        val idx = current.indexOfFirst { it.id == curId }
        if (idx >= 0) {
            current[idx] = current[idx].copy(periods = sorted)
        } else {
            val base = builtinPeriodProfiles().firstOrNull { it.id == curId }
            if (base != null) current += base.copy(periods = sorted)
        }
        p[Keys.periodProfiles] = json.encodeToString(ListSerializer(PeriodProfile.serializer()), current)
    }

    suspend fun selectPeriodProfile(id: String) = context.dataStore.edit { p ->
        applyPeriodProfile(p, id)
    }

    private fun applyPeriodProfile(p: MutablePreferences, id: String) {
        val profiles = mergeProfiles(decodeProfiles(p[Keys.periodProfiles]))
        val chosen = profiles.firstOrNull { it.id == id } ?: profiles.first()
        p[Keys.activePeriodProfileId] = chosen.id
        p[Keys.periodTimes] = json.encodeToString(ListSerializer(PeriodTime.serializer()), chosen.periods)
    }

    suspend fun savePeriodProfile(profile: PeriodProfile) = context.dataStore.edit { p ->
        val list = decodeProfiles(p[Keys.periodProfiles]).toMutableList()
        val idx = list.indexOfFirst { it.id == profile.id }
        val clean = profile.copy(periods = profile.periods.sortedBy { it.period })
        if (idx >= 0) list[idx] = clean else list += clean
        p[Keys.periodProfiles] = json.encodeToString(ListSerializer(PeriodProfile.serializer()), list)
        p[Keys.activePeriodProfileId] = clean.id
        p[Keys.periodTimes] = json.encodeToString(ListSerializer(PeriodTime.serializer()), clean.periods)
    }

    suspend fun deletePeriodProfile(id: String) = context.dataStore.edit { p ->
        val builtins = builtinPeriodProfiles().map { it.id }.toSet()
        if (id in builtins) return@edit
        val list = decodeProfiles(p[Keys.periodProfiles]).filterNot { it.id == id }
        p[Keys.periodProfiles] = json.encodeToString(ListSerializer(PeriodProfile.serializer()), list)
        if (p[Keys.activePeriodProfileId] == id) {
            p[Keys.activePeriodProfileId] = PROFILE_STANDARD_800
            val fallback = mergeProfiles(list).first()
            p[Keys.periodTimes] = json.encodeToString(ListSerializer(PeriodTime.serializer()), fallback.periods)
        }
    }

    private fun decodeProfiles(raw: String?): List<PeriodProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(PeriodProfile.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    private fun mergeProfiles(saved: List<PeriodProfile>): List<PeriodProfile> {
        val builtins = builtinPeriodProfiles()
        val byId = saved.associateBy { it.id }
        val builtinIds = builtins.mapTo(HashSet()) { it.id }
        return builtins.map { b -> byId[b.id] ?: b } + saved.filter { it.id !in builtinIds }
    }

    suspend fun setTermWeeks(weeks: Int) = context.dataStore.edit {
        it[Keys.termWeeks] = weeks.coerceIn(4, 30)
    }

    suspend fun setShowWeekend(value: Boolean) = context.dataStore.edit {
        it[Keys.showWeekend] = value
    }

    suspend fun setCourseLiveIslandEnabled(value: Boolean) = context.dataStore.edit {
        it[Keys.courseLiveIslandEnabled] = value
    }

    suspend fun setHiddenCourses(hidden: Set<String>) = context.dataStore.edit {
        if (hidden.isEmpty()) it.remove(Keys.hiddenCourses)
        else it[Keys.hiddenCourses] = json.encodeToString(HIDDEN_SERIALIZER, hidden.toList())
    }

    /** 设置课程标签（类型/学分/硬核） */
    suspend fun setCourseMeta(fullName: String, meta: CourseMeta) = context.dataStore.edit { p ->
        val cur = runCatching {
            json.decodeFromString(metaMapSerializer, p[Keys.courseMeta] ?: "{}")
        }.getOrNull() ?: emptyMap()
        p[Keys.courseMeta] = json.encodeToString(metaMapSerializer, cur + (fullName to meta))
    }

    /** 仅更新单门课程的手动色卡与图标覆盖，保留已有类型/学分等元数据 */
    suspend fun setCourseStyle(fullName: String, colorIndex: Int?, iconKey: String?) = context.dataStore.edit { p ->
        val cur = runCatching {
            json.decodeFromString(metaMapSerializer, p[Keys.courseMeta] ?: "{}")
        }.getOrNull() ?: emptyMap()
        val existing = cur[fullName]
        val updated = (existing ?: CourseMeta(type = CourseType.infer(fullName))).copy(
            colorIndex = colorIndex,
            iconKey = iconKey,
        )
        p[Keys.courseMeta] = json.encodeToString(metaMapSerializer, cur + (fullName to updated))
    }

    /** 添加/删除用户手动课程 */
    suspend fun addCustomCourse(c: top.kiespro.stdu.data.model.CustomCourse) = context.dataStore.edit { p ->
        val cur = runCatching {
            Json.decodeFromString(ListSerializer(top.kiespro.stdu.data.model.CustomCourse.serializer()), p[Keys.customCourses] ?: "[]")
        }.getOrNull() ?: emptyList()
        p[Keys.customCourses] = json.encodeToString(
            ListSerializer(top.kiespro.stdu.data.model.CustomCourse.serializer()),
            cur + c,
        )
    }

    suspend fun removeCustomCourse(c: top.kiespro.stdu.data.model.CustomCourse) = context.dataStore.edit { p ->
        val cur = runCatching {
            Json.decodeFromString(ListSerializer(top.kiespro.stdu.data.model.CustomCourse.serializer()), p[Keys.customCourses] ?: "[]")
        }.getOrNull() ?: emptyList()
        val next = cur.filterNot { it == c }
        if (next.isEmpty()) p.remove(Keys.customCourses)
        else p[Keys.customCourses] = json.encodeToString(
            ListSerializer(top.kiespro.stdu.data.model.CustomCourse.serializer()),
            next,
        )
    }

    /** 设置总学费（元） */
    suspend fun setTuitionFee(fee: Int) = context.dataStore.edit {
        it[Keys.tuitionFee] = fee.coerceIn(0, 1_000_000)
    }

    /** 设置事务占用列表（空闲时间块分析用；空列表则清除 key） */
    suspend fun setBusyBlocks(list: List<BusyBlock>) = context.dataStore.edit {
        if (list.isEmpty()) it.remove(Keys.busyBlocks)
        else it[Keys.busyBlocks] = json.encodeToString(ListSerializer(BusyBlock.serializer()), list)
    }

    /** 设置某门课在桌面 Widget 上的显示简称（short 为空则恢复全称） */
    suspend fun setNameOverride(fullName: String, short: String) = context.dataStore.edit { p ->
        val cur = runCatching {
            Json.decodeFromString(strMapSerializer, p[Keys.nameOverrides] ?: "{}")
        }.getOrNull() ?: emptyMap()
        val next = if (short.isBlank()) cur - fullName else cur + (fullName to short)
        if (next.isEmpty()) p.remove(Keys.nameOverrides)
        else p[Keys.nameOverrides] = json.encodeToString(strMapSerializer, next)
    }

    /** 推迟自动更新提醒直到指定时间戳（毫秒） */
    suspend fun setUpdateSnoozeUntil(untilAt: Long) = context.dataStore.edit {
        it[Keys.updateSnoozeUntilAt] = untilAt
    }

    /** 记录一次检查更新的时间（自动检查的频控用） */
    suspend fun setLastUpdateCheckAt(at: Long) = context.dataStore.edit {
        it[Keys.lastUpdateCheckAt] = at
    }

    /** 记录用户已查看或关闭过某版本的更新日志提示 */
    suspend fun setLastSeenChangelogVersionCode(versionCode: Int) = context.dataStore.edit { p ->
        val current = p[Keys.lastSeenChangelogVersionCode] ?: 0
        if (versionCode > current) {
            p[Keys.lastSeenChangelogVersionCode] = versionCode
        }
    }

    /**
     * 获取或生成稳定匿名用户 ID（基于 ANDROID_ID 单向加盐哈希，重装去重）；
     * 若本机此前保存的是旧版随机 UUID，则自动记录为待合并旧 ID，下次心跳由服务端无缝合并。
     */
    suspend fun ensureCommunityUserId(): String {
        val rawAndroidId = runCatching {
            android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ANDROID_ID,
            )
        }.getOrNull()
        val stableId = top.kiespro.stdu.data.community.CommunityIdGenerator.fromAndroidId(rawAndroidId)
        var resolved = ""
        context.dataStore.edit { p ->
            val existing = p[Keys.communityUserId]?.trim().orEmpty()
            if (stableId != null) {
                if (existing.isNotEmpty() && existing != stableId &&
                    top.kiespro.stdu.data.community.CommunityIdGenerator.isValidUserId(existing) &&
                    p[Keys.pendingLegacyCommunityUserId].isNullOrBlank()
                ) {
                    p[Keys.pendingLegacyCommunityUserId] = existing
                }
                p[Keys.communityUserId] = stableId
                resolved = stableId
            } else if (top.kiespro.stdu.data.community.CommunityIdGenerator.isValidUserId(existing)) {
                resolved = existing
            } else {
                resolved = top.kiespro.stdu.data.community.CommunityIdGenerator.randomFallback()
                p[Keys.communityUserId] = resolved
            }
        }
        return resolved
    }

    /** 服务端完成旧随机 ID 合并后清空待迁移标记。 */
    suspend fun clearPendingLegacyCommunityUserId() = context.dataStore.edit {
        it.remove(Keys.pendingLegacyCommunityUserId)
    }

    /** 记住公开留言室昵称（留空则清除，恢复默认匿名）。 */
    suspend fun setGuestbookNickname(nickname: String) = context.dataStore.edit { p ->
        val clean = nickname.trim().take(20)
        if (clean.isEmpty()) p.remove(Keys.guestbookNickname) else p[Keys.guestbookNickname] = clean
    }

    /** 保存用户对「用户体验改进计划」的选择（同时标记已完成首次弹窗询问）。 */
    suspend fun setUxImprovementConsent(enabled: Boolean) = context.dataStore.edit { p ->
        p[Keys.uxImprovementPrompted] = true
        p[Keys.uxImprovementEnabled] = enabled
    }

    /** 记录用户已明示同意隐私政策与用户协议。 */
    suspend fun setLegalAccepted(accepted: Boolean) = context.dataStore.edit { p ->
        p[Keys.legalAccepted] = accepted
    }

    /** 删除社区数据后暂停或恢复后台社区心跳同步。 */
    suspend fun setCommunitySyncPaused(paused: Boolean) = context.dataStore.edit { p ->
        p[Keys.communitySyncPaused] = paused
    }

    /** 仅清除本机加密保存的教务密码，保留当前 SSO 会话与课表缓存。 */
    suspend fun clearSavedPassword() = context.dataStore.edit { p ->
        p.remove(Keys.passwordEnc)
        p[Keys.rememberPassword] = false
        if (p[Keys.loginChannel] == "password" && !p[Keys.stduCookiesEnc].isNullOrBlank()) {
            p[Keys.loginChannel] = "webview"
        }
    }

    /**
     * 校验本地密文凭据是否可被当前设备 Keystore 解密；
     * 若密钥已重置或由旧备份恢复导致无法解密，自动清除损坏密文以免界面误判为仍有有效凭据。
     */
    suspend fun purgeUndecryptableCredentials(
        canDecrypt: (String) -> Boolean = { encoded -> runCatching { Crypto.decrypt(encoded) }.isSuccess },
    ): Boolean {
        var purged = false
        context.dataStore.edit { p ->
            val pw = p[Keys.passwordEnc].orEmpty()
            if (pw.isNotBlank() && !canDecrypt(pw)) {
                p.remove(Keys.passwordEnc)
                purged = true
            }
            val cookies = p[Keys.stduCookiesEnc].orEmpty()
            if (cookies.isNotBlank() && !canDecrypt(cookies)) {
                p.remove(Keys.stduCookiesEnc)
                purged = true
            }
        }
        return purged
    }

    suspend fun logout() = context.dataStore.edit {
        it.remove(Keys.account)
        it.remove(Keys.passwordEnc)
        it.remove(Keys.stduCookiesEnc)
        it.remove(Keys.loginChannel)
        it.remove(Keys.lastXnm)
        it.remove(Keys.lastTerm)
        it.remove(Keys.lastSyncAt)
    }
}

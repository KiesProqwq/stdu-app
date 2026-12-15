package top.kiespro.stdu.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.kiespro.stdu.data.local.CourseChangeStore
import top.kiespro.stdu.data.local.Crypto
import top.kiespro.stdu.data.local.ScheduleCache
import top.kiespro.stdu.data.local.SettingsStore
import top.kiespro.stdu.data.model.CachedSchedule
import top.kiespro.stdu.data.model.ChangeType
import top.kiespro.stdu.data.model.CourseBlock
import top.kiespro.stdu.data.model.CourseChange

/**
 * 课表仓库：通过纯 Kotlin [StduAcademicClient] 完成
 * 「石家庄铁道大学统一身份认证 / 正方直连 → 拉取课表」，解析后写入本地缓存。
 */
class ScheduleRepository(
    @Suppress("unused") private val context: Context,
    private val settings: SettingsStore,
    private val cache: ScheduleCache,
    private val changes: CourseChangeStore,
    private val client: StduAcademicClient = StduAcademicClient(),
) {
    private val fetchMutex = Mutex()

    sealed interface SyncOutcome {
        data class Success(val schedule: CachedSchedule) : SyncOutcome
        data class Failure(val message: String) : SyncOutcome
    }

    /**
     * 同步课表。onLog：阶段性进度日志（供登录后的获取进度页展示）。
     * 自动模式（requested == null）下会附带抓取教务系统校历，首次自动填入「第一周的第一天」。
     */
    suspend fun sync(
        requested: TermSpec? = null,
        passwordOverride: String? = null,
        onLog: (String) -> Unit = {},
    ): SyncOutcome = withContext(Dispatchers.IO) {
        try {
            val s = settings.first()
            if (s.account.isBlank()) return@withContext SyncOutcome.Failure("尚未绑定账号")
            val password = passwordOverride?.takeIf { it.isNotEmpty() }
                ?: runCatching { Crypto.decrypt(s.passwordEnc) }.getOrNull().orEmpty()
            val savedCookies = runCatching { Crypto.decrypt(s.stduCookiesEnc) }.getOrNull().orEmpty()
            if (savedCookies.isNotBlank()) {
                client.restoreCookiesIfNeeded(s.account, savedCookies)
            }
            if (password.isBlank() && savedCookies.isBlank() && client.sessionClientFor(s.account) == null) {
                return@withContext SyncOutcome.Failure("本地凭据已失效，请重新登录")
            }

            val calendarTerm = TermCalculator.autoTerm()
            val latestCached = cache.load()
            val cachedTerm = latestCached?.takeIf { it.courses.isNotEmpty() }?.let { TermSpec(it.xnm, it.term) }
            val cachedBirthday = latestCached
                ?.takeIf { it.student.studentId == s.account }
                ?.student?.birthday.orEmpty()
            val automaticTerm = TermCalculator.automaticTarget(calendarTerm, cachedTerm)
            val target = requested ?: automaticTerm.also {
                onLog("当前目标为 ${it.xnm}-${it.xnm + 1} 学年第 ${it.term} 学期")
            }

            var lastError = ""
            for (candidate in listOf(target)) {
                val wantTermStart = requested == null && candidate == target && !s.hasTermStartFor(target)
                onLog("连接石铁大教务系统，获取 ${candidate.xnm}-${candidate.xnm + 1} 学年第 ${candidate.term} 学期课表…")
                try {
                    val result = fetchMutex.withLock {
                        client.fetchSchedule(
                            account = s.account,
                            password = password,
                            year = candidate.xnm,
                            term = candidate.term,
                            wantTermStart = wantTermStart,
                            wantBirthday = cachedBirthday.isBlank(),
                            baseUrl = s.baseUrl,
                        )
                    }
                    // 持久化最新 SSO Cookie，便于下次冷启动复用（微信扫码/网页登录也可持久有效）
                    val latestCookies = client.exportCookiesJson(s.account)
                    if (latestCookies.isNotBlank()) {
                        settings.saveSessionCookies(account = s.account, cookiesJson = latestCookies)
                    }
                    val resolvedBirthday = result.schedule.student.birthday.ifBlank { cachedBirthday }
                    val schedule = if (resolvedBirthday != result.schedule.student.birthday) {
                        result.schedule.copy(student = result.schedule.student.copy(birthday = resolvedBirthday))
                    } else result.schedule
                    if (schedule.courses.isEmpty()) {
                        throw IllegalStateException("该学期暂无课表数据，已保留上次成功获取的课程")
                    }

                    // 校历开学日期：仅自动模式 + 尚未手动设置过时自动填入「第一周的第一天」
                    if (wantTermStart && result.termStartText.isNotBlank()) {
                        val parts = result.termStartText.split("-").mapNotNull { it.trim().toIntOrNull() }
                        if (parts.size == 3 && parts.all { it > 0 }) {
                            val day = runCatching {
                                java.time.LocalDate.of(parts[0], parts[1], parts[2]).toEpochDay()
                            }.getOrNull()
                            if (day != null && !s.hasTermStartFor(target)) {
                                settings.setTermStartEpochDay(day, target)
                                onLog("从校历自动填入开学日期 ${result.termStartText}")
                            }
                        }
                    }

                    onLog("检测课程异动并写入缓存…")
                    val now = System.currentTimeMillis()
                    val oldCached = cache.load(candidate)
                    val detected = if (oldCached != null &&
                        oldCached.xnm == schedule.xnm && oldCached.term == schedule.term &&
                        oldCached.courses.isNotEmpty()
                    ) {
                        diffSchedule(oldCached, schedule, now)
                    } else {
                        emptyList()
                    }
                    val isLatest = cache.save(schedule)
                    if (isLatest) {
                        changes.save(detected)
                        settings.setLastSync(candidate.xnm, candidate.term, now)
                    }
                    onLog("完成：共 ${schedule.courses.size} 门课程")
                    return@withContext SyncOutcome.Success(schedule)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    lastError = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                    onLog("该学期获取失败：$lastError")
                }
            }
            SyncOutcome.Failure(lastError.ifBlank { "同步失败，请稍后重试" })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            SyncOutcome.Failure(e.message?.takeIf { it.isNotBlank() } ?: "同步发生异常，请重试")
        }
    }

    /** 课程异动对比：按课名匹配，精准定位实际变动的节次/教室 */
    internal fun diffSchedule(old: CachedSchedule, new: CachedSchedule, now: Long): List<CourseChange> =
        Companion.diffSchedule(old, new, now)

    companion object {
        internal fun diffSchedule(old: CachedSchedule, new: CachedSchedule, now: Long): List<CourseChange> {
            fun slotSig(c: CourseBlock) = "${c.dayOfWeek}|${c.startPeriod}|${c.endPeriod}|${c.place}"
            val oldByName = old.courses.groupBy { it.name }
            val newByName = new.courses.groupBy { it.name }
            val out = mutableListOf<CourseChange>()
            fun dowName(d: Int) = "周${"一二三四五六日"[(d - 1).coerceIn(0, 6)]}"
            fun CourseBlock.slotDesc() = "${dowName(dayOfWeek)} $startPeriod-${endPeriod}节 · ${place.ifBlank { "待定" }}"

            for ((name, newList) in newByName) {
                val oldList = oldByName[name]
                when {
                    oldList == null -> out += CourseChange(
                        type = ChangeType.ADDED, course = name,
                        detail = "新增 ${newList.minByOrNull { it.startPeriod }!!.slotDesc()}",
                        detectedAt = now,
                    )
                    else -> {
                        val oldSigs = oldList.associateBy(::slotSig)
                        val newSigs = newList.associateBy(::slotSig)
                        if (oldSigs.keys != newSigs.keys) {
                            val removedSlot = oldList.firstOrNull { slotSig(it) !in newSigs }
                                ?: oldList.minByOrNull { it.startPeriod }!!
                            val addedSlot = newList.firstOrNull { slotSig(it) !in oldSigs }
                                ?: newList.minByOrNull { it.startPeriod }!!
                            out += CourseChange(
                                type = ChangeType.CHANGED, course = name,
                                detail = "${removedSlot.slotDesc()} → ${addedSlot.slotDesc()}",
                                detectedAt = now,
                            )
                        }
                    }
                }
            }
            for ((name, oldList) in oldByName) {
                if (name !in newByName) {
                    out += CourseChange(
                        type = ChangeType.REMOVED, course = name,
                        detail = "取消 ${oldList.minByOrNull { it.startPeriod }!!.slotDesc()}",
                        detectedAt = now,
                    )
                }
            }
            val order = mapOf(ChangeType.CHANGED to 0, ChangeType.ADDED to 1, ChangeType.REMOVED to 2)
            return out.sortedWith(compareBy({ order[it.type] ?: 3 }, { it.course }))
        }
    }
}

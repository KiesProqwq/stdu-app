package top.kiespro.stdu.data.model

enum class MiscEntrySection(
    val id: String,
    val title: String,
) {
    ACADEMIC("academic", "教务与学习"),
    STUDENT_AFFAIRS("student_affairs", "学工办事"),
    CAMPUS_LIFE("campus_life", "校园生活"),
    LIBRARY("library", "图书系统"),
    CAMPUS_CARD("campus_card", "校园卡");

    companion object {
        val defaultOrder: List<MiscEntrySection> = entries.toList()
        private val byId: Map<String, MiscEntrySection> = entries.associateBy { it.id }
        fun fromId(id: String): MiscEntrySection? = byId[id]
    }
}

enum class MiscEntryId(
    val id: String,
    val title: String,
    val section: MiscEntrySection,
    val longshanOnlyByDefault: Boolean = false,
    val benbuOnly: Boolean = false,
) {
    EMPTY_CLASSROOM("empty_classroom", "空教室", MiscEntrySection.ACADEMIC),
    GRADES("grades", "成绩查询", MiscEntrySection.ACADEMIC),
    EXAMS("exams", "考试查询", MiscEntrySection.ACADEMIC),
    EKTA("ekta", "第二课堂", MiscEntrySection.ACADEMIC),
    JWC_INFO("jwc_info", "讯息", MiscEntrySection.ACADEMIC),
    OUTING("outing", "龙山外出登记", MiscEntrySection.STUDENT_AFFAIRS, longshanOnlyByDefault = true),
    CAMPUS_NET("campus_net", "校园网认证", MiscEntrySection.CAMPUS_LIFE),
    CAMPUS_MAP("campus_map", "校园室内导航", MiscEntrySection.CAMPUS_LIFE),
    GYM_BOOKING("gym_booking", "体育馆预约", MiscEntrySection.CAMPUS_LIFE, benbuOnly = true),
    FOOD_WHEEL("food_wheel", "随机吃什么转盘", MiscEntrySection.CAMPUS_LIFE, longshanOnlyByDefault = true),
    LIBRARY("library", "馆藏检索与借阅", MiscEntrySection.LIBRARY),
    CAMPUS_CARD("campus_card", "一卡通查询", MiscEntrySection.CAMPUS_CARD),
    IDENTITY_QR("identity_qr", "门禁身份码", MiscEntrySection.CAMPUS_CARD);

    companion object {
        val defaultOrder: List<MiscEntryId> = entries.toList()
        private val byId: Map<String, MiscEntryId> = entries.associateBy { it.id }
        fun fromId(id: String): MiscEntryId? = byId[id]
    }
}

object MiscLayoutPolicy {

    /** 按自定义顺序解析完整大分类列表：去重、忽略未知项，并把新增默认分类补到末尾。 */
    fun orderedSections(customSectionOrder: List<String>): List<MiscEntrySection> {
        if (customSectionOrder.isEmpty()) return MiscEntrySection.defaultOrder
        val seen = LinkedHashSet<MiscEntrySection>(MiscEntrySection.entries.size)
        for (rawId in customSectionOrder) {
            MiscEntrySection.fromId(rawId)?.let { seen.add(it) }
        }
        seen.addAll(MiscEntrySection.defaultOrder)
        return seen.toList()
    }

    fun hasCustomSectionOrder(customSectionOrder: List<String>): Boolean =
        customSectionOrder.isNotEmpty() && orderedSections(customSectionOrder) != MiscEntrySection.defaultOrder

    fun encodeSectionOrder(sections: List<MiscEntrySection>): List<String> {
        val normalized = orderedSections(sections.map { it.id })
        return if (normalized == MiscEntrySection.defaultOrder) emptyList() else normalized.map { it.id }
    }

    fun defaultEntriesInSection(section: MiscEntrySection): List<MiscEntryId> =
        MiscEntryId.defaultOrder.filter { it.section == section }

    /** 解析某大分类下的小分类顺序：严格保留在该大分类内，不跨类串位。 */
    fun orderedEntriesInSection(
        section: MiscEntrySection,
        customEntryOrder: List<String>,
    ): List<MiscEntryId> {
        val defaults = defaultEntriesInSection(section)
        if (customEntryOrder.isEmpty()) return defaults
        val seen = LinkedHashSet<MiscEntryId>(defaults.size)
        for (rawId in customEntryOrder) {
            val entry = MiscEntryId.fromId(rawId)
            if (entry != null && entry.section == section) {
                seen.add(entry)
            }
        }
        seen.addAll(defaults)
        return seen.toList()
    }

    fun hasCustomEntryOrder(customEntryOrder: List<String>): Boolean {
        if (customEntryOrder.isEmpty()) return false
        return MiscEntrySection.entries.any { section ->
            orderedEntriesInSection(section, customEntryOrder) != defaultEntriesInSection(section)
        }
    }

    /** 规范化保存各分类内的条目顺序；全部与默认一致时存空列表。 */
    fun encodeEntryOrder(entriesBySection: Map<MiscEntrySection, List<MiscEntryId>>): List<String> {
        val flattened = MiscEntrySection.defaultOrder.flatMap { section ->
            val rawIds = entriesBySection[section]?.map { it.id }.orEmpty()
            orderedEntriesInSection(section, rawIds)
        }
        return if (flattened == MiscEntryId.defaultOrder) emptyList() else flattened.map { it.id }
    }

    fun encodeEntryOrder(entries: List<MiscEntryId>): List<String> {
        val bySection = entries.groupBy { it.section }
        return encodeEntryOrder(bySection)
    }

    /** 返回完整的大分类→小分类分组结构（用于编辑页）。 */
    fun groupedEntries(
        customSectionOrder: List<String>,
        customEntryOrder: List<String>,
    ): List<Pair<MiscEntrySection, List<MiscEntryId>>> =
        orderedSections(customSectionOrder).map { section ->
            section to orderedEntriesInSection(section, customEntryOrder)
        }

    /** 返回当前校区允许展示与编辑的条目集合（如体育馆预约仅校本部可用）。 */
    fun isEligibleForCampus(entry: MiscEntryId, campusId: String): Boolean =
        !entry.benbuOnly || campusId == CAMPUS_BENBU

    fun eligibleEntries(campusId: String): List<MiscEntryId> =
        MiscEntryId.entries.filter { isEligibleForCampus(it, campusId) }

    /** 返回当前校区下可供编辑页展示的大分类→小分类分组结构。 */
    fun groupedEntriesForCampus(
        customSectionOrder: List<String>,
        customEntryOrder: List<String>,
        campusId: String,
    ): List<Pair<MiscEntrySection, List<MiscEntryId>>> =
        groupedEntries(customSectionOrder, customEntryOrder).mapNotNull { (section, entries) ->
            val eligible = entries.filter { isEligibleForCampus(it, campusId) }
            if (eligible.isEmpty()) null else section to eligible
        }

    /** 校区默认显隐：本部校区默认隐藏龙山专属入口；仅校本部专属入口在非校本部强制隐藏。 */
    fun defaultVisible(entry: MiscEntryId, campusId: String): Boolean =
        isEligibleForCampus(entry, campusId) && (!entry.longshanOnlyByDefault || campusId == CAMPUS_LONGSHAN)

    fun isVisible(
        entry: MiscEntryId,
        campusId: String,
        overrides: Map<String, Boolean>,
    ): Boolean = isEligibleForCampus(entry, campusId) && (overrides[entry.id] ?: defaultVisible(entry, campusId))

    /** 切换单项显隐：若改回当前校区默认值则移除覆写，确保后续切校区仍能跟随默认规则。 */
    fun toggleVisibility(
        entry: MiscEntryId,
        visible: Boolean,
        campusId: String,
        current: Map<String, Boolean>,
    ): Map<String, Boolean> {
        val cleaned = current.filterKeys { MiscEntryId.fromId(it) != null }
        return if (visible == defaultVisible(entry, campusId)) {
            cleaned - entry.id
        } else {
            cleaned + (entry.id to visible)
        }
    }

    /** 返回当前可见的大分类→小分类分组结构（自动隐藏空分类，用于杂项首页）。 */
    fun groupedVisibleEntries(
        customSectionOrder: List<String>,
        customEntryOrder: List<String>,
        campusId: String,
        overrides: Map<String, Boolean>,
    ): List<Pair<MiscEntrySection, List<MiscEntryId>>> =
        groupedEntries(customSectionOrder, customEntryOrder).mapNotNull { (section, entries) ->
            val visible = entries.filter { isVisible(it, campusId, overrides) }
            if (visible.isEmpty()) null else section to visible
        }

    fun visibleEntryCount(
        campusId: String,
        overrides: Map<String, Boolean>,
    ): Int = MiscEntryId.entries.count { isVisible(it, campusId, overrides) }

    fun eligibleEntryCount(campusId: String): Int =
        MiscEntryId.entries.count { isEligibleForCampus(it, campusId) }

    fun hasCustomization(
        customSectionOrder: List<String>,
        customEntryOrder: List<String>,
        overrides: Map<String, Boolean>,
    ): Boolean = hasCustomSectionOrder(customSectionOrder) ||
        hasCustomEntryOrder(customEntryOrder) ||
        overrides.any { (id, _) -> MiscEntryId.fromId(id) != null }

    fun <T> moveItem(list: List<T>, fromIndex: Int, toIndex: Int): List<T> {
        if (fromIndex == toIndex || fromIndex !in list.indices || toIndex !in list.indices) return list
        val mutable = list.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        return mutable
    }
}

package top.kiespro.stdu.data.news

import kotlinx.serialization.Serializable

enum class JwcChannel(val id: String, val title: String) {
    NEWS("jwc_news", "新闻动态"),
    TEACHING("jwc_teaching", "教学相关"),
}

@Serializable
data class JwcItem(
    // 缓存中已下线的栏目反序列化为 null，读取时过滤，不丢失其他文章的已读记录。
    val channel: JwcChannel? = null,
    val title: String,
    val url: String,
    val date: String,
)

@Serializable
data class JwcFeed(
    val items: List<JwcItem> = emptyList(),
    val articles: Map<String, JwcArticle> = emptyMap(),
    val fetchedAt: Long = 0,
    val readUrls: List<String> = emptyList(),
) {
    // 首页会在多个栏目展示同一篇通知，栏目内各自展示，汇总和阅读记录按原文去重。
    fun unreadCount(channels: Set<JwcChannel>): Int = items.asSequence()
        .filter { it.channel in channels && it.url !in readUrls }
        .distinctBy { it.url }
        .count()

    fun markRead(urls: List<String>): JwcFeed =
        copy(readUrls = (urls + readUrls).distinct().take(256))
}

@Serializable
data class JwcLink(val label: String, val url: String)

@Serializable
data class JwcArticle(
    val date: String,
    val paragraphs: List<String>,
    val links: List<JwcLink>,
    val hasMedia: Boolean,
)

package top.kiespro.stdu.data.news

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import top.kiespro.stdu.data.network.SharedHttpClient
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

const val JWC_HOME = "https://jwc.stdu.edu.cn/"

internal object JwcClient {
    private val home = JWC_HOME.toHttpUrl()
    private val newsRss = home.resolve("/2023-02-21-01-49-05?format=feed&type=rss")!!
    private val http by lazy {
        SharedHttpClient.newBuilder()
            .followRedirects(false)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    suspend fun fetchFeed(): JwcFeed = withContext(Dispatchers.IO) {
        val rss = async { runCatching { parseRss(get(newsRss)) }.getOrDefault(JwcFeed()) }
        val frontPage = runCatching { parseHome(get(home)) }.getOrDefault(emptyList())
        mergeSources(rss.await(), frontPage)
    }

    internal fun mergeSources(rss: JwcFeed, frontPage: List<JwcItem>): JwcFeed {
        // RSS 带完整正文，首页保留独立栏目的归属。任一来源临时不可用时仍可阅读。
        val dates = rss.items.associate { it.url to it.date }
        val items = (rss.items + frontPage.map { item ->
            dates[item.url]?.takeIf { it.isNotBlank() }?.let { item.copy(date = it) } ?: item
        }).distinctBy { it.channel to it.url }
        if (items.isEmpty()) throw IOException("未获取到教务处讯息")
        return rss.copy(items = items)
    }

    suspend fun fetchArticle(url: String): JwcArticle = withContext(Dispatchers.IO) {
        val target = schoolUrl(home, url) ?: throw IOException("原文链接无效")
        parseArticle(get(target), target)
    }

    private fun get(url: HttpUrl): String {
        val request = Request.Builder().url(url).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("教务处网站暂时无法访问")
            val source = response.body?.source() ?: throw IOException("未获取到网页")
            if (source.request(2L * 1024 * 1024)) throw IOException("网页过大")
            return source.readUtf8()
        }
    }

    // 仅解析教务处的站内文章及附件，不跟随轮播图、导航栏或页面自带的 base 地址。
    private fun schoolUrl(base: HttpUrl, href: String): HttpUrl? {
        val value = href.trim()
        if (value.isEmpty() || value.startsWith('#')) return null
        val url = base.resolve(value) ?: return null
        if (url.host != home.host || url.port != HttpUrl.defaultPort(url.scheme) ||
            url.username.isNotEmpty() || url.password.isNotEmpty() || url.encodedPath == "/"
        ) return null
        // 官方 RSS 的永久链接仍写作 http，统一升级到首页使用的 https。
        return url.newBuilder().scheme("https").port(443).fragment(null).build()
    }

    internal fun parseRss(xml: String): JwcFeed {
        val doc = Jsoup.parse(xml, JWC_HOME, Parser.xmlParser())
        val articles = mutableMapOf<String, JwcArticle>()
        val items = doc.select("channel > item").mapNotNull { item ->
            val url = schoolUrl(home, item.selectFirst("link")?.text().orEmpty()) ?: return@mapNotNull null
            val title = item.selectFirst("title")?.text().orEmpty().ifBlank { return@mapNotNull null }
            val date = runCatching {
                ZonedDateTime.parse(item.selectFirst("pubDate")?.text().orEmpty(), DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toLocalDate().toString()
            }.getOrDefault("")
            val html = item.selectFirst("description")?.wholeText().orEmpty()
            if (html.isNotBlank()) {
                runCatching { parseBody(Jsoup.parseBodyFragment(html).body(), date, url) }
                    .onSuccess { articles[url.toString()] = it }
            }
            JwcItem(JwcChannel.NEWS, title, url.toString(), date)
        }
        return JwcFeed(items = items, articles = articles)
    }

    internal fun parseHome(html: String): List<JwcItem> {
        val doc = Jsoup.parse(html)
        val teaching = doc.select(".t4-module").firstOrNull {
            it.selectFirst(".module-title")?.text() == JwcChannel.TEACHING.title
        } ?: doc.getElementById("Mod170")

        val items = buildList {
            fun collect(channel: JwcChannel, root: Element?, rows: String, title: String) {
                root?.select(rows)?.forEach { row ->
                    val link = row.selectFirst(title) ?: return@forEach
                    val url = schoolUrl(home, link.attr("href")) ?: return@forEach
                    val text = link.text().ifBlank { return@forEach }
                    val date = row.selectFirst(".mod-articles-category-date")?.text().orEmpty()
                    add(JwcItem(channel, text, url.toString(), date))
                }
            }
            // 新闻标题在轮播图上，新闻列表实际是相邻的独立模块。
            collect(JwcChannel.NEWS, doc.getElementById("Mod205") ?: doc.selectFirst(".magz-layout"),
                ".blog-item", ".item-title a[href]")
            collect(JwcChannel.TEACHING, teaching, "li", "a.mod-articles-category-title[href]")
        }.distinctBy { it.channel to it.url }
        if (items.isEmpty()) throw IOException("教务处首页没有可识别的讯息")
        return items
    }

    internal fun parseArticle(html: String, url: HttpUrl): JwcArticle {
        val doc = Jsoup.parse(html)
        val body = doc.selectFirst("[itemprop=articleBody], .article-body")
            ?: throw IOException("未找到正文")
        val date = doc.selectFirst("time[itemprop=datePublished]")?.attr("datetime").orEmpty().take(10)
        return parseBody(body, date, url)
    }

    private fun parseBody(body: Element, date: String, url: HttpUrl): JwcArticle {
        val links = body.select("a[href]").mapNotNull { anchor ->
            val target = schoolUrl(home, anchor.attr("href")) ?: return@mapNotNull null
            if (target == url) return@mapNotNull null
            val label = anchor.closest("p, li")?.text()?.takeIf { it.length in 1..55 }
                ?: anchor.text().ifBlank { target.pathSegments.last() }
            JwcLink(label, target.toString())
        }.distinctBy { it.url }
        val hasMedia = body.selectFirst("img, video, iframe, table, object") != null
        body.select("script, style, noscript").remove()
        body.select("joomla-hidden-mail").forEach { it.text("请在原文中查看邮箱") }
        body.select("p, div, li, tr, h1, h2, h3, h4, h5, h6").after("\n")
        body.select("th, td").after("  ")
        val paragraphs = body.wholeText().replace('\u00a0', ' ').lines()
            .map { it.trim() }.filter { it.isNotEmpty() }
        if (paragraphs.isEmpty() && links.isEmpty() && !hasMedia) throw IOException("正文为空")
        return JwcArticle(date, paragraphs, links, hasMedia)
    }
}

package top.kiespro.stdu.data.news

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import top.kiespro.stdu.data.local.AppSettings
import top.kiespro.stdu.data.model.MiscEntryId
import java.io.IOException

class JwcNewsTest {
    private val home = """
        <base href="http://127.0.0.1/">
        <div id="Mod200"><div data-link="http://127.0.0.1/legacy">旧图</div></div>
        <div id="Mod205">
          <a href="/">更多+</a>
          <div class="blog-item col">
            <span class="item-title"><a href="/news/a">通知 &amp; 公示</a></span>
            <span class="mod-articles-category-date"> 12-25 </span>
          </div>
          <div class="blog-item"><span class="item-title"><a href="/news/a#detail">重复</a></span></div>
          <div class="blog-item"><span class="item-title"><a href="https://example.org/fake">站外</a></span></div>
        </div>
        <div class="t4-module"><h3 class="module-title"><span>教学相关</span></h3>
          <ul>
            <li><a class="mod-articles-category-title " href="/news/a">同一篇通知</a>
              <span class="mod-articles-category-date">12-25</span></li>
            <li><a class="mod-articles-category-title" href="//jwc.stdu.edu.cn:8080/b">站外端口</a></li>
            <li><a class="mod-articles-category-title" href="javascript:void(0)">无链接</a></li>
          </ul>
        </div>
        <div id="Mod194"><li class="newsflash-item">
          <h5 class="newsflash-title"><a href="/jxlt/lecture">讲座</a></h5>
          <ul><li><span class="field-value">2026-11-02</span></li>
              <li><span class="field-value">讲堂</span></li></ul>
        </li></div>
    """.trimIndent()

    private val rss = """
        <rss><channel>
          <item><title>教务处通知</title><link>http://jwc.stdu.edu.cn/news/a</link>
            <pubDate>Fri, 25 Dec 2026 03:04:08 +0800</pubDate>
            <description><![CDATA[<p>各位<strong>同学</strong>：</p><p>请查看<br>时间安排</p>
              <p>附件一 <a href="/images/a%20b.doc">下载</a></p>
              <a href="https://other.example.org">站外</a><script>ignored()</script>]]></description>
          </item>
          <item><title>新文章</title><link>https://jwc.stdu.edu.cn/news/b</link></item>
          <item><title>非本站</title><link>http://127.0.0.1/legacy</link></item>
        </channel></rss>
    """.trimIndent()

    @Test fun parsesOnlyNewsAndTeachingWithoutNavigationAndFiltersInvalidLinks() {
        val entries = JwcClient.parseHome(home)
        assertEquals(JwcChannel.entries.toList(), entries.map { it.channel })
        assertEquals("通知 & 公示", entries[0].title)
        assertEquals("12-25", entries[0].date)
        assertEquals("https://jwc.stdu.edu.cn/news/a", entries[0].url)
        assertEquals(entries[0].url, entries[1].url)
    }

    @Test fun rssAndHomepageShareDatesArticlesAndReadState() {
        val feed = JwcClient.mergeSources(JwcClient.parseRss(rss), JwcClient.parseHome(home))
        assertEquals(3, feed.items.size)
        assertEquals(2, feed.unreadCount(JwcChannel.entries.toSet()))
        assertEquals(2, feed.unreadCount(setOf(JwcChannel.NEWS)))
        val teaching = feed.items.single { it.channel == JwcChannel.TEACHING }
        assertEquals("2026-12-25", teaching.date)
        val article = feed.articles.getValue(teaching.url)
        assertEquals(listOf("各位同学：", "请查看", "时间安排"), article.paragraphs.take(3))
        assertFalse(article.paragraphs.joinToString().contains("ignored"))
        assertEquals(JwcLink("附件一 下载", "https://jwc.stdu.edu.cn/images/a%20b.doc"), article.links.single())
        val read = feed.markRead(listOf(teaching.url))
        assertEquals(1, read.unreadCount(setOf(JwcChannel.NEWS)))
        assertEquals(0, read.unreadCount(setOf(JwcChannel.TEACHING)))
        assertEquals(1, read.unreadCount(JwcChannel.entries.toSet()))
        assertEquals(read, read.markRead(listOf(teaching.url)))
    }

    @Test fun unavailableSourceStillLeavesUsefulContent() {
        assertEquals(2, JwcClient.mergeSources(JwcClient.parseRss("<rss><channel/></rss>"), JwcClient.parseHome(home)).items.size)
        assertEquals(2, JwcClient.mergeSources(JwcClient.parseRss(rss), emptyList()).items.size)
        assertThrows(IOException::class.java) { JwcClient.mergeSources(JwcFeed(), emptyList()) }
        assertThrows(IOException::class.java) { JwcClient.parseHome("<h1>服务维护中</h1>") }
    }

    @Test fun articleOnlyUsesTheBodyAndKeepsAReferenceToMedia() {
        val html = """
            <div class="com-content-article"><time itemprop="datePublished" datetime="2026-12-25T11:04:08+08:00"></time>
            <div itemprop="articleBody"><p>第一段</p><p>第二段</p><img src="/preview.jpg"></div>
            <aside>不属于正文</aside></div>
        """
        val url = "https://jwc.stdu.edu.cn/news/a".toHttpUrl()
        val article = JwcClient.parseArticle(html, url)
        assertEquals("2026-12-25", article.date)
        assertEquals(listOf("第一段", "第二段"), article.paragraphs)
        assertTrue(article.hasMedia)
        assertThrows(IOException::class.java) { JwcClient.parseArticle("<html>加载失败</html>", url) }
    }

    @Test fun hiddenAndMutedChannelsAreExcludedAndGlobalSwitchKeepsSelection() {
        val selected = AppSettings(
            mutedNewsChannels = setOf(JwcChannel.NEWS.id),
        )
        val feed = JwcClient.mergeSources(JwcClient.parseRss(rss), JwcClient.parseHome(home))
        assertEquals(setOf(JwcChannel.TEACHING), selected.newsReminderChannels())
        assertEquals(1, feed.unreadCount(selected.newsReminderChannels()))
        val hidden = selected.copy(miscVisibilityOverrides = mapOf(MiscEntryId.JWC_INFO.id to false))
        assertTrue(hidden.newsReminderChannels().isEmpty())
        val disabled = selected.copy(newsRemindersEnabled = false)
        assertEquals(0, feed.unreadCount(disabled.newsReminderChannels()))
        assertEquals(selected.newsReminderChannels(), disabled.copy(newsRemindersEnabled = true).newsReminderChannels())
    }
}

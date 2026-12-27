package top.kiespro.stdu.data.news

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.Json
import java.io.IOException

private val Context.jwcStore by preferencesDataStore(name = "jwc_news")
private val feedKey = stringPreferencesKey("feed")
private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

data class JwcState(
    val feed: JwcFeed = JwcFeed(),
    val refreshing: Boolean = false,
    val error: String? = null,
)

internal class JwcRepository(
    private val store: DataStore<Preferences>,
    private val fetch: suspend () -> JwcFeed = JwcClient::fetchFeed,
) {
    constructor(context: Context) : this(context.jwcStore)

    private val refreshLock = Mutex()
    private val refreshing = MutableStateFlow(false)
    private val error = MutableStateFlow<String?>(null)
    private val feed = store.data.map { it.feed() }.flowOn(Dispatchers.IO).catch {
        if (it !is IOException) throw it
        emit(JwcFeed())
    }

    val state = combine(feed, refreshing, error, ::JwcState)

    private fun Preferences.feed(): JwcFeed = this[feedKey]?.let {
        runCatching { json.decodeFromString<JwcFeed>(it) }.getOrNull()?.let { cached ->
            cached.copy(items = cached.items.filter { item -> item.channel != null })
        }
    } ?: JwcFeed()

    // 提交刷新时重新读取最近的阅读记录，避免网络请求期间点开的文章变回待读。
    private suspend fun update(transform: (JwcFeed) -> JwcFeed) {
        store.edit { it[feedKey] = json.encodeToString(JwcFeed.serializer(), transform(it.feed())) }
    }

    suspend fun markRead(urls: List<String>) {
        try {
            update { it.markRead(urls) }
        } catch (_: IOException) {
            error.value = "阅读记录保存失败，请检查可用空间"
        }
    }

    suspend fun refresh(force: Boolean = false) {
        if (!refreshLock.tryLock()) return
        try {
            val previous = feed.first()
            if (!force && System.currentTimeMillis() - previous.fetchedAt in 0 until 30 * 60_000L) return
            refreshing.value = true
            error.value = null
            val fresh = fetch()
            val missing = JwcChannel.entries.filter { channel -> fresh.items.none { it.channel == channel } }
            update { old ->
                val retained = fresh.items + old.items.filter { it.channel in missing }
                val urls = retained.mapTo(mutableSetOf()) { it.url }
                old.copy(
                    items = retained,
                    articles = old.articles.filterKeys { it in urls } + fresh.articles,
                    fetchedAt = System.currentTimeMillis(),
                )
            }
            if (missing.isNotEmpty()) {
                error.value = missing.joinToString("、") { it.title } + "未能更新"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error.value = "暂时无法更新教务处讯息，请稍后重试"
        } finally {
            refreshing.value = false
            refreshLock.unlock()
        }
    }
}

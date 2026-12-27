package top.kiespro.stdu.data.news

import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class JwcRepositoryTest {
    @get:Rule val temp = TemporaryFolder()

    // JVM 测试的 SDK_INT 为 0，Android 存储会回退到 Windows 不支持覆盖的 File.renameTo。
    // 用 DataStore 的 Okio 存储在临时目录测试真实落盘与重启。
    private fun createStore(job: Job) = PreferenceDataStoreFactory.create(
        storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
            temp.root.resolve("feed.preferences_pb").toOkioPath()
        },
        scope = CoroutineScope(job + Dispatchers.IO),
    )

    private val items = JwcChannel.entries.map {
        JwcItem(it, it.title, JWC_HOME + it.id, "12-25")
    }
    private val initial = JwcFeed(
        items = items,
        articles = mapOf(items[0].url to JwcArticle("2026-12-25", listOf("正文"), emptyList(), false)),
    )

    @Test fun offlineRestartRetainsArticlesAndReadStateAndNewItemsRemainUnread() = runBlocking {
        var job = SupervisorJob()
        try {
            var requests = 0
            val repo = JwcRepository(createStore(job)) { requests++; initial }
            assertEquals(initial, Json.decodeFromString<JwcFeed>(Json.encodeToString(JwcFeed.serializer(), initial)))
            repo.refresh()
            val loaded = repo.state.first()
            assertNull(loaded.error)
            assertEquals(initial.items, loaded.feed.items)
            assertTrue(loaded.feed.fetchedAt > 0)
            repo.markRead(listOf(items.first().url))
            assertNull(repo.state.first().error)
            assertEquals(listOf(items.first().url), repo.state.first().feed.readUrls)
            repo.refresh()
            assertEquals(1, requests)
            job.cancelAndJoin()

            job = SupervisorJob()
            val store = createStore(job)
            val offline = JwcRepository(store) { throw IOException("offline") }
            offline.refresh(force = true)
            val cached = offline.state.first()
            assertNotNull(cached.error)
            assertEquals(initial.articles, cached.feed.articles)
            assertEquals(1, cached.feed.unreadCount(JwcChannel.entries.toSet()))

            val newItem = items.first().copy(url = JWC_HOME + "new")
            val partial = JwcRepository(store) { JwcFeed(items = listOf(newItem, items.first())) }
            partial.refresh(force = true)
            val updated = partial.state.first()
            assertNotNull(updated.error)
            assertEquals(3, updated.feed.items.size)
            assertEquals(1, updated.feed.unreadCount(setOf(JwcChannel.NEWS)))
            assertEquals(2, updated.feed.unreadCount(JwcChannel.entries.toSet()))
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun retiredChannelDoesNotResetRemainingReadHistory() = runBlocking {
        val job = SupervisorJob()
        try {
            val store = createStore(job)
            val old = initial.markRead(listOf(items.first().url))
            store.edit {
                it[stringPreferencesKey("feed")] = Json.encodeToString(JwcFeed.serializer(), old)
                    .replace("\"TEACHING\"", "\"RETIRED\"")
            }
            val feed = JwcRepository(store).state.first().feed
            assertEquals(items.take(1), feed.items)
            assertEquals(old.readUrls, feed.readUrls)
            assertEquals(0, feed.unreadCount(JwcChannel.entries.toSet()))
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun readDuringRefreshIsNotLostAndRequestsAreCoalesced() = runBlocking {
        val job = SupervisorJob()
        try {
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            var requests = 0
            val store = createStore(job)
            val repo = JwcRepository(store) {
                requests++
                started.complete(Unit)
                release.await()
                initial
            }
            withTimeout(10_000) {
                val pending = launch { repo.refresh() }
                started.await()
                repo.markRead(listOf(items.first().url))
                repo.refresh(force = true)
                release.complete(Unit)
                pending.join()
            }
            assertEquals(1, requests)
            val refreshed = repo.state.first()
            assertNull(refreshed.error)
            assertEquals(initial.items, refreshed.feed.items)
            assertEquals(0, refreshed.feed.unreadCount(setOf(JwcChannel.NEWS)))
        } finally {
            job.cancelAndJoin()
        }
    }
}

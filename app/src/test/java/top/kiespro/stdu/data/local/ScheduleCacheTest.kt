package top.kiespro.stdu.data.local

import top.kiespro.stdu.data.TermSpec
import top.kiespro.stdu.data.model.CachedSchedule
import top.kiespro.stdu.data.model.CourseBlock
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlinx.serialization.json.Json
import java.io.File

class ScheduleCacheTest {
    @get:Rule val folder = TemporaryFolder()

    private fun schedule(year: Int, term: Int, name: String) = CachedSchedule(
        xnm = year, term = term, fetchedAt = 123L,
        courses = listOf(CourseBlock(name, "", "", "", 1, 1, 2, listOf(1), "1周")))

    @Test fun oldTermIsAvailableForBrowsingButCannotReplaceLatest() {
        val cache = ScheduleCache(folder.root)
        val current = schedule(2026, 1, "新学期")
        val previous = schedule(2025, 2, "旧学期")
        assertTrue(cache.save(current))
        assertFalse(cache.save(previous))
        assertEquals(current, cache.load())
        assertEquals(previous, cache.load(TermSpec(2025, 2)))
        assertEquals(current, ScheduleCache(folder.root).load())
    }

    @Test fun legacySingleFileIsReadAndMigratedOnNextSync() {
        val legacy = schedule(2025, 2, "已缓存")
        File(folder.root, "schedule_cache.json").writeText(Json.encodeToString(CachedSchedule.serializer(), legacy))
        val cache = ScheduleCache(folder.root)
        assertEquals(legacy, cache.load(TermSpec(2025, 2)))
        val current = schedule(2026, 1, "新学期")
        assertTrue(cache.save(current))
        assertEquals(legacy, cache.load(TermSpec(2025, 2)))
        assertEquals(current, cache.load())
        // Re-open from disk to prove legacy single file was actually persisted into schedule_terms/.
        val fresh = ScheduleCache(folder.root)
        assertEquals(legacy, fresh.load(TermSpec(2025, 2)))
        assertEquals(current, fresh.load())
    }

    @Test fun coldStartUsesFilenameRankCachesInMemoryAndClearsCleanly() {
        val termsDir = File(folder.root, "schedule_terms").apply { mkdirs() }
        // Older term with invalid JSON should not interfere with loading highest-ranked term.
        File(termsDir, "2023_1.json").writeText("{broken")
        val latest = schedule(2026, 2, "最新学期")
        File(termsDir, "2026_2.json").writeText(Json.encodeToString(CachedSchedule.serializer(), latest))

        val cache = ScheduleCache(folder.root)
        assertEquals(latest, cache.load())
        // Deleting backing file should still hit in-memory cache until clear() is called.
        assertTrue(File(termsDir, "2026_2.json").delete())
        assertEquals(latest, cache.load())
        assertEquals(latest, cache.load(TermSpec(2026, 2)))

        cache.clear()
        assertNull(cache.load())
        assertNull(cache.load(TermSpec(2026, 2)))
    }
}

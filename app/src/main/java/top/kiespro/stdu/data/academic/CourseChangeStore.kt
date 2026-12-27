package top.kiespro.stdu.data.academic

import android.content.Context
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import top.kiespro.stdu.data.model.CourseChange
import java.io.File

/**
 * 课程异动记录：每次课表同步时对比新旧课表，
 * 检测「新增 / 取消 / 调整（时间或教室变化）」并覆盖保存为最近一次同步的异动列表。
 */
class CourseChangeStore(context: Context) {

    private val file: File = File(context.filesDir, "course_changes.json")
    private val json = Json { ignoreUnknownKeys = true }

    fun save(changes: List<CourseChange>) {
        try {
            file.writeText(json.encodeToString(ListSerializer(CourseChange.serializer()), changes))
        } catch (_: Exception) {
        }
    }

    fun load(): List<CourseChange> = runCatching {
        if (!file.exists()) return emptyList()
        json.decodeFromString(ListSerializer(CourseChange.serializer()), file.readText())
    }.getOrDefault(emptyList())

    fun clear() {
        try {
            file.delete()
        } catch (_: Exception) {
        }
    }
}

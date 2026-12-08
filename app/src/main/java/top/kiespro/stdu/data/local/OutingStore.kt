package top.kiespro.stdu.data.local

import android.content.Context
import kotlinx.serialization.json.Json
import top.kiespro.stdu.data.model.OutingLocalState
import top.kiespro.stdu.data.model.OutingPreset
import top.kiespro.stdu.data.model.OutingRecord
import top.kiespro.stdu.data.model.defaultOutingPresets
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 龙山外出快速登记本地持久化：
 * 仅保存非敏感的常用事由/地点模板与最近外出时间记录（绝不落盘身份证号、手机号或 Cookie）。
 */
class OutingStore(directory: File) {
    constructor(context: Context) : this(context.filesDir)

    private val file = File(directory, "outing_quick_store.json")
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun load(account: String? = null): OutingLocalState {
        val decoded = runCatching {
            if (!file.exists()) null
            else json.decodeFromString(OutingLocalState.serializer(), file.readText())
        }.getOrNull() ?: return OutingLocalState(account = account.orEmpty())

        val cleanedPresets = decoded.presets
            .filterNot { it.id == "preset_pickup" }
            .ifEmpty { defaultOutingPresets() }
        if (!account.isNullOrBlank() && decoded.account.isNotBlank() && decoded.account != account) {
            return OutingLocalState(
                account = account,
                presets = cleanedPresets,
            )
        }
        return decoded.copy(
            presets = cleanedPresets,
        )
    }

    @Synchronized
    fun save(state: OutingLocalState) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(json.encodeToString(OutingLocalState.serializer(), state))
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    @Synchronized
    fun addPreset(account: String, preset: OutingPreset): OutingLocalState {
        val current = load(account)
        val filtered = current.presets.filterNot { it.id == preset.id || (it.reason == preset.reason && it.destination == preset.destination) }
        val updated = current.copy(account = account, presets = listOf(preset) + filtered)
        save(updated)
        return updated
    }

    @Synchronized
    fun removePreset(account: String, presetId: String): OutingLocalState {
        val current = load(account)
        val remaining = current.presets.filterNot { it.id == presetId }
        val updated = current.copy(
            account = account,
            presets = remaining.ifEmpty { defaultOutingPresets() },
        )
        save(updated)
        return updated
    }

    @Synchronized
    fun recordSubmission(
        account: String,
        reason: String,
        destination: String,
        record: OutingRecord,
    ): OutingLocalState {
        val current = load(account)
        val merged = (listOf(record) + current.recentRecords.filterNot {
            (record.id.isNotBlank() && it.id == record.id) ||
                (it.applyTime == record.applyTime && it.departTime == record.departTime && it.returnTime == record.returnTime)
        }).take(20)
        val updated = current.copy(
            account = account,
            lastReason = reason,
            lastDestination = destination,
            recentRecords = merged,
        )
        save(updated)
        return updated
    }

    @Synchronized
    fun clearRecords() {
        val current = load()
        save(current.copy(account = "", lastReason = "", lastDestination = "", recentRecords = emptyList()))
    }
}

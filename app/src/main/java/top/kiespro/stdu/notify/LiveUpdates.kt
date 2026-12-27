package top.kiespro.stdu.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import top.kiespro.stdu.R

/**
 * Android 16+ 原生 Live Updates（灵动岛胶囊）与低版本常驻 Ongoing 进度通知的统一封装。
 *
 * - API 36+（Android 16 / Baklava）：使用平台 [Notification.Builder] + [Notification.ProgressStyle]
 *   + `android.requestPromotedOngoing` + `setShortCriticalText` + 倒计时 Chronometer，满足系统实况升格要求；
 * - API 26–35：自动降级为标准 [NotificationCompat.Builder] 常驻 Ongoing 进度条通知，保留倒计时与一键关闭动作。
 */
object LiveUpdates {

    /** Android 16 Promoted Ongoing 请求扩展键（Notification.EXTRA_REQUEST_PROMOTED_ONGOING）。 */
    const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    const val MAX_CHIP_TEXT_CHARS = 7

    private const val BLUE = 0xFF174B8E.toInt()
    private const val ORANGE = 0xFFE67E22.toInt()
    private const val RED = 0xFFD9483B.toInt()

    data class Stage(val start: Int, val color: Int)

    enum class Track(val icon: Int, val stages: List<Stage>) {
        COURSE(R.drawable.ic_stat_course, listOf(Stage(0, BLUE), Stage(75, ORANGE))),
        EKTA(R.drawable.ic_stat_ekta, listOf(Stage(0, ORANGE), Stage(25, RED), Stage(80, RED)));

        // 课前最后五分钟整条已完成轨道变橙，避免新阶段只有几像素可见。
        fun segments(progress: Int): List<Stage> = when (this) {
            COURSE -> listOf(Stage(0, accent(progress)))
            EKTA -> stages
        }

        fun accent(progress: Int) = stages.last { progress.coerceIn(0, 100) >= it.start }.color
    }

    data class Payload(
        val channelId: String,
        val title: String,
        val body: String,
        val subText: String,
        val shortChipText: String,
        /** 0..100，与各阶段的起点使用同一刻度。 */
        val progress: Int,
        val track: Track,
        /** 未来目标时间戳（毫秒）；大于当前时间时启用系统原生倒计时 Chronometer。 */
        val countdownTargetMs: Long = 0L,
        val expiresAtMs: Long = countdownTargetMs,
        val category: String = Notification.CATEGORY_REMINDER,
        val priorityCompat: Int = NotificationCompat.PRIORITY_HIGH,
        val vibratePattern: LongArray? = null,
        val silentUpdate: Boolean = false,
        val contentIntent: PendingIntent,
        val dismissIntent: PendingIntent,
        val dismissLabel: String = "关闭",
        val actionLabel: String? = null,
        val actionIntent: PendingIntent? = null,
    )

    fun supportsNativeLiveUpdates(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /** Android 16+ 是否已在系统设置中允许本应用展示实时更新（灵动岛胶囊）。低版本恒返回 false。 */
    fun canPostPromotedLiveUpdates(context: Context): Boolean {
        if (!supportsNativeLiveUpdates()) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return runCatching { manager.canPostPromotedNotifications() }.getOrDefault(false)
    }

    /** 跳转系统「实况通知 / 实时更新」权限页；国产 ROM 缺失该页面时自动降级到应用通知设置页。 */
    fun openLiveUpdateSettings(context: Context) = openNotificationSettings(context, promotion = true)

    fun openNotificationSettings(context: Context, promotion: Boolean = false) {
        val candidates = buildList {
            if (promotion && supportsNativeLiveUpdates()) {
                add(
                    Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                )
            }
            add(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            )
            add(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.fromParts("package", context.packageName, null)),
            )
        }
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }
    }

    fun sanitizeChipText(raw: String): String =
        raw.trim().take(MAX_CHIP_TEXT_CHARS)

    fun post(
        context: Context,
        notifyId: Int,
        payload: Payload,
        nowMs: Long = System.currentTimeMillis(),
        tag: String? = null,
    ): Boolean {
        if (!canPostNotifications(context) || payload.expiresAtMs <= nowMs) return false
        val manager = NotificationManagerCompat.from(context)
        if (canPostPromotedLiveUpdates(context)) {
            try {
                manager.notify(tag, notifyId, buildApi36LiveUpdate(context, payload, nowMs))
                return true
            } catch (_: RuntimeException) {
                // ROM 可能声明支持实况，但拒绝构建或发布原生样式。
            }
        }
        return runCatching {
            manager.notify(tag, notifyId, buildLegacyOngoing(context, payload, nowMs))
        }.isSuccess
    }

    fun cancel(context: Context, notifyId: Int, tag: String? = null) {
        try {
            NotificationManagerCompat.from(context).cancel(tag, notifyId)
        } catch (_: Exception) {
        }
    }

    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    private fun buildApi36LiveUpdate(
        context: Context,
        payload: Payload,
        nowMs: Long,
    ): Notification {
        val clampedProgress = payload.progress.coerceIn(0, 100)
        val style = Notification.ProgressStyle()
            .setStyledByProgress(true)
            .setProgress(clampedProgress)

        val stages = payload.track.segments(clampedProgress)
        style.setProgressSegments(stages.mapIndexed { index, stage ->
            val end = stages.getOrNull(index + 1)?.start ?: 100
            Notification.ProgressStyle.Segment(end - stage.start).setColor(stage.color)
        })
        // 彩色品牌标记随进度移动，胶囊则单独使用适合系统着色的单色图标。
        style.setProgressTrackerIcon(Icon.createWithResource(context, R.drawable.ic_live_tracker))

        val extras = Bundle().apply {
            putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
        }

        val builder = Notification.Builder(context, payload.channelId)
            .setSmallIcon(R.drawable.ic_stat_stdu)
            .setColor(payload.track.accent(payload.progress))
            .setDeleteIntent(payload.dismissIntent)
            .setTimeoutAfter((payload.expiresAtMs - nowMs).coerceAtLeast(1L))
            .setContentTitle(payload.title)
            .setContentText(payload.body)
            .setSubText(payload.subText)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(payload.silentUpdate)
            .setCategory(payload.category)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(payload.contentIntent)
            .setStyle(style)
            .addExtras(extras)

        val chip = sanitizeChipText(payload.shortChipText)
        if (chip.isNotEmpty()) {
            builder.setShortCriticalText(chip)
        }

        if (payload.countdownTargetMs > nowMs) {
            builder
                .setWhen(payload.countdownTargetMs)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
        } else {
            builder.setShowWhen(false)
        }

        if (!payload.actionLabel.isNullOrBlank() && payload.actionIntent != null) {
            builder.addAction(Notification.Action.Builder(null, payload.actionLabel, payload.actionIntent).build())
        }
        builder.addAction(Notification.Action.Builder(null, payload.dismissLabel, payload.dismissIntent).build())

        return builder.build()
    }

    private fun buildLegacyOngoing(
        context: Context,
        payload: Payload,
        nowMs: Long,
    ): Notification {
        val builder = NotificationCompat.Builder(context, payload.channelId)
            .setSmallIcon(payload.track.icon)
            .setColor(payload.track.accent(payload.progress))
            .setDeleteIntent(payload.dismissIntent)
            .setTimeoutAfter((payload.expiresAtMs - nowMs).coerceAtLeast(1L))
            .setContentTitle(payload.title)
            .setContentText(payload.body)
            .setSubText(payload.subText)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(payload.silentUpdate)
            .setCategory(payload.category)
            .setPriority(payload.priorityCompat)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setProgress(100, payload.progress.coerceIn(0, 100), false)
            .setContentIntent(payload.contentIntent)

        if (payload.countdownTargetMs > nowMs) {
            builder
                .setWhen(payload.countdownTargetMs)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
        } else {
            builder.setShowWhen(false)
        }

        if (!payload.silentUpdate && payload.vibratePattern != null) {
            builder.setDefaults(NotificationCompat.DEFAULT_LIGHTS)
            builder.setVibrate(payload.vibratePattern)
        }

        if (!payload.actionLabel.isNullOrBlank() && payload.actionIntent != null) {
            builder.addAction(0, payload.actionLabel, payload.actionIntent)
        }
        builder.addAction(0, payload.dismissLabel, payload.dismissIntent)

        return builder.build()
    }
}

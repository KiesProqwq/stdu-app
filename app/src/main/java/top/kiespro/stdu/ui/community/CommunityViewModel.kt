package top.kiespro.stdu.ui.community

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import top.kiespro.stdu.BuildConfig
import top.kiespro.stdu.TimetableApp
import top.kiespro.stdu.data.community.DirectMessageItem
import top.kiespro.stdu.data.community.FeedbackItem
import top.kiespro.stdu.data.community.GuestbookPost

data class CommunityUiState(
    val userId: String = "",
    val savedNickname: String = "",
    val unreadCount: Int = 0,
    val messages: List<DirectMessageItem> = emptyList(),
    val messagesLoaded: Boolean = false,
    val messagesLoading: Boolean = false,
    val messagesError: String? = null,
    val guestbookPosts: List<GuestbookPost> = emptyList(),
    val guestbookLoaded: Boolean = false,
    val guestbookLoading: Boolean = false,
    val guestbookLoadingMore: Boolean = false,
    val guestbookSubmitting: Boolean = false,
    val guestbookPage: Int = 1,
    val guestbookHasMore: Boolean = false,
    val guestbookError: String? = null,
    val guestbookHint: String? = null,
    val feedbacks: List<FeedbackItem> = emptyList(),
    val feedbacksLoaded: Boolean = false,
    val feedbacksLoading: Boolean = false,
    val feedbackSubmitting: Boolean = false,
    val feedbackHint: String? = null,
    val feedbackHintError: Boolean = false,
)

class CommunityViewModel(app: Application) : AndroidViewModel(app) {

    private val container get() = (getApplication() as TimetableApp).container
    private val _state = MutableStateFlow(CommunityUiState())
    val state: StateFlow<CommunityUiState> = _state.asStateFlow()

    private var lastPingAt = 0L
    private var lastPingCampus: String? = null
    private var lastPingUxOptIn: Boolean? = null

    init {
        viewModelScope.launch {
            val uid = container.settings.ensureCommunityUserId()
            val nick = container.settings.first().guestbookNickname
            _state.update { it.copy(userId = uid, savedNickname = nick) }
        }
    }

    private suspend fun requireUserId(): String {
        val current = _state.value.userId
        if (current.isNotBlank()) return current
        val uid = container.settings.ensureCommunityUserId()
        _state.update { it.copy(userId = uid) }
        return uid
    }

    private fun deviceModelText(): String =
        listOf(Build.MANUFACTURER.orEmpty().trim(), Build.MODEL.orEmpty().trim())
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" ")
            .let { base ->
                val rel = Build.VERSION.RELEASE.orEmpty().trim()
                if (rel.isNotBlank()) "$base / Android $rel" else base
            }
            .take(64)

    private fun deviceInfoText(): String =
        "${deviceModelText()} (API ${Build.VERSION.SDK_INT})".trim().take(100)

    /** 保存用户体验改进计划授权状态（同意后共享机型/基础设置，拒绝时仅匿名统计累计人数）。 */
    fun setUxImprovementConsent(enabled: Boolean) {
        viewModelScope.launch {
            container.settings.setUxImprovementConsent(enabled)
        }
    }

    /** 应用启动、切回前台、切换校区或修改改进计划授权时静默同步心跳与未读消息数。 */
    fun pingOnStart(
        campusId: String,
        uxOptIn: Boolean,
        uxSettings: String = "",
        force: Boolean = false,
    ) {
        val campus = if (campusId == top.kiespro.stdu.data.model.CAMPUS_BENBU) "benbu" else "longshan"
        val now = System.currentTimeMillis()
        val campusChanged = lastPingCampus != null && lastPingCampus != campus
        val optInChanged = lastPingUxOptIn != null && lastPingUxOptIn != uxOptIn
        if (!force && !campusChanged && !optInChanged && now - lastPingAt < PING_THROTTLE_MS) return
        lastPingAt = now
        lastPingCampus = campus
        lastPingUxOptIn = uxOptIn
        viewModelScope.launch {
            val uid = requireUserId()
            val legacyId = container.settings.first().pendingLegacyCommunityUserId
            container.communityApi.ping(
                userId = uid,
                appVersion = BuildConfig.VERSION_NAME,
                deviceModel = if (uxOptIn) deviceModelText() else "",
                campus = campus,
                uxOptIn = uxOptIn,
                uxSettings = if (uxOptIn) uxSettings else "",
                legacyUserId = legacyId,
            ).onSuccess { res ->
                if (legacyId.isNotBlank() && res.legacyMerged) {
                    container.settings.clearPendingLegacyCommunityUserId()
                }
                _state.update { it.copy(unreadCount = res.unreadCount) }
            }
        }
    }

    fun loadMessages() {
        if (_state.value.messagesLoading) return
        _state.update { it.copy(messagesLoading = true, messagesError = null) }
        viewModelScope.launch {
            val uid = requireUserId()
            container.communityApi.fetchMessages(uid).fold(
                onSuccess = { res ->
                    _state.update {
                        it.copy(
                            messages = res.items,
                            unreadCount = res.unreadCount,
                            messagesLoaded = true,
                            messagesLoading = false,
                            messagesError = null,
                        )
                    }
                },
                onFailure = { err ->
                    _state.update {
                        it.copy(
                            messagesLoading = false,
                            messagesError = err.message ?: "消息加载失败，请稍后重试",
                        )
                    }
                },
            )
        }
    }

    fun markMessageRead(messageId: Long) {
        val target = _state.value.messages.firstOrNull { it.id == messageId } ?: return
        if (target.isRead) return
        _state.update { st ->
            val updated = st.messages.map { if (it.id == messageId) it.copy(isRead = true) else it }
            st.copy(messages = updated, unreadCount = updated.count { !it.isRead })
        }
        viewModelScope.launch {
            val uid = requireUserId()
            container.communityApi.markMessagesRead(uid, messageId).onSuccess { unread ->
                _state.update { it.copy(unreadCount = unread) }
            }
        }
    }

    fun markAllMessagesRead() {
        if (_state.value.unreadCount <= 0) return
        _state.update { st ->
            st.copy(
                messages = st.messages.map { it.copy(isRead = true) },
                unreadCount = 0,
            )
        }
        viewModelScope.launch {
            val uid = requireUserId()
            container.communityApi.markMessagesRead(uid, 0L).onSuccess { unread ->
                _state.update { it.copy(unreadCount = unread) }
            }
        }
    }

    fun loadGuestbook(reset: Boolean = true) {
        if (reset && _state.value.guestbookLoading) return
        if (!reset && (_state.value.guestbookLoadingMore || !_state.value.guestbookHasMore)) return
        val nextPage = if (reset) 1 else _state.value.guestbookPage + 1
        _state.update {
            if (reset) it.copy(guestbookLoading = true, guestbookError = null)
            else it.copy(guestbookLoadingMore = true, guestbookError = null)
        }
        viewModelScope.launch {
            val uid = requireUserId()
            container.communityApi.fetchGuestbook(uid, page = nextPage).fold(
                onSuccess = { page ->
                    _state.update { st ->
                        val merged = if (reset) page.items else (st.guestbookPosts + page.items).distinctBy { it.id }
                        st.copy(
                            guestbookPosts = merged,
                            guestbookLoaded = true,
                            guestbookLoading = false,
                            guestbookLoadingMore = false,
                            guestbookPage = page.page,
                            guestbookHasMore = page.hasMore,
                            guestbookError = null,
                        )
                    }
                },
                onFailure = { err ->
                    _state.update {
                        it.copy(
                            guestbookLoading = false,
                            guestbookLoadingMore = false,
                            guestbookError = err.message ?: "留言加载失败，请稍后重试",
                        )
                    }
                },
            )
        }
    }

    fun postGuestbook(nickname: String, content: String, onSuccess: () -> Unit = {}) {
        val cleanContent = content.trim()
        if (cleanContent.isEmpty()) {
            _state.update { it.copy(guestbookError = "请输入留言内容", guestbookHint = null) }
            return
        }
        if (_state.value.guestbookSubmitting) return
        val cleanNick = nickname.trim().take(20)
        _state.update { it.copy(guestbookSubmitting = true, guestbookError = null, guestbookHint = null) }
        viewModelScope.launch {
            val uid = requireUserId()
            val optedIn = container.settings.first().uxImprovementEnabled
            container.settings.setGuestbookNickname(cleanNick)
            _state.update { it.copy(savedNickname = cleanNick) }
            container.communityApi.postGuestbook(
                userId = uid,
                nickname = cleanNick,
                content = cleanContent,
                appVersion = BuildConfig.VERSION_NAME,
                deviceModel = if (optedIn) deviceModelText() else "",
            ).fold(
                onSuccess = { created ->
                    _state.update { st ->
                        val pinned = st.guestbookPosts.filter { it.isPinned }
                        val normal = st.guestbookPosts.filterNot { it.isPinned }
                        st.copy(
                            guestbookPosts = pinned + listOf(created) + normal,
                            guestbookLoaded = true,
                            guestbookSubmitting = false,
                            guestbookError = null,
                            guestbookHint = "留言已发布",
                        )
                    }
                    onSuccess()
                },
                onFailure = { err ->
                    _state.update {
                        it.copy(
                            guestbookSubmitting = false,
                            guestbookError = err.message ?: "发布失败，请稍后重试",
                        )
                    }
                },
            )
        }
    }

    fun deleteMyGuestbookPost(postId: Long) {
        viewModelScope.launch {
            val uid = requireUserId()
            container.communityApi.deleteMyGuestbookPost(uid, postId).fold(
                onSuccess = { deleted ->
                    if (deleted) {
                        _state.update { st ->
                            st.copy(
                                guestbookPosts = st.guestbookPosts.filterNot { it.id == postId },
                                guestbookHint = "已删除该条留言",
                                guestbookError = null,
                            )
                        }
                    }
                },
                onFailure = { err ->
                    _state.update { it.copy(guestbookError = err.message ?: "删除失败") }
                },
            )
        }
    }

    fun loadMyFeedbacks() {
        if (_state.value.feedbacksLoading) return
        _state.update { it.copy(feedbacksLoading = true) }
        viewModelScope.launch {
            val uid = requireUserId()
            container.communityApi.fetchMyFeedbacks(uid).fold(
                onSuccess = { list ->
                    _state.update {
                        it.copy(
                            feedbacks = list,
                            feedbacksLoaded = true,
                            feedbacksLoading = false,
                        )
                    }
                },
                onFailure = {
                    _state.update { it.copy(feedbacksLoading = false) }
                },
            )
        }
    }

    fun submitFeedback(
        campus: String,
        category: String,
        content: String,
        contact: String,
        onSuccess: () -> Unit = {},
    ) {
        val cleanContent = content.trim()
        if (cleanContent.length < 3) {
            _state.update { it.copy(feedbackHint = "请至少输入 3 个字的反馈内容", feedbackHintError = true) }
            return
        }
        val normCampus = if (campus == "benbu" || campus == top.kiespro.stdu.data.model.CAMPUS_BENBU) "benbu" else "longshan"
        if (_state.value.feedbackSubmitting) return
        _state.update { it.copy(feedbackSubmitting = true, feedbackHint = null, feedbackHintError = false) }
        viewModelScope.launch {
            val uid = requireUserId()
            val optedIn = container.settings.first().uxImprovementEnabled
            container.communityApi.submitFeedback(
                userId = uid,
                campus = normCampus,
                category = category,
                content = cleanContent,
                contact = contact.trim().take(80),
                appVersion = BuildConfig.VERSION_NAME,
                deviceInfo = if (optedIn) deviceInfoText() else "",
            ).fold(
                onSuccess = {
                    _state.update {
                        it.copy(
                            feedbackSubmitting = false,
                            feedbackHint = "提交成功，感谢你的反馈！开发者回复后会推送到「定向消息」",
                            feedbackHintError = false,
                        )
                    }
                    onSuccess()
                    loadMyFeedbacks()
                },
                onFailure = { err ->
                    _state.update {
                        it.copy(
                            feedbackSubmitting = false,
                            feedbackHint = err.message ?: "提交失败，请检查网络后重试",
                            feedbackHintError = true,
                        )
                    }
                },
            )
        }
    }

    companion object {
        private const val PING_THROTTLE_MS = 3L * 60L * 1000L
    }
}

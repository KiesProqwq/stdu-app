package top.kiespro.stdu.ui.profile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val LEGAL_BASE_URL = "https://xn--psszg58co75h8ve4zs.icu/legal"
internal const val LEGAL_SUPPORT_URL = "$LEGAL_BASE_URL/support.html"

private data class LegalDoc(
    val title: String,
    val asset: String,
    val webUrl: String,
)

private val legalDocs = listOf(
    LegalDoc("隐私政策", "PrivacyPolicy.txt", "$LEGAL_BASE_URL/privacy-android.html"),
    LegalDoc("个人信息与第三方清单", "PrivacyLists.txt", "$LEGAL_BASE_URL/privacy-lists.html"),
    LegalDoc("用户协议", "UserAgreement.txt", "$LEGAL_BASE_URL/terms-android.html"),
    LegalDoc("第三方非官方应用声明", "UnofficialNotice.txt", "$LEGAL_BASE_URL/notice-android.html"),
)

@Composable
internal fun LegalLinks(showSupport: Boolean = true) {
    var selectedTitle by rememberSaveable { mutableStateOf<String?>(null) }
    val uriHandler = LocalUriHandler.current
    Column(Modifier.fillMaxWidth()) {
        legalDocs.forEach { doc ->
            TextButton(onClick = { selectedTitle = doc.title }, modifier = Modifier.fillMaxWidth()) {
                Text(doc.title)
            }
        }
        if (showSupport) {
            TextButton(
                onClick = { runCatching { uriHandler.openUri(LEGAL_SUPPORT_URL) } },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("技术支持与联系（在线）")
            }
        }
    }
    val doc = legalDocs.firstOrNull { it.title == selectedTitle } ?: return
    val assets = LocalContext.current.assets
    val body by produceState("正在读取…", doc.asset) {
        value = withContext(Dispatchers.IO) {
            try {
                assets.open(doc.asset).bufferedReader().use { it.readText() }
            } catch (_: java.io.IOException) {
                "读取失败，可点击下方查看在线版或联系 KiesPro（1511936608@qq.com）。"
            }
        }
    }
    AlertDialog(
        onDismissRequest = { selectedTitle = null },
        title = { Text(doc.title) },
        text = {
            SelectionContainer {
                Text(
                    parseBoldAnnotated(body),
                    modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                    fontSize = 15.sp,
                    lineHeight = 24.sp,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = { runCatching { uriHandler.openUri(doc.webUrl) } }) {
                Text("在线网页版")
            }
        },
        confirmButton = {
            TextButton(onClick = { selectedTitle = null }) { Text("关闭") }
        },
    )
}

private val BOLD_SPAN_RE = Regex("\\*\\*(.+?)\\*\\*")

private fun parseBoldAnnotated(raw: String): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    for (match in BOLD_SPAN_RE.findAll(raw)) {
        if (match.range.first > cursor) {
            append(raw.substring(cursor, match.range.first))
        }
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
            append(match.groupValues[1])
        }
        cursor = match.range.last + 1
    }
    if (cursor < raw.length) {
        append(raw.substring(cursor))
    }
}

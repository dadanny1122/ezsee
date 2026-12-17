package io.github.dadanny1122.ezsee

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

/** 打開官方 Claude／Gemini App，或用 Claude App 開某段對話、某個專案的連結。 */
object OfficialApps {
    const val CLAUDE_PKG = "com.anthropic.claude"
    const val GEMINI_PKG = "com.google.android.apps.bard"

    fun openClaudeApp(context: Context) =
        launch(context, CLAUDE_PKG, "https://claude.ai/recents")

    fun openGeminiApp(context: Context) =
        launch(context, GEMINI_PKG, "https://gemini.google.com/app")

    /** 優先用 Claude App 開 claude.ai 連結（對話、專案），沒裝 App 就用瀏覽器。 */
    fun openClaudeLink(context: Context, url: String) = openInApp(context, url, CLAUDE_PKG)

    private fun openInApp(context: Context, url: String, pkg: String) {
        val uri = Uri.parse(url)
        val inApp = Intent(Intent.ACTION_VIEW, uri)
            .setPackage(pkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(inApp)
        } catch (_: ActivityNotFoundException) {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** 釘選連結屬於哪一家：決定用哪個 App 開、顯示什麼圖示。 */
    enum class LinkKind(val label: String, val icon: String, val pkg: String) {
        CLAUDE("Claude", "📌", CLAUDE_PKG),
        GEMINI("Gemini", "✦", GEMINI_PKG),
    }

    fun linkKind(url: String): LinkKind? {
        val uri = runCatching { Uri.parse(url.trim()) }.getOrNull() ?: return null
        if (uri.scheme != "https") return null
        val host = uri.host ?: return null
        return when {
            host == "claude.ai" || host.endsWith(".claude.ai") -> LinkKind.CLAUDE
            host == "gemini.google.com" || host == "g.co" -> LinkKind.GEMINI
            else -> null
        }
    }

    /** 依網址自動選 Claude App 或 Gemini App 開；沒裝就用瀏覽器。 */
    fun openPinLink(context: Context, url: String) {
        ClaudeStore.touchPin(context, url)
        // 從 Gemini App 同步來的項目只有標題：交給無障礙服務在 Gemini App 側邊欄點開
        GeminiAppSyncService.titleFromUrl(url)?.let {
            GeminiAppSyncService.openByTitle(context, it)
            return
        }
        val kind = linkKind(url) ?: LinkKind.CLAUDE
        openInApp(context, url, kind.pkg)
    }

    /** 從分享進來的文字裡找出第一個 claude.ai／gemini 網址。 */
    fun findLink(text: String?): String? =
        text?.let { Regex("""https://[^\s"'<>]+""").findAll(it).map { m -> m.value.trimEnd('.', ',', ')', '」') } }
            ?.firstOrNull { linkKind(it) != null }

    /** 只接受 claude.ai 的網址。 */
    fun isClaudeLink(url: String): Boolean {
        val uri = runCatching { Uri.parse(url.trim()) }.getOrNull() ?: return false
        return uri.scheme == "https" && (uri.host == "claude.ai" || uri.host?.endsWith(".claude.ai") == true)
    }

    private fun launch(context: Context, pkg: String, webFallback: String) {
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)
            ?: Intent(Intent.ACTION_VIEW, Uri.parse(webFallback))
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

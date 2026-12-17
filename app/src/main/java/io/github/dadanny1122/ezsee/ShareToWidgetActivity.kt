package io.github.dadanny1122.ezsee

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * 從 Chrome、Claude App、Gemini App 按「分享」→ 選本 App，就把那個對話／專案網址加到小工具清單。
 * 不顯示畫面，加完跳一個提示就結束。
 */
class ShareToWidgetActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent?.takeIf { it.action == Intent.ACTION_SEND }
            ?.getStringExtra(Intent.EXTRA_TEXT)
        val url = OfficialApps.findLink(text)
        if (url == null) {
            Toast.makeText(this, "沒有找到 claude.ai 或 gemini.google.com 的網址", Toast.LENGTH_LONG).show()
        } else {
            val kind = OfficialApps.linkKind(url)!!
            // 標題：優先用分享附帶的主旨，其次是網址前面的文字
            val title = listOf(
                intent.getStringExtra(Intent.EXTRA_SUBJECT),
                intent.getStringExtra(Intent.EXTRA_TITLE),
                text?.substringBefore(url)?.trim()?.trimEnd(':', '：', '-', '|'),
            ).firstOrNull { !it.isNullOrBlank() && it.length <= 60 }
                ?.removeSuffix(" - Claude")?.removeSuffix(" | Claude")?.trim()
                ?: "${kind.label} 對話"
            ClaudeStore.upsertPin(this, title, url)
            ClaudeWidget.refreshAll(this)
            val note = if (url.contains("/share/")) "\n注意：這是公開分享的快照連結，看不到之後的新訊息" else ""
            Toast.makeText(this, "已加入小工具的 ${kind.label} 清單：$title$note", Toast.LENGTH_LONG).show()
        }
        finish()
    }
}

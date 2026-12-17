package io.github.dadanny1122.ezsee

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.view.View
import android.widget.RemoteViews

/**
 * 桌面小工具，標題列可以直接切換兩種模式（不用先打開彈出視窗）：
 * - Gemini：輸入列和「＋ 新對話」直接開 Gemini App；清單是你的 Gemini 對話。
 * - Claude：輸入列和「＋ 新對話」直接開 Claude App；清單是你的 Claude 對話／專案。
 * 不需要任何 API 金鑰，對話都在官方 App 裡進行。
 */
class ClaudeWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { manager.updateAppWidget(it, buildViews(context)) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_SET_MODE) {
            setMode(context, intent.getStringExtra(EXTRA_MODE) ?: MODE_GEMINI)
            refreshAll(context)
            return
        }
        super.onReceive(context, intent)
    }

    companion object {
        private const val MAX_RECENT = 8
        private const val ACTION_SET_MODE = "io.github.dadanny1122.ezsee.WIDGET_SET_MODE"
        private const val EXTRA_MODE = "mode"
        private const val MODE_GEMINI = ClaudeChatActivity.TAB_GEMINI
        private const val MODE_CLAUDE = ClaudeChatActivity.TAB_CLAUDE
        private const val PREFS = "claude_widget_prefs"
        private const val CLAUDE_NEW_URL = "https://claude.ai/new"
        private const val GEMINI_NEW_URL = "https://gemini.google.com/app"

        private fun mode(context: Context) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(EXTRA_MODE, MODE_GEMINI) ?: MODE_GEMINI

        private fun setMode(context: Context, mode: String) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(EXTRA_MODE, mode).apply()

        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, ClaudeWidget::class.java))
            if (ids.isEmpty()) return
            val views = buildViews(context)
            ids.forEach { manager.updateAppWidget(it, views) }
        }

        private fun buildViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.claude_widget)
            val claude = mode(context) == MODE_CLAUDE
            val kind = if (claude) OfficialApps.LinkKind.CLAUDE else OfficialApps.LinkKind.GEMINI

            // 標題列：標誌＋切換鈕
            val accent = if (claude) R.drawable.bg_claude_button else R.drawable.bg_gemini_button
            views.setInt(R.id.claude_new, "setBackgroundResource", accent)
            views.setImageViewResource(R.id.claude_logo, R.drawable.ic_ezsee_logo)
            listOf(R.id.claude_tab_gemini to !claude, R.id.claude_tab_claude to claude).forEach { (id, sel) ->
                views.setInt(id, "setBackgroundResource", if (sel) accent else 0)
                views.setTextColor(id, Color.parseColor(if (sel) "#FFFFFF" else "#99FFFFFF"))
            }
            views.setOnClickPendingIntent(R.id.claude_tab_gemini, modeIntent(context, MODE_GEMINI, 10))
            views.setOnClickPendingIntent(R.id.claude_tab_claude, modeIntent(context, MODE_CLAUDE, 11))

            views.setTextViewText(
                R.id.claude_ask,
                if (claude) "在 Claude App 開新對話…" else "在 Gemini App 開新對話…"
            )
            val openNew = activityIntent(
                context, if (claude) 4 else 1,
                ClaudeChatActivity.newChatIntent(context)
                    .putExtra(ClaudeChatActivity.EXTRA_OPEN_URL, if (claude) CLAUDE_NEW_URL else GEMINI_NEW_URL)
            )
            views.setOnClickPendingIntent(R.id.claude_new, openNew)
            views.setOnClickPendingIntent(R.id.claude_ask, openNew)
            // 點小工具空白處：打開彈出清單，停在目前選的模式
            views.setOnClickPendingIntent(
                R.id.claude_root,
                activityIntent(
                    context, 5,
                    ClaudeChatActivity.newChatIntent(context).putExtra(ClaudeChatActivity.EXTRA_TAB, mode(context))
                )
            )
            // ⟳：實驗性的一鍵同步（預設關閉，要在 ⚙ 打開）
            views.setViewVisibility(R.id.claude_sync, if (ClaudeStore.experimentalSync(context)) View.VISIBLE else View.GONE)
            views.setOnClickPendingIntent(
                R.id.claude_sync,
                if (claude) activityIntent(
                    context, 6,
                    Intent(context, SyncActivity::class.java).putExtra(SyncActivity.EXTRA_KIND, MODE_CLAUDE)
                )
                // Gemini：Google 不允許在 App 內網頁登入，改由無障礙服務讀已登入的 Gemini App 側邊欄
                else activityIntent(
                    context, 7,
                    ClaudeChatActivity.newChatIntent(context)
                        .putExtra(ClaudeChatActivity.EXTRA_GEMINI_SYNC, true)
                )
            )
            // ⚙：打開彈出清單（可新增、改名、釘選、匯入，以及設定）
            views.setOnClickPendingIntent(
                R.id.claude_settings,
                activityIntent(
                    context, 2,
                    ClaudeChatActivity.newChatIntent(context).putExtra(ClaudeChatActivity.EXTRA_TAB, mode(context))
                )
            )

            // 只顯示目前模式的連結：已釘選照你排的順序在前，其餘依最近打開的時間排
            val allPins = ClaudeStore.pins(context).filter { OfficialApps.linkKind(it.url) == kind }
            val pins = allPins.filter { it.pinned } +
                allPins.filterNot { it.pinned }.sortedByDescending { it.lastOpened }.take(MAX_RECENT)
            val items = RemoteViews.RemoteCollectionItems.Builder()
                .setViewTypeCount(1)
                .setHasStableIds(true)
            pins.forEach { pin ->
                val item = RemoteViews(context.packageName, R.layout.claude_widget_item)
                item.setTextViewText(R.id.claude_item_icon, if (pin.pinned) "📌" else if (claude) "💬" else kind.icon)
                item.setTextViewText(R.id.claude_item_title, pin.title)
                item.setOnClickFillInIntent(
                    R.id.claude_item_root,
                    Intent().putExtra(ClaudeChatActivity.EXTRA_OPEN_URL, pin.url)
                )
                items.addItem(("pin:" + pin.url).hashCode().toLong(), item)
            }
            views.setRemoteAdapter(R.id.claude_list, items.build())
            // 清單項目的點擊範本：填入網址（必須是 MUTABLE 才能填入）
            views.setPendingIntentTemplate(
                R.id.claude_list,
                PendingIntent.getActivity(
                    context, 3, ClaudeChatActivity.newChatIntent(context),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
            )
            val empty = pins.isEmpty()
            views.setTextViewText(
                R.id.claude_empty,
                if (claude) "還沒有 Claude 對話，按 ⚙ 新增" else "還沒有 Gemini 對話，按 ⚙ 新增"
            )
            views.setViewVisibility(R.id.claude_list, if (empty) View.GONE else View.VISIBLE)
            views.setViewVisibility(R.id.claude_empty, if (empty) View.VISIBLE else View.GONE)
            return views
        }

        private fun modeIntent(context: Context, mode: String, requestCode: Int) =
            PendingIntent.getBroadcast(
                context, requestCode,
                Intent(context, ClaudeWidget::class.java).setAction(ACTION_SET_MODE).putExtra(EXTRA_MODE, mode),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        private fun activityIntent(context: Context, requestCode: Int, intent: Intent) =
            PendingIntent.getActivity(
                context, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
    }
}

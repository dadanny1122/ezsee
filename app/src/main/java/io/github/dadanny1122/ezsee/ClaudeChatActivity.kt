package io.github.dadanny1122.ezsee

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 從桌面小工具彈出的對話清單（不需要任何 API 金鑰）。背景透明，看起來像浮在桌面上；
 * 點視窗外面就關掉。分頁切換 Gemini／Claude，點一則對話就用官方 App 打開。
 */
class ClaudeChatActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_OPEN_URL = "open_url"
        const val EXTRA_TAB = "tab"
        const val EXTRA_GEMINI_SYNC = "gemini_sync"
        const val TAB_GEMINI = "gemini"
        const val TAB_CLAUDE = "claude"

        private const val BG = "#262624"
        private const val SURFACE = "#30302E"
        private const val ORANGE = "#D97757"
        private const val GEMINI_BLUE = "#4C7CF3"

        private const val GUIDE_CLAUDE = """這裡會列出你的 Claude 對話和專案，點一下用 Claude App 開。加入方式：

1. 一次匯入全部：claude.ai → 設定 → 隱私 → 匯出資料。收到 email 後下載 zip，回來按「⤓ 匯入檔案」選它。
2. 單一對話：在 Claude App 或 Chrome 打開對話 → 分享 → 選「加到桌面小工具」。
3. 貼網址：複製對話網址，按「＋」會自動帶入。

清單只存在這支手機，不會上傳。"""

        private const val GUIDE_GEMINI = """這裡會列出你的 Gemini 對話，點一下用 Gemini App 開。加入方式：

1. 單一對話：在 Chrome 打開 gemini.google.com 的對話 → 分享 → 選「加到桌面小工具」。
2. 貼網址：複製對話網址（gemini.google.com/app/…），按「＋」會自動帶入。
3. 匯入檔案：任何含有 Gemini 對話網址的檔案（筆記、書籤、清單備份）都可以用「⤓ 匯入檔案」。

註：Google Takeout 的 Gemini 紀錄通常不含對話網址，所以多半匯不出清單。"""
        private const val TEXT = "#F5F4EE"

        fun newChatIntent(context: Context) = Intent(context, ClaudeChatActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }

    private lateinit var tabGeminiBtn: TextView
    private lateinit var tabClaudeBtn: TextView
    private lateinit var claudePage: ScrollView
    private lateinit var claudeList: LinearLayout
    private var currentTab = TAB_GEMINI

    // 匯入：使用者自己選檔案（Claude 匯出的 zip／conversations.json、清單備份、任何含網址的檔案）
    private val importPicker = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) importLinks(uri) }

    // 匯出：把目前清單存成 JSON 備份
    private val exportPicker = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> if (uri != null) exportLinks(uri) }

    private val dp by lazy { resources.displayMetrics.density }
    private fun Int.dp() = (this * dp).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra(EXTRA_GEMINI_SYNC, false)) {
            if (ClaudeStore.experimentalSync(this)) GeminiAppSyncService.startSync(this)
            finish()
            return
        }
        // 從小工具點了某則對話（或「新對話」）：直接交給官方 App 開，不顯示清單
        intent.getStringExtra(EXTRA_OPEN_URL)?.let { url ->
            OfficialApps.openPinLink(this, url)
            finish()
            return
        }
        setContentView(buildUi())
        switchTab(intent.getStringExtra(EXTRA_TAB) ?: ClaudeStore.tab(this))
        // 第一次打開：自動跳出首次設定精靈（之後從 ⚙ 重新打開）
        if (savedInstanceState == null) SetupWizardActivity.showOnceIfNeeded(this)
    }

    override fun onResume() {
        super.onResume()
        // 從同步畫面回來時更新清單
        if (::claudePage.isInitialized) renderClaudePage()
    }

    override fun onDestroy() {
        super.onDestroy()
        // 保險：關掉彈出視窗時再同步一次桌面小工具（刪除、改名、釘選都會反映上去）
        ClaudeWidget.refreshAll(applicationContext)
    }

    // ---------- 畫面 ----------

    private fun buildUi(): View {
        val root = FrameLayout(this).apply {
            setOnClickListener { finish() } // 點卡片外面＝關閉，回桌面
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true // 吃掉點擊，避免點卡片時關閉
            background = GradientDrawable().apply {
                setColor(Color.parseColor(BG))
                cornerRadius = 28f * dp
            }
            setPadding(16.dp(), 14.dp(), 16.dp(), 14.dp())
        }
        val screenH = resources.displayMetrics.heightPixels
        val cardParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.BOTTOM
        ).apply { setMargins(10.dp(), (screenH * 0.28f).toInt(), 10.dp(), 10.dp()) }
        root.addView(card, cardParams)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }

        // 標題列：切換鈕、官方 App、設定、關閉
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val toggle = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = pill(SURFACE)
            setPadding(3.dp(), 3.dp(), 3.dp(), 3.dp())
        }
        tabGeminiBtn = tab("Gemini") { switchTab(TAB_GEMINI) }
        tabClaudeBtn = tab("Claude") { switchTab(TAB_CLAUDE) }
        toggle.addView(tabGeminiBtn)
        toggle.addView(tabClaudeBtn)
        header.addView(toggle)
        header.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        header.addView(TextView(this).apply {
            text = "官方 ↗"
            textSize = 12f
            setTextColor(Color.parseColor(TEXT))
            background = pill(SURFACE)
            setPadding(10.dp(), 5.dp(), 10.dp(), 5.dp())
            setOnClickListener {
                if (currentTab == TAB_CLAUDE) OfficialApps.openClaudeApp(this@ClaudeChatActivity)
                else OfficialApps.openGeminiApp(this@ClaudeChatActivity)
                finish()
            }
        })
        header.addView(iconButton("⚙") { showSettings() })
        header.addView(iconButton("✕") { finish() })
        card.addView(header)

        claudeList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 8.dp(), 0, 8.dp())
        }
        claudePage = ScrollView(this).apply { addView(claudeList) }
        card.addView(claudePage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    /** ⚙：目前只有一個開關——實驗性的清單同步（預設關閉）。 */
    private fun showSettings() {
        val box = android.widget.CheckBox(this).apply {
            text = "實驗功能：自動同步對話清單"
            isChecked = ClaudeStore.experimentalSync(this@ClaudeChatActivity)
        }
        val note = TextView(this).apply {
            text = "開啟後會出現「⟳ 同步」：Claude 是在 App 內登入 claude.ai 讀取清單；Gemini 是用無障礙服務讀 Gemini App 的側邊欄。" +
                "這不是官方提供的方式，可能違反網站的使用條款，網站改版也可能失效。帳號密碼不會被儲存，清單只存在這支手機。"
            textSize = 13f
            setPadding(0, 8.dp(), 0, 0)
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp(), 12.dp(), 20.dp(), 0)
            addView(box)
            addView(note)
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("設定")
            .setView(layout)
            .setNeutralButton("充電邊緣光") { _, _ ->
                // 只有邊緣光／Gemini 自動同步需要無障礙；這裡帶使用者解除受限制的設定並開啟
                startActivity(SetupWizardActivity.intent(this, SetupWizardActivity.MODE_ADVANCED))
            }
            .setNegativeButton("取消", null)
            .setPositiveButton("儲存") { _, _ ->
                ClaudeStore.setExperimentalSync(this, box.isChecked)
                renderClaudePage()
                ClaudeWidget.refreshAll(this)
            }
            .show()
    }

    // ---------- 分頁 ----------

    private fun switchTab(tab: String) {
        currentTab = if (tab == TAB_CLAUDE) TAB_CLAUDE else TAB_GEMINI
        ClaudeStore.setTab(this, currentTab)
        val claude = currentTab == TAB_CLAUDE
        listOf(tabGeminiBtn to !claude, tabClaudeBtn to claude).forEach { (v, sel) ->
            v.background = if (sel) pill(if (claude) ORANGE else GEMINI_BLUE) else null
            v.setTextColor(Color.parseColor(if (sel) "#FFFFFF" else "#99FFFFFF"))
        }
        renderClaudePage()
    }

    // ---------- Claude 頁：對話／專案清單 ----------

    /** 清單頁目前顯示哪一種：Claude 分頁 → Claude；Gemini 分頁的 📂 → Gemini。 */
    private fun listKind() =
        if (currentTab == TAB_CLAUDE) OfficialApps.LinkKind.CLAUDE else OfficialApps.LinkKind.GEMINI

    private fun claudePins() = ClaudeStore.pins(this)
        .filter { OfficialApps.linkKind(it.url) == listKind() }

    private fun renderClaudePage() {
        claudeList.removeAllViews()
        claudeList.addView(TextView(this).apply {
            text = if (listKind() == OfficialApps.LinkKind.CLAUDE) "＋ 新增對話或專案" else "＋ 新增 Gemini 對話"
            textSize = 14f
            setTextColor(Color.parseColor(TEXT))
            background = pill(SURFACE)
            gravity = Gravity.CENTER
            setPadding(12.dp(), 10.dp(), 12.dp(), 10.dp())
            setOnClickListener { editPinDialog(null) }
        })
        val tools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 6.dp(), 0, 0)
        }
        fun toolBtn(t: String, onClick: () -> Unit) = TextView(this).apply {
            text = t
            textSize = 13f
            setTextColor(Color.parseColor(TEXT))
            background = pill(SURFACE)
            gravity = Gravity.CENTER
            setPadding(10.dp(), 8.dp(), 10.dp(), 8.dp())
            setOnClickListener { onClick() }
        }
        if (ClaudeStore.experimentalSync(this)) {
            tools.addView(toolBtn("⟳ 同步") {
                if (listKind() == OfficialApps.LinkKind.CLAUDE)
                    startActivity(Intent(this, SyncActivity::class.java).putExtra(SyncActivity.EXTRA_KIND, TAB_CLAUDE))
                else GeminiAppSyncService.startSync(this)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 6.dp() })
        }
        tools.addView(toolBtn("⤓ 匯入檔案") { importPicker.launch(arrayOf("*/*")) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 6.dp() })
        tools.addView(toolBtn("⤒ 匯出備份") { exportPicker.launch("我的對話清單.json") },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        claudeList.addView(tools)
        if (listKind() == OfficialApps.LinkKind.GEMINI && ClaudeStore.experimentalSync(this)) {
            claudeList.addView(TextView(this).apply {
                text = "🩺 診斷 Gemini 同步"
                textSize = 12f
                setTextColor(Color.parseColor("#99FFFFFF"))
                setPadding(6.dp(), 8.dp(), 6.dp(), 2.dp())
                setOnClickListener {
                    android.app.AlertDialog.Builder(this@ClaudeChatActivity)
                        .setTitle("Gemini 同步診斷")
                        .setMessage(Diag.report(this@ClaudeChatActivity))
                        .setPositiveButton("好", null)
                        .setNeutralButton("無障礙設定") { _, _ ->
                            startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }
                        .show()
                }
            })
        }
        claudeList.addView(TextView(this).apply {
            text = if (listKind() == OfficialApps.LinkKind.CLAUDE)
                "小技巧：在 Chrome 打開 claude.ai 的對話 → 分享 → 選「加到桌面小工具」，就會自動加進來。"
            else "小技巧：在 Chrome 打開 gemini.google.com 的對話 → 分享 → 選「加到桌面小工具」，就會自動加進來。"
            textSize = 11f
            setTextColor(Color.parseColor("#77FFFFFF"))
            setPadding(4.dp(), 6.dp(), 4.dp(), 4.dp())
        })

        val all = claudePins()
        val pinned = all.filter { it.pinned }
        val recent = all.filterNot { it.pinned }.sortedByDescending { it.lastOpened }
        if (pinned.isNotEmpty()) {
            claudeList.addView(sectionLabel("已釘選"))
            pinned.forEach { claudeList.addView(claudeRow(it)) }
        }
        if (all.isEmpty()) {
            claudeList.addView(sectionLabel("開始使用"))
            claudeList.addView(TextView(this).apply {
                text = if (listKind() == OfficialApps.LinkKind.CLAUDE) GUIDE_CLAUDE else GUIDE_GEMINI
                textSize = 13f
                setLineSpacing(0f, 1.25f)
                setTextColor(Color.parseColor("#CCFFFFFF"))
                background = pill(SURFACE)
                setPadding(14.dp(), 12.dp(), 14.dp(), 12.dp())
            })
            return
        }
        claudeList.addView(sectionLabel("最近項目"))
        if (recent.isEmpty()) {
            claudeList.addView(TextView(this).apply {
                text = "還沒有項目"
                textSize = 13f
                setTextColor(Color.parseColor("#66FFFFFF"))
                setPadding(8.dp(), 6.dp(), 8.dp(), 6.dp())
            })
        }
        recent.forEach { claudeList.addView(claudeRow(it)) }
    }

    private fun sectionLabel(t: String) = TextView(this).apply {
        text = t
        textSize = 12f
        setTextColor(Color.parseColor("#88FFFFFF"))
        setPadding(8.dp(), 14.dp(), 8.dp(), 4.dp())
    }

    private fun claudeRow(pin: ClaudePin): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8.dp(), 2.dp(), 0, 2.dp())
            isClickable = true
            setOnClickListener {
                OfficialApps.openPinLink(this@ClaudeChatActivity, pin.url)
                finish()
            }
            setOnLongClickListener { showPinMenu(this, pin); true }
        }
        row.addView(TextView(this).apply {
            text = if (pin.pinned) "📌" else "💬"
            textSize = 14f
        })
        row.addView(TextView(this).apply {
            text = pin.title
            textSize = 15f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(Color.parseColor(TEXT))
            setPadding(10.dp(), 10.dp(), 4.dp(), 10.dp())
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val more = iconButton("⋯") {}
        more.setOnClickListener { showPinMenu(more, pin) }
        row.addView(more)
        return row
    }

    private fun showPinMenu(anchor: View, pin: ClaudePin) {
        val menu = android.widget.PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, if (pin.pinned) "取消釘選" else "釘選")
        menu.menu.add(0, 2, 1, "重新命名／更新網址")
        if (pin.pinned) {
            menu.menu.add(0, 3, 2, "上移")
            menu.menu.add(0, 4, 3, "下移")
        }
        menu.menu.add(0, 5, 4, "刪除")
        menu.setOnMenuItemClickListener { item ->
            val list = ClaudeStore.pins(this).toMutableList()
            val i = list.indexOfFirst { it.url == pin.url }
            if (i < 0) return@setOnMenuItemClickListener true
            when (item.itemId) {
                1 -> list[i] = list[i].copy(pinned = !list[i].pinned)
                2 -> { editPinDialog(pin); return@setOnMenuItemClickListener true }
                3, 4 -> {
                    // 只在同一種（Claude 或 Gemini）「已釘選」項目之間移動
                    val kind = OfficialApps.linkKind(pin.url)
                    val pinnedIdx = list.indices.filter {
                        list[it].pinned && OfficialApps.linkKind(list[it].url) == kind
                    }
                    val pos = pinnedIdx.indexOf(i)
                    val other = pinnedIdx.getOrNull(if (item.itemId == 3) pos - 1 else pos + 1)
                    if (other != null) java.util.Collections.swap(list, i, other)
                }
                5 -> list.removeAt(i)
            }
            ClaudeStore.setPins(this, list)
            renderClaudePage()
            ClaudeWidget.refreshAll(this)
            true
        }
        menu.show()
    }

    /** 新增（pin == null）或編輯一個 Claude 對話／專案。新增時會自動讀剪貼簿裡的 claude.ai 網址。 */
    private fun editPinDialog(pin: ClaudePin?) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dp(), 8.dp(), 20.dp(), 0)
        }
        val titleField = EditText(this).apply {
            hint = "名稱，例如：Video Helper P2 進度交接"
            setText(pin?.title.orEmpty())
        }
        val urlField = EditText(this).apply {
            hint = if (listKind() == OfficialApps.LinkKind.CLAUDE) "https://claude.ai/chat/… 或 /project/…"
            else "https://gemini.google.com/app/…"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            val clip = (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                .primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this@ClaudeChatActivity)?.toString()
            setText(pin?.url ?: OfficialApps.findLink(clip)?.takeIf { OfficialApps.linkKind(it) == listKind() }.orEmpty())
        }
        val pinnedBox = android.widget.CheckBox(this).apply {
            text = "釘選"
            isChecked = pin?.pinned ?: false
        }
        box.addView(titleField)
        box.addView(urlField)
        box.addView(pinnedBox)
        android.app.AlertDialog.Builder(this)
            .setTitle(if (pin != null) "編輯" else if (listKind() == OfficialApps.LinkKind.CLAUDE) "新增 Claude 對話／專案" else "新增 Gemini 對話")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("儲存") { _, _ ->
                val url = urlField.text.toString().trim()
                if (OfficialApps.linkKind(url) != listKind()) {
                    val want = if (listKind() == OfficialApps.LinkKind.CLAUDE) "https://claude.ai/" else "https://gemini.google.com/"
                    android.widget.Toast.makeText(this, "請貼 $want 開頭的網址", android.widget.Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val title = titleField.text.toString().trim().ifEmpty { "${listKind().name.lowercase().replaceFirstChar { it.uppercase() }} 對話" }
                val list = ClaudeStore.pins(this).toMutableList()
                list.removeAll { it.url == url && it.url != pin?.url }
                val i = pin?.let { p -> list.indexOfFirst { it.url == p.url } } ?: -1
                val updated = ClaudePin(title, url, pinnedBox.isChecked, pin?.lastOpened ?: System.currentTimeMillis())
                if (i >= 0) list[i] = updated else list.add(0, updated)
                ClaudeStore.setPins(this, list)
                renderClaudePage()
                    ClaudeWidget.refreshAll(this)
            }
            .show()
    }

    private fun importLinks(uri: Uri) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val r = LinkImporter.import(applicationContext, uri)
                    r to ClaudeStore.mergeImported(applicationContext, r.links)
                }
            }
            val msg = result.fold(
                onSuccess = { (r, added) ->
                    if (r.links.isEmpty()) "這個檔案裡找不到 Claude 或 Gemini 的對話網址"
                    else "從${r.source}找到 ${r.links.size} 筆，新增 $added 筆"
                },
                onFailure = { "匯入失敗：${it.message ?: it.javaClass.simpleName}" }
            )
            android.widget.Toast.makeText(this@ClaudeChatActivity, msg, android.widget.Toast.LENGTH_LONG).show()
            renderClaudePage()
            ClaudeWidget.refreshAll(this@ClaudeChatActivity)
        }
    }

    private fun exportLinks(uri: Uri) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openOutputStream(uri)?.use {
                        it.write(LinkImporter.exportJson(ClaudeStore.pins(applicationContext)).toByteArray())
                    } ?: error("無法寫入")
                }.isSuccess
            }
            android.widget.Toast.makeText(
                this@ClaudeChatActivity, if (ok) "已匯出清單" else "匯出失敗", android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun tab(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 12f
        setPadding(12.dp(), 5.dp(), 12.dp(), 5.dp())
        setOnClickListener { onClick() }
    }

    private fun iconButton(symbol: String, onClick: () -> Unit) = TextView(this).apply {
        text = symbol
        textSize = 16f
        gravity = Gravity.CENTER
        setTextColor(Color.parseColor("#AAFFFFFF"))
        layoutParams = LinearLayout.LayoutParams(34.dp(), 34.dp())
        setOnClickListener { onClick() }
    }

    private fun pill(color: String) = GradientDrawable().apply {
        setColor(Color.parseColor(color))
        cornerRadius = 20f * dp
    }
}

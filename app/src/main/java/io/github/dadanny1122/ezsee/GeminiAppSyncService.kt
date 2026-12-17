package io.github.dadanny1122.ezsee

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast

/**
 * Gemini 對話同步（實驗）。只在 Gemini App（com.google.android.apps.bard）裡運作：
 * - SYNC：打開側邊欄，讀取對話標題，存進小工具清單，然後回桌面。
 * - OPEN：打開側邊欄，找到指定標題的對話並點開。
 * 只有在你按了小工具上的按鈕之後的幾秒內才會動作，平常什麼都不做。
 * Gemini App 改版時，下面找按鈕、找清單的規則可能要跟著調整。
 */
class GeminiAppSyncService : AccessibilityService() {

    companion object {
        private const val TIMEOUT_MS = 45_000L
        private const val TITLE_PREFIX = "https://gemini.google.com/app#title="

        private sealed class Job(val at: Long) {
            class Sync(at: Long) : Job(at)
            class Open(at: Long, val title: String) : Job(at)
        }

        @Volatile private var job: Job? = null
        fun hasPendingJob() = job != null

        fun isEnabled(context: Context): Boolean {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
            val me = ComponentName(context, GeminiAppSyncService::class.java)
            return am.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { it.resolveInfo.serviceInfo.let { s -> s.packageName == me.packageName && s.name == me.className } }
        }

        /** 沒開服務時帶去設定頁。回傳 true 表示已開。 */
        private fun ensureEnabled(context: Context): Boolean {
            if (isEnabled(context)) return true
            Toast.makeText(
                context, "請在「已下載的應用程式」裡打開「Gemini 對話同步」，再按一次 ⟳", Toast.LENGTH_LONG
            ).show()
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }

        fun startSync(context: Context) {
            if (!ensureEnabled(context)) return
            job = Job.Sync(System.currentTimeMillis())
            OfficialApps.openGeminiApp(context)
        }

        /** 只有標題、沒有網址的項目（從 Gemini App 讀到的）用這個網址形式存。 */
        fun titleUrl(title: String) = TITLE_PREFIX + Uri.encode(title)
        fun titleFromUrl(url: String): String? =
            if (url.startsWith(TITLE_PREFIX)) Uri.decode(url.removePrefix(TITLE_PREFIX)) else null

        fun openByTitle(context: Context, title: String) {
            if (!isEnabled(context)) {
                // 沒開服務就只開 Gemini App，讓你自己點
                OfficialApps.openGeminiApp(context)
                Toast.makeText(context, "打開「Gemini 對話同步」服務後，就能直接點開「$title」", Toast.LENGTH_LONG).show()
                return
            }
            job = Job.Open(System.currentTimeMillis(), title)
            OfficialApps.openGeminiApp(context)
        }

        // 側邊欄裡不是對話的項目
        private val NOT_CHATS = setOf(
            "新對話", "New chat", "搜尋", "Search", "搜尋對話", "Gem", "Gems", "探索 Gem", "Explore Gems",
            "設定", "Settings", "設定與說明", "Settings & help", "說明", "Help", "活動", "Activity",
            "我的內容", "My stuff", "媒體庫", "Library", "筆記本", "Notebooks", "最近", "Recent", "最近的對話",
            "顯示更多", "Show more", "顯示較少", "Show less", "已排定", "Scheduled", "任務", "Tasks",
            "對話", "Chats", "全部", "All", "Gemini", "升級", "Upgrade", "學生",
            "所有筆記本", "All notebooks", "新增筆記本", "New notebook", "筆記本",
        )
        // 側邊欄打開時看得到的字（2026-12 版 Gemini App：上面是筆記本區，接著「全部」標題，下面才是對話）
        private val DRAWER_MARKERS = setOf(
            "全部", "All", "所有筆記本", "All notebooks", "新增筆記本", "New notebook",
            "新對話", "New chat", "Gems", "探索 Gem", "Explore Gems", "設定與說明", "Settings & help", "我的內容", "My stuff",
        )
        private val ALL_HEADER = setOf("全部", "All")
        private val MENU = Regex("側邊欄|主選單|開啟選單|選單|導覽|Main menu|Open menu|navigation|drawer|sidebar|Menu", RegexOption.IGNORE_CASE)
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastMenuClick = 0L
    private var scrolls = 0
    private var idleScrolls = 0
    private val collected = LinkedHashSet<String>()
    private val notebooks = HashSet<String>()
    private var activeJob: Any? = null

    private var stage = "等待 Gemini App 開啟"
    private var menuTries = 0
    private var keyboardTried = false
    private val watchdog = Runnable { if (job != null) giveUp() }

    /** 失敗時說清楚卡在哪一步。 */
    private fun giveUp() {
        val j = job ?: return
        job = null
        val what = if (j is Job.Sync) "Gemini 同步" else "開啟 Gemini 對話"
        toast("$what 失敗：卡在「$stage」")
        Diag.result(this, "失敗：卡在「$stage」")
        resetProgress()
    }

    private fun resetProgress() {
        stage = "等待 Gemini App 開啟"
        menuTries = 0
        keyboardTried = false
        scrolls = 0
        idleScrolls = 0
        collected.clear()
        notebooks.clear()
    }

    /**
     * 依畫面順序讀清單：「全部」標題之前的是筆記本（記下來排除），之後的才是對話。
     * 捲到看不到「全部」時，整屏都算對話（筆記本名稱仍排除）。
     */
    private fun titlesAfterAllHeader(list: AccessibilityNodeInfo): List<String> {
        val texts = findAll(list) { !it.text.isNullOrBlank() }.map { it.text.toString().trim() }
        val header = texts.indexOfFirst { it in ALL_HEADER }
        if (header >= 0) notebooks.addAll(texts.subList(0, header))
        val body = if (header >= 0) texts.drop(header + 1) else if (scrolls > 0) texts else emptyList()
        return body.filter { it.length in 2..120 && it !in NOT_CHATS && it !in notebooks }
    }
    private val tick = Runnable { step() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Diag.connected(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        Diag.event(this, event?.packageName?.toString())
        val j = job ?: return
        if (System.currentTimeMillis() - j.at > TIMEOUT_MS) { giveUp(); return }
        // 節流：最多每 0.6 秒處理一次。不能每來一個事件就重新計時，
        // 否則輸入框游標閃爍會一直送事件，處理永遠輪不到（上一版卡在鍵盤畫面就是這個原因）
        if (!handler.hasCallbacks(tick)) handler.postDelayed(tick, 600)
    }

    override fun onInterrupt() {}

    private fun step() {
        val j = job ?: return
        if (activeJob !== j) { // 新的一次同步／開啟，從頭來
            activeJob = j
            resetProgress()
            handler.removeCallbacks(watchdog)
            handler.postDelayed(watchdog, TIMEOUT_MS)
            toast(if (j is Job.Sync) "Gemini 同步中，請稍候…" else "正在 Gemini 裡找這則對話…")
        }
        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString()
        Diag.note(this, "畫面：$pkg")
        // Pixel 上的 Gemini 畫面有時由 Google App（googlequicksearchbox）提供
        if (pkg != OfficialApps.GEMINI_PKG && pkg != "com.google.android.googlequicksearchbox") return
        // 1) 鍵盤開著會擋住側邊欄，先收起來
        // 只試一次：☰ 在鍵盤開著時也點得到，收不起來也照樣繼續，避免卡在這裡
        if (!keyboardTried && keyboardShown()) {
            keyboardTried = true
            stage = "收起鍵盤"
            performGlobalAction(GLOBAL_ACTION_BACK)
            handler.postDelayed(tick, 600)
            return
        }
        // 側邊欄打開時才會出現這些字；沒看到就先開側邊欄（避免把聊天內容當成清單）
        // 已經往下捲過的話，標記字可能捲出畫面了，仍當作側邊欄開著（不要再按選單把它關掉）
        val drawerOpen = scrolls > 0 || findAll(root) { n -> n.text?.toString()?.trim() in DRAWER_MARKERS }.isNotEmpty()
        val list = if (drawerOpen) findChatList(root) else null
        if (list == null) {
            openDrawer(root)
            handler.removeCallbacks(tick)
            handler.postDelayed(tick, 900) // 開側邊欄的動畫不一定會送事件，自己再檢查一次
            return
        }
        stage = if (j is Job.Sync) "讀取側邊欄對話（已讀 ${collected.size} 則）" else "在側邊欄找對話"
        when (j) {
            is Job.Sync -> {
                // 讀這一屏「全部」之後的對話，累積起來，再往下捲，直到捲不動或連續兩次沒有新的
                val before = collected.size
                collected.addAll(titlesAfterAllHeader(list))
                if (collected.size == before) idleScrolls++ else idleScrolls = 0
                val canScroll = scrolls < 20 && idleScrolls < 2 &&
                    list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                if (canScroll) {
                    scrolls++
                    handler.removeCallbacks(tick)
                    handler.postDelayed(tick, 700) // 捲動後不一定有事件，自己再排一次
                    return
                }
                job = null
                val titles = collected.toList()
                resetProgress()
                if (titles.isEmpty()) {
                    toast("Gemini 同步：側邊欄裡沒讀到對話")
                    return
                }
                saveTitles(titles)
                performGlobalAction(GLOBAL_ACTION_HOME)
            }
            is Job.Open -> {
                val node = findByText(list, j.title)
                if (node != null) {
                    job = null
                    scrolls = 0
                    clickable(node)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } else if (scrolls < 6 && list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                    scrolls++
                } else {
                    job = null
                    scrolls = 0
                    toast("在 Gemini 側邊欄找不到「${j.title}」")
                }
            }
        }
    }

    /**
     * 2) 開側邊欄：先找有「選單／側邊欄」說明的按鈕；找不到就按左上角那顆 ☰（沒有文字的按鈕）；
     *    再不行就從螢幕左緣往右滑。
     */
    private fun openDrawer(root: AccessibilityNodeInfo) {
        val now = System.currentTimeMillis()
        if (now - lastMenuClick < 1500) return
        lastMenuClick = now
        menuTries++
        stage = "打開側邊欄（第 $menuTries 次）"
        val byLabel = findAll(root) { n ->
            val d = n.contentDescription?.toString().orEmpty()
            d.isNotEmpty() && MENU.containsMatchIn(d) && clickable(n) != null
        }.firstOrNull()
        if (byLabel != null && menuTries <= 2) {
            clickable(byLabel)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            return
        }
        val screen = resources.displayMetrics
        val topLeft = findAll(root) { n ->
            if (!n.isClickable || !n.isVisibleToUser) return@findAll false
            val r = android.graphics.Rect().also { n.getBoundsInScreen(it) }
            r.left < screen.widthPixels * 0.2 && r.top < screen.heightPixels * 0.15 &&
                r.width() < screen.widthPixels * 0.3 && r.height() > 0
        }.minByOrNull { n -> android.graphics.Rect().also { n.getBoundsInScreen(it) }.let { it.left + it.top } }
        if (topLeft != null && menuTries <= 4) {
            topLeft.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            return
        }
        swipeFromLeftEdge()
    }

    private fun swipeFromLeftEdge() {
        val m = resources.displayMetrics
        val y = m.heightPixels * 0.45f
        val path = android.graphics.Path().apply {
            moveTo(4f, y)
            lineTo(m.widthPixels * 0.75f, y)
        }
        val stroke = android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 300)
        dispatchGesture(android.accessibilityservice.GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun keyboardShown(): Boolean = runCatching {
        windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    }.getOrDefault(false)

    /** 側邊欄裡「文字項目最多的那個可捲動清單」就當成對話清單。 */
    private fun findChatList(root: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        findAll(root) { it.isScrollable }.firstOrNull { sc ->
            findAll(sc) { it.text?.toString()?.trim() in ALL_HEADER }.isNotEmpty()
        } ?: findAll(root) { it.isScrollable }
            .map { it to chatTitles(it).size }
            .filter { it.second >= 2 }
            .maxByOrNull { it.second }?.first

    private fun chatTitles(list: AccessibilityNodeInfo): List<String> {
        val out = LinkedHashSet<String>()
        findAll(list) { n -> !n.text.isNullOrBlank() && clickable(n) != null }.forEach { n ->
            val t = n.text.toString().trim()
            if (t.length in 2..120 && t !in NOT_CHATS) out += t
        }
        return out.toList()
    }

    private fun saveTitles(titles: List<String>) {
        val existing = ClaudeStore.pins(this).filter { OfficialApps.linkKind(it.url) == OfficialApps.LinkKind.GEMINI }
        // 已經有真正網址的同名對話就沿用網址，其他用標題形式
        val links = titles.map { t -> (existing.firstOrNull { it.title == t }?.url ?: titleUrl(t)) to t }
        val (added, removed) = ClaudeStore.syncFromSite(this, OfficialApps.LinkKind.GEMINI, links)
        ClaudeWidget.refreshAll(this)
        toast("Gemini 同步完成：共 ${titles.size} 則，新增 $added、移除 $removed")
        Diag.result(this, "成功：${titles.size} 則")
    }

    private fun findByText(root: AccessibilityNodeInfo, text: String) =
        findAll(root) { it.text?.toString()?.trim() == text }.firstOrNull()

    private fun clickable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = n
        repeat(4) {
            if (cur == null) return null
            if (cur!!.isClickable) return cur
            cur = cur!!.parent
        }
        return null
    }

    private fun findAll(root: AccessibilityNodeInfo, match: (AccessibilityNodeInfo) -> Boolean): List<AccessibilityNodeInfo> {
        val out = mutableListOf<AccessibilityNodeInfo>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        var visited = 0
        while (stack.isNotEmpty() && visited < 3000) {
            val n = stack.removeLast()
            visited++
            if (match(n)) out += n
            for (i in n.childCount - 1 downTo 0) n.getChild(i)?.let { stack.add(it) }
        }
        return out
    }

    private fun toast(msg: String) = handler.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
}

/** 診斷資訊：存在 SharedPreferences，讓 App 裡的「診斷」看得到服務目前狀態。 */
object Diag {
    private const val PREFS = "gemini_sync_diag"
    private var lastSave = 0L

    private fun sp(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun connected(c: Context) = sp(c).edit().putLong("connected", System.currentTimeMillis()).apply()

    fun event(c: Context, pkg: String?) {
        val now = System.currentTimeMillis()
        if (now - lastSave < 1000) return // 不要每個事件都寫
        lastSave = now
        sp(c).edit().putLong("event", now).putString("eventPkg", pkg).apply()
    }

    fun note(c: Context, msg: String) = sp(c).edit().putString("note", msg).apply()
    fun result(c: Context, msg: String) =
        sp(c).edit().putString("result", msg).putLong("resultAt", System.currentTimeMillis()).apply()

    fun report(c: Context): String {
        val p = sp(c)
        fun ago(t: Long) = if (t == 0L) "從未" else "${(System.currentTimeMillis() - t) / 1000} 秒前"
        val info = c.packageManager.getPackageInfo(c.packageName, 0)
        return buildString {
            appendLine("App 安裝／更新時間：" + java.text.SimpleDateFormat("MM/dd HH:mm:ss", java.util.Locale.TAIWAN).format(java.util.Date(info.lastUpdateTime)))
            appendLine("服務已開啟：" + if (GeminiAppSyncService.isEnabled(c)) "是" else "否（請到無障礙設定打開）")
            appendLine("服務連線：" + ago(p.getLong("connected", 0)))
            appendLine("最後收到事件：" + ago(p.getLong("event", 0)) + "（" + (p.getString("eventPkg", null) ?: "-") + "）")
            appendLine("最後看到的畫面：" + (p.getString("note", null) ?: "-"))
            appendLine("上次結果：" + (p.getString("result", null) ?: "-") + "（" + ago(p.getLong("resultAt", 0)) + "）")
            append("等待中的工作：" + if (GeminiAppSyncService.hasPendingJob()) "有" else "無")
        }
    }
}

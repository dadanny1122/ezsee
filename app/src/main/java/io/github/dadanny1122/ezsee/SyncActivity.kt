package io.github.dadanny1122.ezsee

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import org.json.JSONTokener

/**
 * 一鍵同步（實驗）：在 App 內開 claude.ai／gemini.google.com。
 * 第一次需要你自己在這個畫面登入（密碼由網站處理，App 不讀也不存），
 * 之後只要按 ⟳，就會讀取網頁上的對話清單並更新小工具。
 */
class SyncActivity : Activity() {

    companion object {
        const val EXTRA_KIND = "kind" // "claude" 或 "gemini"
        private const val POLL_MS = 1500L
        private const val GIVE_UP_MS = 25_000L
    }

    private lateinit var web: WebView
    private lateinit var status: TextView
    private lateinit var detail: TextView
    private lateinit var kind: OfficialApps.LinkKind
    private val handler = Handler(Looper.getMainLooper())
    private var startedAt = 0L
    private var loginShown = false
    private var loginOpened = false
    private var done = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kind = if (intent.getStringExtra(EXTRA_KIND) == ClaudeChatActivity.TAB_CLAUDE)
            OfficialApps.LinkKind.CLAUDE else OfficialApps.LinkKind.GEMINI

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#1F1F1E"))
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 16, 16, 16)
        }
        status = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.WHITE)
            text = "正在讀取 ${kind.label} 對話清單…"
        }
        bar.addView(status, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(TextView(this).apply {
            text = "✕"
            textSize = 18f
            setTextColor(Color.WHITE)
            setPadding(24, 8, 24, 8)
            setOnClickListener { finish() }
        })
        root.addView(bar)
        detail = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.parseColor("#99FFFFFF"))
            setPadding(24, 0, 24, 12)
        }
        root.addView(detail)
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 0, 16, 12)
        }
        fun action(t: String, onClick: () -> Unit) = TextView(this).apply {
            text = t
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(20, 10, 20, 10)
            setOnClickListener { onClick() }
        }
        actions.addView(action("↻ 重新載入") { done = false; startedAt = System.currentTimeMillis(); web.reload() })
        actions.addView(action("在 Chrome 開") {
            runCatching {
                startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse(web.url ?: SiteSync.startUrl(kind))))
            }
        })
        root.addView(actions)

        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.databaseEnabled = true
        web.settings.loadWithOverviewMode = true
        web.settings.useWideViewPort = true
        // 不讓網頁自己開新視窗：否則 Google 一鍵登入（gsi）會把整頁換成 accounts.google.com/gsi/… 的空白頁
        web.settings.javaScriptCanOpenWindowsAutomatically = false
        web.settings.setSupportMultipleWindows(false)
        web.setBackgroundColor(Color.parseColor("#1F1F1E"))
        // 顯示載入進度（不再只是一片白）
        web.webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (!done && newProgress < 100) detail.text = "載入中 $newProgress%　${shortUrl(view.url)}"
            }
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean {
                val host = request.url.host.orEmpty()
                // Claude：App 內網頁不支援「用 Google 登入」，擋下跳去 Google 的整頁轉址，留在 email 登入
                if (kind == OfficialApps.LinkKind.CLAUDE && request.isForMainFrame &&
                    (host == "accounts.google.com" || host.endsWith(".google.com"))) {
                    status.text = "這裡不能用 Google 登入，請在下面用 email 登入（會寄驗證碼）"
                    return true
                }
                return false
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (!done) {
                    detail.text = "已載入：${shortUrl(url)}"
                    schedulePoll(0)
                }
            }

            override fun onReceivedError(
                view: WebView, request: android.webkit.WebResourceRequest, error: android.webkit.WebResourceError
            ) {
                if (request.isForMainFrame) showError("無法連線（${error.description}）", request.url.toString())
            }

            override fun onReceivedHttpError(
                view: WebView, request: android.webkit.WebResourceRequest, response: android.webkit.WebResourceResponse
            ) {
                if (request.isForMainFrame) {
                    val code = response.statusCode
                    val why = when (code) {
                        403 -> "網站拒絕了 App 內的網頁（可能是 Cloudflare 防機器人驗證）"
                        429 -> "太多次請求，請稍後再試"
                        else -> "網站回傳錯誤"
                    }
                    showError("$why（HTTP $code）", request.url.toString())
                }
            }
        }
        root.addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }

        startedAt = System.currentTimeMillis()
        web.loadUrl(SiteSync.startUrl(kind))
    }

    private fun schedulePoll(delay: Long) {
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ poll() }, delay)
    }

    private fun poll() {
        if (done || isFinishing) return
        // 登入完網站可能跳到別頁（例如 claude.ai/new），帶回對話清單頁再讀
        val cur = web.url.orEmpty()
        val home = SiteSync.startUrl(kind)
        if (loginOpened && !isLoginPage(cur) && !cur.startsWith(home) &&
            (cur.contains("claude.ai") || cur.contains("gemini.google.com"))) {
            loginOpened = false
            web.loadUrl(home)
            return
        }
        web.evaluateJavascript(SiteSync.script(kind)) { raw ->
            val json = runCatching { JSONObject(JSONTokener(raw).nextValue() as String) }.getOrNull()
            val links = json?.optJSONArray("links")
            when {
                links != null && links.length() > 0 -> finishSync(links)
                json?.optBoolean("login") == true -> {
                    // 還沒登入：把網頁留給你登入，登入完成後會自動繼續
                    loginShown = true
                    startedAt = System.currentTimeMillis()
                    status.text = "請在下面登入 ${kind.label}，登入後會自動同步並回到桌面"
                    // 直接帶到登入頁（只開一次，避免來回跳）；登入後網站會自動回到對話清單頁
                    if (!loginOpened && !isLoginPage(web.url)) {
                        loginOpened = true
                        web.loadUrl(SiteSync.loginUrl(kind))
                        return@evaluateJavascript
                    }
                    schedulePoll(POLL_MS * 2)
                }
                System.currentTimeMillis() - startedAt > GIVE_UP_MS -> {
                    status.text = "找不到對話清單。若頁面要求登入請先登入，或網站可能改版了。"
                    schedulePoll(POLL_MS * 3)
                }
                else -> schedulePoll(POLL_MS)
            }
        }
    }

    private fun finishSync(arr: org.json.JSONArray) {
        done = true
        val links = List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            o.getString("url") to o.optString("title")
        }
        val (added, removed) = ClaudeStore.syncFromSite(this, kind, links)
        ClaudeWidget.refreshAll(this)
        Toast.makeText(
            this,
            "${kind.label} 同步完成：共 ${links.size} 則，新增 $added、移除 $removed",
            Toast.LENGTH_LONG
        ).show()
        // 同步完直接回桌面：關掉同步頁（以及從小工具開的彈出視窗）
        finishAffinity()
        startActivity(
            android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_HOME)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun shortUrl(url: String?) = url.orEmpty().removePrefix("https://").take(60)

    private fun showError(msg: String, url: String) {
        status.text = msg
        detail.text = shortUrl(url)
    }

    private fun isLoginPage(url: String?) = url != null &&
        (url.contains("accounts.google.com") || url.contains("claude.ai/login"))

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        CookieManager.getInstance().flush() // 保留登入狀態，下次一鍵同步不用再登入
        web.destroy()
        super.onDestroy()
    }
}

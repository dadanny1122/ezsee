package io.github.dadanny1122.ezsee

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * 兩種畫面：
 *
 * 1. 歡迎頁（第一次打開 App 自動出現一次）：只有一頁。說明對話捷徑裝好就能用、不需要任何權限，
 *    可以一鍵把小工具加到桌面，按「開始使用」就關掉。
 * 2. 進階功能設定（從 ⚙ 或歡迎頁的「選用」按鈕進來）：只有要用「充電邊緣光／電池每秒更新」
 *    或「Gemini 自動同步」才需要。帶你解除「受限制的設定」並開啟無障礙服務，已完成的步驟自動略過。
 *
 * 這裡只負責帶路：開關都要使用者自己在系統畫面上按，App 沒辦法、也不會繞過系統限制。
 */
class SetupWizardActivity : AppCompatActivity() {

    companion object {
        /** 改名前的舊版。它有自己的小工具和無障礙服務，名字很像，設定時容易開錯。 */
        const val OLD_PACKAGE = "com.example.myapplication"

        const val EXTRA_MODE = "mode"
        const val MODE_WELCOME = "welcome"
        const val MODE_ADVANCED = "advanced"

        private const val PREFS = "setup_prefs"
        private const val KEY_AUTO_SHOWN = "wizard_auto_shown_v2"
        private const val STATE_SKIPPED = "skipped_restricted"

        private const val BG = "#262624"
        private const val SURFACE = "#30302E"
        private const val ACCENT = "#4C7CF3"
        private const val TEXT = "#F5F4EE"

        fun intent(context: Context, mode: String = MODE_WELCOME) =
            Intent(context, SetupWizardActivity::class.java).putExtra(EXTRA_MODE, mode)

        /** 第一次打開 App 時自動跳出歡迎頁一次。 */
        fun showOnceIfNeeded(activity: Activity) {
            val sp = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (sp.getBoolean(KEY_AUTO_SHOWN, false)) return
            sp.edit().putBoolean(KEY_AUTO_SHOWN, true).apply()
            activity.startActivity(intent(activity, MODE_WELCOME))
        }

        /** 邊緣光／電池每秒更新用的無障礙服務是否已開啟。 */
        fun glowServiceOn(context: Context): Boolean {
            val me = ComponentName(context, EdgeGlowAccessibilityService::class.java)
            val enabled = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return enabled.split(':').any { ComponentName.unflattenFromString(it.trim()) == me }
        }
    }

    private var mode = MODE_WELCOME
    /** 進階設定裡，使用者按了「我做好了」略過「受限制的設定」這一步。 */
    private var restrictedSkipped = false
    private lateinit var content: LinearLayout

    private val dp by lazy { resources.displayMetrics.density }
    private fun Int.dp() = (this * dp).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = if (intent.getStringExtra(EXTRA_MODE) == MODE_ADVANCED) MODE_ADVANCED else MODE_WELCOME
        restrictedSkipped = savedInstanceState?.getBoolean(STATE_SKIPPED, false) ?: false
        setContentView(buildUi())
    }

    override fun onResume() {
        super.onResume()
        // 從系統設定頁回來：重新偵測。系統的「加入小工具」框關掉後，桌面可能晚一點才真的加好，所以再檢查一次。
        render()
        content.postDelayed({ if (!isFinishing && !isDestroyed) render() }, 800)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SKIPPED, restrictedSkipped)
    }

    // ---------- 偵測 ----------

    private fun oldVersionInstalled(): Boolean = try {
        packageManager.getPackageInfo(OLD_PACKAGE, PackageManager.PackageInfoFlags.of(0))
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /** 從 Play 商店安裝的 App 不會被「受限制的設定」鎖住。 */
    private fun installedFromPlay(): Boolean = runCatching {
        packageManager.getInstallSourceInfo(packageName).installingPackageName == "com.android.vending"
    }.getOrDefault(false)

    private fun chatWidgetOnHome(): Boolean =
        AppWidgetManager.getInstance(this)
            .getAppWidgetIds(ComponentName(this, ClaudeWidget::class.java)).isNotEmpty()

    // ---------- 畫面 ----------

    private fun buildUi(): View {
        val root = FrameLayout(this).apply {
            setOnClickListener { finish() } // 點卡片外面＝關閉
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true // 吃掉點擊，避免點卡片時關閉
            background = GradientDrawable().apply {
                setColor(Color.parseColor(BG))
                cornerRadius = 28f * dp
            }
            setPadding(18.dp(), 14.dp(), 18.dp(), 14.dp())
        }
        val cardParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ).apply { setMargins(10.dp(), 40.dp(), 10.dp(), 10.dp()) }
        root.addView(card, cardParams)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = if (mode == MODE_ADVANCED) "充電邊緣光／自動同步" else "歡迎使用 Ezsee"
            textSize = 18f
            setTextColor(Color.parseColor(TEXT))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(TextView(this).apply {
            text = "✕"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#AAFFFFFF"))
            layoutParams = LinearLayout.LayoutParams(34.dp(), 34.dp())
            setOnClickListener { finish() }
        })
        card.addView(header)

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 6.dp(), 0, 4.dp())
        }
        card.addView(ScrollView(this).apply { addView(content) })
        return root
    }

    private fun render() {
        content.removeAllViews()
        if (mode == MODE_ADVANCED) renderAdvanced() else renderWelcome()
    }

    /** 第一次打開：一頁說明，按「開始使用」就好，不需要做任何設定。 */
    private fun renderWelcome() {
        content.addView(body(
            "對話捷徑裝好就能用，不需要任何權限或設定：點清單裡的對話，就會用官方 Claude／Gemini App 直接打開。"
        ))
        if (chatWidgetOnHome()) {
            content.addView(hint("✓ 對話捷徑小工具已經在桌面上了"))
        } else {
            content.addView(button("把對話捷徑小工具加到桌面", primary = true) { pinWidget(ClaudeWidget::class.java) })
        }
        if (oldVersionInstalled()) {
            content.addView(hint(
                "手機上還裝著改名前的舊版 App，它的小工具名字很像，容易搞混。按下面會跳出系統的解除安裝確認框，要你自己按「確定」。"
            ))
            content.addView(button("解除安裝舊版", primary = false) { uninstall(OLD_PACKAGE) })
        }
        content.addView(hint(
            "選用：「充電邊緣光」和電池小工具每秒更新，需要開啟無障礙服務。不用的話可以完全不理它，之後也能在 ⚙ 裡再設定。"
        ))
        content.addView(button("設定充電邊緣光（選用）", primary = false) {
            mode = MODE_ADVANCED
            startActivity(intent(this, MODE_ADVANCED))
            finish()
        })
        content.addView(button("開始使用", primary = true) { finish() })
    }

    /** 進階：只在要用邊緣光／Gemini 自動同步時才需要。已完成的步驟自動略過。 */
    private fun renderAdvanced() {
        if (glowServiceOn(this)) {
            content.addView(body("✓ 無障礙服務已經開好了，插上充電器就會出現邊緣光，電池小工具也會每秒更新。"))
            if (ClaudeStore.experimentalSync(this)) {
                content.addView(hint("要用 ⟳ 同步 Gemini 清單的話，在無障礙設定裡另外打開「Gemini 對話同步」。"))
                content.addView(button("打開無障礙設定", primary = false) { openSafely(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
            }
            content.addView(button("完成", primary = true) { finish() })
            return
        }

        val needUnlock = !installedFromPlay() && !restrictedSkipped
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pill(SURFACE)
            setPadding(16.dp(), 14.dp(), 16.dp(), 14.dp())
        }
        content.addView(box, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = 4.dp() })

        if (needUnlock) {
            box.addView(title("1/2 解除受限制的設定"))
            box.addView(body(
                "Android 會先鎖住不是從 Play 商店安裝的 App 的無障礙設定，這只能由你自己解鎖（任何 App 都沒辦法代勞）：\n\n" +
                    "按下面的按鈕 → 右上角 ⋮ →「允許受限制的設定」→ 用指紋或螢幕鎖確認 → 按返回回到這裡。"
            ))
            box.addView(button("打開 Ezsee 的應用程式資訊", primary = true) { openSafely(appDetailsIntent()) })
            box.addView(hint(
                "⋮ 裡找不到這個選項？系統要等你試著開過一次無障礙才會出現。先按「下一步」去開，開關是灰色的再回來。"
            ))
            box.addView(button("我做好了／下一步", primary = false) {
                restrictedSkipped = true
                render()
            })
        } else {
            box.addView(title(if (installedFromPlay()) "開啟無障礙服務" else "2/2 開啟無障礙服務"))
            var text = "按下面的按鈕 → 在「已下載的應用程式」找到「Ezsee」→ 打開開關 → 按「允許」。\n\n" +
                "這個服務只看充電狀態、畫邊緣光，不會讀取畫面上的內容。"
            if (ClaudeStore.experimentalSync(this)) {
                text += "\n\n要用 ⟳ 同步 Gemini 清單的話，同一頁再打開「Gemini 對話同步」。"
            }
            box.addView(body(text))
            box.addView(button("打開無障礙設定", primary = true) { openSafely(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
            if (!installedFromPlay()) {
                box.addView(hint("開關是灰色的，或跳出「受限制的設定」？代表還要先解鎖。"))
                box.addView(button("回上一步", primary = false) {
                    restrictedSkipped = false
                    render()
                })
            }
        }
        content.addView(TextView(this).apply {
            text = "先不用"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#77FFFFFF"))
            setPadding(4.dp(), 12.dp(), 4.dp(), 4.dp())
            setOnClickListener { finish() }
        })
    }

    // ---------- 動作 ----------

    private fun appDetailsIntent() =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))

    /** 叫出系統的解除安裝確認框（使用者要自己按「確定」）。 */
    private fun uninstall(pkg: String) {
        openSafely(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", pkg, null)))
    }

    private fun pinWidget(provider: Class<*>) {
        val ok = runCatching {
            val m = AppWidgetManager.getInstance(this)
            m.isRequestPinAppWidgetSupported &&
                m.requestPinAppWidget(ComponentName(this, provider), null, null)
        }.getOrDefault(false)
        if (!ok) {
            Toast.makeText(this, "請在桌面空白處長按 →「小工具」→ 找 Ezsee", Toast.LENGTH_LONG).show()
        }
    }

    /** 依序嘗試，第一個打得開的就用；全部失敗才提示。 */
    private fun openSafely(vararg intents: Intent) {
        for (i in intents) {
            try {
                startActivity(i)
                return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        Toast.makeText(this, "這支手機打不開這個設定頁，請到「設定」→「應用程式」裡找 Ezsee", Toast.LENGTH_LONG).show()
    }

    // ---------- 小元件 ----------

    private fun title(t: String) = TextView(this).apply {
        text = t
        textSize = 16f
        setTextColor(Color.parseColor(TEXT))
        setPadding(0, 0, 0, 8.dp())
    }

    private fun body(t: String) = TextView(this).apply {
        text = t
        textSize = 14f
        setLineSpacing(0f, 1.25f)
        setTextColor(Color.parseColor("#DDFFFFFF"))
        setPadding(0, 4.dp(), 0, 10.dp())
    }

    private fun hint(t: String) = TextView(this).apply {
        text = t
        textSize = 12f
        setLineSpacing(0f, 1.2f)
        setTextColor(Color.parseColor("#88FFFFFF"))
        setPadding(0, 10.dp(), 0, 2.dp())
    }

    private fun button(label: String, primary: Boolean, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(Color.parseColor(if (primary) "#FFFFFF" else TEXT))
        background = if (primary) pill(ACCENT) else pill("#3D3D3A")
        setPadding(12.dp(), 11.dp(), 12.dp(), 11.dp())
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = 6.dp() }
        setOnClickListener { onClick() }
    }

    private fun pill(color: String) = GradientDrawable().apply {
        setColor(Color.parseColor(color))
        cornerRadius = 20f * dp
    }
}

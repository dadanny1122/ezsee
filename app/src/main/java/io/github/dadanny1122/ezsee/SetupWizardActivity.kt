package io.github.dadanny1122.ezsee

import android.annotation.SuppressLint
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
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
 * 首次設定精靈：一步一步問，按一下就跳到系統裡對的設定頁。
 *
 * 每次回到這個畫面都會重新偵測，已經做好的步驟自動打勾略過。
 * 這裡只負責「帶路」：所有開關都要使用者自己在系統畫面上按，不會也無法繞過系統限制；
 * 解除安裝也只是叫出系統的確認框，要使用者自己按「確定」。
 */
class SetupWizardActivity : AppCompatActivity() {

    companion object {
        /** 改名前的舊版。它有自己的小工具和無障礙服務，名字很像，設定時容易開錯。 */
        const val OLD_PACKAGE = "com.example.myapplication"

        private const val PREFS = "setup_prefs"
        private const val KEY_AUTO_SHOWN = "wizard_auto_shown_v1"
        private const val STATE_SKIPPED = "skipped"

        private const val BG = "#262624"
        private const val SURFACE = "#30302E"
        private const val ACCENT = "#4C7CF3"
        private const val TEXT = "#F5F4EE"

        fun intent(context: Context) = Intent(context, SetupWizardActivity::class.java)

        /** 第一次打開 App 時自動跳出一次；之後要從 ⚙ →「首次設定精靈」重新打開。 */
        fun showOnceIfNeeded(activity: Activity) {
            val sp = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (sp.getBoolean(KEY_AUTO_SHOWN, false)) return
            sp.edit().putBoolean(KEY_AUTO_SHOWN, true).apply()
            activity.startActivity(intent(activity))
        }
    }

    private enum class Step(val title: String) {
        CONFLICT("移除會衝突的舊版本"),
        RESTRICTED("允許受限制的設定"),
        ACCESSIBILITY("開啟無障礙服務"),
        BATTERY("允許在背景執行"),
        WIDGET("把小工具加到桌面"),
    }

    /** 使用者按了「略過／我做好了」的步驟（只記在這次精靈裡，重新打開精靈會再檢查一次）。 */
    private val skipped = mutableSetOf<Step>()
    private lateinit var content: LinearLayout

    private val dp by lazy { resources.displayMetrics.density }
    private fun Int.dp() = (this * dp).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getStringArrayList(STATE_SKIPPED)?.forEach { name ->
            Step.entries.firstOrNull { it.name == name }?.let { skipped.add(it) }
        }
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
        outState.putStringArrayList(STATE_SKIPPED, ArrayList(skipped.map { it.name }))
    }

    // ---------- 偵測 ----------

    private fun oldVersionInstalled(): Boolean = try {
        packageManager.getPackageInfo(OLD_PACKAGE, PackageManager.PackageInfoFlags.of(0))
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /** debug 版是用開發金鑰簽的；要改裝 ezsee-release.jks 簽的正式版，系統會因簽名不同拒絕覆蓋。 */
    private fun isDebugBuild(): Boolean =
        (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /** 從 Play 商店安裝的 App 不會被「受限制的設定」鎖住。 */
    private fun installedFromPlay(): Boolean = runCatching {
        packageManager.getInstallSourceInfo(packageName).installingPackageName == "com.android.vending"
    }.getOrDefault(false)

    private fun accessibilityOn(): Boolean {
        val me = ComponentName(this, EdgeGlowAccessibilityService::class.java)
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(':').any { ComponentName.unflattenFromString(it.trim()) == me }
    }

    private fun batteryUnrestricted(): Boolean =
        getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true

    private fun widgetOnHome(): Boolean {
        val m = AppWidgetManager.getInstance(this)
        return m.getAppWidgetIds(ComponentName(this, ClaudeWidget::class.java)).isNotEmpty() ||
            m.getAppWidgetIds(ComponentName(this, GlowWidget::class.java)).isNotEmpty()
    }

    private fun conflictDetected(): Boolean = oldVersionInstalled() || isDebugBuild()

    private fun autoDone(step: Step): Boolean = when (step) {
        Step.CONFLICT -> !conflictDetected()
        Step.RESTRICTED -> installedFromPlay() || accessibilityOn()
        Step.ACCESSIBILITY -> accessibilityOn()
        Step.BATTERY -> batteryUnrestricted()
        Step.WIDGET -> widgetOnHome()
    }

    private fun isDone(step: Step): Boolean = (step in skipped) || autoDone(step)

    // ---------- 畫面 ----------

    private fun buildUi(): View {
        val root = FrameLayout(this).apply {
            setOnClickListener { finish() } // 點卡片外面＝稍後再說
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
            text = "首次設定"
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
        val current = Step.entries.firstOrNull { !isDone(it) }

        // 進度列表
        var n = 0
        Step.entries.forEach { step ->
            // 沒偵測到衝突就不顯示這一步，免得嚇到人
            if (step == Step.CONFLICT && !conflictDetected()) return@forEach
            n++
            val mark = when {
                step == current -> "➜"
                isDone(step) -> "✓"
                else -> "○"
            }
            val note = if (step in skipped && !autoDone(step)) "（已略過）" else ""
            content.addView(TextView(this).apply {
                text = "$mark  $n. ${step.title}$note"
                textSize = 14f
                setTextColor(
                    Color.parseColor(
                        when {
                            step == current -> TEXT
                            isDone(step) -> "#88FFFFFF"
                            else -> "#BBFFFFFF"
                        }
                    )
                )
                setPadding(4.dp(), 5.dp(), 4.dp(), 5.dp())
            })
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pill(SURFACE)
            setPadding(16.dp(), 14.dp(), 16.dp(), 14.dp())
        }
        content.addView(box, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = 10.dp() })

        when (current) {
            null -> renderAllDone(box)
            Step.CONFLICT -> renderConflict(box)
            Step.RESTRICTED -> renderRestricted(box)
            Step.ACCESSIBILITY -> renderAccessibility(box)
            Step.BATTERY -> renderBattery(box)
            Step.WIDGET -> renderWidget(box)
        }

        if (current != null) {
            content.addView(TextView(this).apply {
                text = "稍後再說（之後可在 ⚙ →「首次設定精靈」重新打開）"
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#77FFFFFF"))
                setPadding(4.dp(), 12.dp(), 4.dp(), 4.dp())
                setOnClickListener { finish() }
            })
        }
    }

    private fun renderConflict(box: LinearLayout) {
        box.addView(title(Step.CONFLICT.title))
        if (oldVersionInstalled()) {
            box.addView(body(
                "手機上還裝著改名前的舊版 App（$OLD_PACKAGE）。它有自己的小工具和無障礙服務，" +
                    "名字很像，設定時很容易開錯。建議先把它解除安裝。"
            ))
            box.addView(button("解除安裝舊版", primary = true) { uninstall(OLD_PACKAGE) })
        }
        if (isDebugBuild()) {
            box.addView(body(
                "目前裝的是開發用的 debug 版。正式版是用另一把金鑰（ezsee-release.jks）簽的，" +
                    "系統會因為簽名不同而拒絕直接覆蓋安裝（顯示「套件與現有套件衝突」）。" +
                    "如果你要改裝正式版，必須先解除安裝目前這個版本。\n\n" +
                    "注意：解除安裝會清掉這支 App 裡的對話清單。請先回清單頁按「⤒ 匯出備份」，" +
                    "裝好正式版後再用「⤓ 匯入檔案」匯回來。"
            ))
            box.addView(button("解除安裝目前這個版本", primary = !oldVersionInstalled()) { uninstall(packageName) })
        }
        box.addView(hint("按下去會跳出系統的解除安裝確認框，要你自己按「確定」才會移除。"))
        box.addView(button("不用移除，下一步", primary = false) { skip(Step.CONFLICT) })
    }

    private fun renderRestricted(box: LinearLayout) {
        box.addView(title(Step.RESTRICTED.title))
        box.addView(body(
            "Android 會先鎖住不是從 Play 商店安裝的 App 的「無障礙」等敏感設定，需要你自己解鎖一次：\n\n" +
                "1. 按下面的按鈕，打開 Ezsee 的「應用程式資訊」。\n" +
                "2. 點右上角 ⋮ →「允許受限制的設定」，再用指紋或螢幕鎖確認。\n" +
                "3. 按返回鍵回到這裡。"
        ))
        box.addView(button("打開 Ezsee 的應用程式資訊", primary = true) { openSafely(appDetailsIntent()) })
        box.addView(hint(
            "右上角 ⋮ 裡找不到這個選項？那是因為系統要等你試著開過一次無障礙才會出現。" +
                "先按「下一步」去開無障礙；如果開關是灰色的、或跳出「受限制的設定」，再回到這一步。"
        ))
        box.addView(button("我做好了／先做下一步", primary = false) { skip(Step.RESTRICTED) })
    }

    private fun renderAccessibility(box: LinearLayout) {
        box.addView(title(Step.ACCESSIBILITY.title))
        var text = "打開 Ezsee 的無障礙服務，電池小工具才能在螢幕亮著時每秒更新，插上充電器時也才會出現邊框光效。\n\n" +
            "按下面的按鈕 → 在「已下載的應用程式」找到「Ezsee」→ 打開開關 → 按「允許」。\n\n" +
            "這個服務只看充電狀態、畫光效，不會讀取畫面上的內容。"
        if (ClaudeStore.experimentalSync(this)) {
            text += "\n\n另一個「Gemini 對話同步」是選用的，只有要用 ⟳ 同步 Gemini 清單時才需要打開。"
        }
        box.addView(body(text))
        box.addView(button("打開無障礙設定", primary = true) {
            openSafely(
                Intent(Settings.ACTION_ACCESSIBILITY_DETAILS_SETTINGS).putExtra(
                    Intent.EXTRA_COMPONENT_NAME,
                    ComponentName(this, EdgeGlowAccessibilityService::class.java).flattenToString()
                ),
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            )
        })
        box.addView(hint("開關是灰色的，或跳出「受限制的設定」？代表還沒完成上一步。"))
        box.addView(button("回上一步：允許受限制的設定", primary = false) {
            skipped.remove(Step.RESTRICTED)
            render()
        })
        box.addView(button("略過這一步", primary = false) { skip(Step.ACCESSIBILITY) })
    }

    private fun renderBattery(box: LinearLayout) {
        box.addView(title(Step.BATTERY.title))
        box.addView(body(
            "讓 Android 不要為了省電把 Ezsee 停掉，小工具和光效才不會過一陣子就不動。\n\n" +
                "按下面的按鈕，在跳出的視窗按「允許」。" +
                "（如果跳到的是清單頁：找到 Ezsee → 選「不限制」。）"
        ))
        box.addView(button("允許 Ezsee 在背景執行", primary = true) { requestBatteryExemption() })
        box.addView(hint("這一步是建議，不做也能用，只是有些時候小工具會比較慢才更新。"))
        box.addView(button("略過這一步", primary = false) { skip(Step.BATTERY) })
    }

    private fun renderWidget(box: LinearLayout) {
        box.addView(title(Step.WIDGET.title))
        val m = AppWidgetManager.getInstance(this)
        if (m.isRequestPinAppWidgetSupported) {
            box.addView(body("最後把小工具放到桌面。按下面的按鈕，系統會問你要不要加入，按「新增」就好。"))
            box.addView(button("加入「對話捷徑」小工具", primary = true) { pinWidget(ClaudeWidget::class.java) })
            box.addView(button("加入「電池」小工具", primary = true) { pinWidget(GlowWidget::class.java) })
            box.addView(hint("也可以自己加：在桌面空白處長按 →「小工具」→ 找到 Ezsee。"))
        } else {
            box.addView(body("最後把小工具放到桌面：回到桌面，在空白處長按 →「小工具」→ 找到 Ezsee，按住拖到桌面上。"))
        }
        box.addView(button("略過這一步", primary = false) { skip(Step.WIDGET) })
    }

    private fun renderAllDone(box: LinearLayout) {
        box.addView(title("全部設定好了 🎉"))
        box.addView(body("之後想再檢查一次，可以在清單右上角 ⚙ →「首次設定精靈」重新打開。"))
        box.addView(button("完成", primary = true) { finish() })
    }

    // ---------- 動作 ----------

    private fun skip(step: Step) {
        skipped.add(step)
        render()
    }

    private fun appDetailsIntent() =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))

    /** 叫出系統的解除安裝確認框（使用者要自己按「確定」）。 */
    private fun uninstall(pkg: String) {
        openSafely(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", pkg, null)))
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryExemption() {
        openSafely(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", packageName, null)),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            appDetailsIntent()
        )
    }

    private fun pinWidget(provider: Class<*>) {
        val ok = runCatching {
            AppWidgetManager.getInstance(this).requestPinAppWidget(ComponentName(this, provider), null, null)
        }.getOrDefault(false)
        if (!ok) {
            Toast.makeText(this, "這個桌面不支援自動加入，請在桌面空白處長按 →「小工具」→ 找 Ezsee", Toast.LENGTH_LONG).show()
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
        setPadding(0, 0, 0, 10.dp())
    }

    private fun hint(t: String) = TextView(this).apply {
        text = t
        textSize = 12f
        setLineSpacing(0f, 1.2f)
        setTextColor(Color.parseColor("#88FFFFFF"))
        setPadding(0, 4.dp(), 0, 6.dp())
    }

    private fun button(label: String, primary: Boolean, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(Color.parseColor(if (primary) "#FFFFFF" else TEXT))
        background = if (primary) pill(ACCENT) else pill(BG)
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

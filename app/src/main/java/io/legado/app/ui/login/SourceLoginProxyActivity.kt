package io.legado.app.ui.login

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.help.http.ProxyHeaderPolicy
import io.legado.app.help.login.WebLoginCookieSnapshot
import io.legado.app.help.log.DiagEvent
import io.legado.app.help.webView.SilentSslWebViewClient
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.applySafeInsetPadding
import io.legado.app.utils.setLightStatusBar

/**
 * W2-3.8：网页登录**子进程**宿主（Manifest `android:process=":web_login"`）。
 *
 * 为什么必须独立进程：`WebView.setDataDirectorySuffix` 是进程级一次性设置（tasks 3.7 复核），
 * 只有独立进程才能拥有**独立的 Cookie / localStorage / IndexedDB**，从而做到
 * 「任务 A 与任务 B 同一站点登录互不覆盖」。子进程由 [io.legado.app.App] 短路初始化
 * （不做 DB/通知/网络/CrashHandler 预热），首帧更快、也不会产生跨进程副作用。
 *
 * 本 Activity 承担三件事：
 * 1. 承载登录页（3.8.1：进程与窗口）；
 * 2. 退出时把本进程 Cookie 导出为快照，经 `setResult` 交回主进程（3.8.2）；
 * 3. 失败时**明确区分**「用户取消」与「能力不足/无 Cookie」，让主进程决定是否回退（3.8.3）。
 *
 * 安全边界（3.8.4）：**不注入任何原生 JS 桥**（不调用 `addJavascriptInterface`）、
 * 只放行 http/https 站内导航、请求头经 [ProxyHeaderPolicy.stripProxy] 二次剥离。
 *
 * 主题一致性（K1）：背景取 `android:colorBackground` 主题属性（跟随当前主题），**不写死色值**。
 */
class SourceLoginProxyActivity : AppCompatActivity() {

    companion object {
        /** 登录页地址（由主进程传入，必须是已解析的绝对 URL）。 */
        const val EXTRA_LOGIN_URL = "loginUrl"

        /** 登录源标识（书源 key）；主进程回写前校验，防止串源。 */
        const val EXTRA_SOURCE_KEY = "sourceKey"

        /** 登录请求头（主进程已剥离 proxy；子进程再剥一次作纵深防御）。 */
        const val EXTRA_HEADERS = "headers"

        /** 用户主动取消（主进程**不得**回退，否则会莫名弹出内置登录）。 */
        const val EXTRA_ABORTED = "aborted"

        /** 失败原因（主进程据此决定回退并把提示语给用户看）。 */
        const val EXTRA_FAILURE_REASON = "failureReason"

        /** Cookie 快照回传键（`v1|domain|name=value;...`）。 */
        const val RESULT_COOKIE_SNAPSHOT = "cookieSnapshot"

        /** 失败原因：系统版本低于 API 28，无法使用独立 WebView profile。 */
        const val REASON_LOW_API = "low_api"

        /** 失败原因：用户点了完成，但页面没有任何 Cookie。 */
        const val REASON_NO_COOKIE = "no_cookie"

        /** 构造启动 Intent（唯一入口，调用方不得手拼 extra 键名）。 */
        fun intent(
            context: Context,
            loginUrl: String,
            sourceKey: String,
            headers: Map<String, String>
        ): Intent = Intent(context, SourceLoginProxyActivity::class.java).apply {
            putExtra(EXTRA_LOGIN_URL, loginUrl)
            putExtra(EXTRA_SOURCE_KEY, sourceKey)
            // 跨进程边界再做一次剥离（纵深防御）：即使调用方漏了，子进程也不会拿到 proxy* 头
            putExtra(EXTRA_HEADERS, HashMap(ProxyHeaderPolicy.stripProxy(headers)))
        }
    }

    private var webView: WebView? = null

    /** 当前页面地址（Cookie 按 URL 查询，跳转后必须以最新地址为准）。 */
    private var currentUrl: String? = null

    private val sourceKey: String by lazy { intent.getStringExtra(EXTRA_SOURCE_KEY).orEmpty() }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // W2-3.8.1 平台约束：`WebView.setDataDirectorySuffix` 仅 API 28+ 可用；低版本子进程若创建
        // WebView 会与主进程共用 profile 并**杀主进程** ⇒ 直接结束，由调用方回退主进程登录（3.8.3）。
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.P) {
            finishWithFailure(REASON_LOW_API)
            return
        }
        val loginUrl = intent.getStringExtra(EXTRA_LOGIN_URL).orEmpty()
        currentUrl = loginUrl

        // 返回键等系统返回一律视为「用户放弃」：绝不能按崩溃处理，否则会回退成第二个登录页
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finishAborted()
            }
        })

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(themeBackgroundColor())
            // 子进程无 Compose 宿主（实测 Compose 首帧崩溃，见 AOAdapt）：顶栏用 View 复刻
            // GlassTopAppBar 规格并登记例外。状态栏/刘海、底部导航栏、横屏左右均由 root 消费。
            applySafeInsetPadding(top = true, bottom = true, horizontal = true)
        }
        root.addView(
            buildTopBar(),
            ViewGroup.LayoutParams.MATCH_PARENT,
            64.dpPx()
        )
        // 顶栏下沿 1px 分隔线（主题前景 10%，随日夜变化；不用 UiCorner：appCtx 未初始化会崩）
        root.addView(
            View(this).apply {
                setBackgroundColor(
                    androidx.core.graphics.ColorUtils.setAlphaComponent(
                        ColorUtils.contrastOnColor(themeBackgroundColor()), 0x1A
                    )
                )
            },
            ViewGroup.LayoutParams.MATCH_PARENT,
            1
        )

        // 3.8.4 窗口期提示：说明本窗口独立运行、Cookie 会交回主进程，避免用户误以为卡住。
        // 取主题次要文字色（View 侧取色单源），字号/行距适配两行。
        root.addView(
            TextView(this).apply {
                text = getString(R.string.web_login_window_hint)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                // 次要文字色：主题主文字色 62% 不透明度（View 侧 token 口径，避免 ui 层直读 ThemeStore）
                setTextColor(
                    androidx.core.graphics.ColorUtils.setAlphaComponent(
                        themeTextColor(
                            android.R.attr.textColorPrimary,
                            ColorUtils.contrastOnColor(themeBackgroundColor())
                        ),
                        (0.62f * 255).toInt()
                    )
                )
                setLineSpacing(0f, 1.25f)
                setPadding(16.dpPx(), 8.dpPx(), 16.dpPx(), 8.dpPx())
            },
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )

        val view = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            // 3.8.4：显式不注入原生桥（登录页只需页面内 JS，不需要 Java 对象）
            webViewClient = LoginWebViewClient()
        }
        webView = view
        root.addView(
            view,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        // 登录页含输入框：键盘弹出时收缩内容区，避免输入框被 IME 遮挡
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        setContentView(root)
        // 状态栏图标明暗：按页面背景亮度（与全站 setStatusBarColorAuto 同口径，不写死主题判断）
        setLightStatusBar(ColorUtils.isColorLight(themeBackgroundColor()))

        val headers = headersOf()
        if (headers[AppConst.UA_NAME] != null) {
            view.settings.userAgentString = headers[AppConst.UA_NAME]
        }
        if (loginUrl.isNotBlank()) {
            view.loadUrl(loginUrl, headers)
        }
    }

    /** 主题背景色（`android:colorBackground`）；解析失败退回 0（透明），不硬编码颜色。 */
    private fun themeBackgroundColor(): Int {
        val value = TypedValue()
        return if (theme.resolveAttribute(android.R.attr.colorBackground, value, true)) value.data else 0
    }

    /** 密度换算（命名避开 Compose `Int.dp` 扩展，防止成员扩展遮蔽导致类型错误）。 */
    private fun Int.dpPx(): Int = (this * resources.displayMetrics.density).toInt()

    /**
     * 顶栏：View 复刻 `GlassTopAppBar` 规格（子进程无 Compose 宿主，migration-registry 登记例外）。
     *
     * 结构：左标题 + 右「取消」「确定」；高度 64dp；下沿 1px 分隔线由调用方追加。
     * 取色/圆角/字体全部走主题单源（K1 S1–S3），点击语义与原实现一致。
     */
    private fun buildTopBar(): View {
        val bg = themeBackgroundColor()
        val textColor = themeTextColor(
            android.R.attr.textColorPrimary,
            ColorUtils.contrastOnColor(bg)
        )
        val accent = themeTextColor(android.R.attr.colorAccent, textColor)
        val onAccent = ColorUtils.contrastOnColor(accent)
        // 圆角读尺寸资源（不用 UiCorner：其 AppConfig 依赖 appCtx，子进程未初始化会崩）
        val radius = resources.getDimensionPixelSize(R.dimen.ui_action_radius).toFloat()

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8.dpPx(), 0, 8.dpPx(), 0)
        }
        // 标题：主文字色 + 主题标题字体，单行省略
        bar.addView(
            TextView(this).apply {
                text = getString(R.string.web_login_title)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(textColor)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(12.dpPx(), 0, 12.dpPx(), 0)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        // 取消：透明底 + 按压态（主题前景 8%），文字主色
        bar.addView(
            TextView(this).apply {
                text = getString(android.R.string.cancel)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT
                setTextColor(textColor)
                gravity = Gravity.CENTER
                setPadding(12.dpPx(), 6.dpPx(), 12.dpPx(), 6.dpPx())
                isClickable = true
                isFocusable = true
                background = capsuleSelector(
                    0,
                    androidx.core.graphics.ColorUtils.setAlphaComponent(textColor, 0x1F),
                    radius
                )
                setOnClickListener { finishAborted() }
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        // 确定：accent 胶囊 + onAccent 文字（与内置登录页「完成」按钮同款）
        bar.addView(
            TextView(this).apply {
                text = getString(android.R.string.ok)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT
                setTextColor(onAccent)
                gravity = Gravity.CENTER
                minWidth = 88.dpPx()
                setPadding(14.dpPx(), 6.dpPx(), 14.dpPx(), 6.dpPx())
                isClickable = true
                isFocusable = true
                background = capsuleSelector(
                    accent,
                    ColorUtils.blendColors(accent, onAccent, 0.08f),
                    radius
                )
                setOnClickListener { finishWithSnapshot(collectCookieSnapshot()) }
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = 6.dpPx()
                marginEnd = 4.dpPx()
            }
        )
        return bar
    }

    /**
     * 从 Activity 主题属性取色。
     *
     * 子进程禁用 `ThemeStore` / `AppConfig`：二者静态初始化依赖 `appCtx`，
     * 在 `:web_login` 未初始化会抛 `ExceptionInInitializerError`（2026-12-07 真机实证）。
     */
    private fun themeTextColor(attr: Int, fallback: Int): Int {
        val value = TypedValue()
        if (!theme.resolveAttribute(attr, value, true)) return fallback
        if (value.resourceId != 0) {
            return androidx.appcompat.content.res.AppCompatResources
                .getColorStateList(this, value.resourceId)?.defaultColor ?: fallback
        }
        return value.data
    }

    /** 胶囊按钮按压态（GradientDrawable 圆角，不依赖 UiCorner/AppConfig）。 */
    private fun capsuleSelector(
        defaultColor: Int,
        pressedColor: Int,
        radius: Float
    ): StateListDrawable {
        fun fill(color: Int): GradientDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(color)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), fill(pressedColor))
            addState(intArrayOf(), fill(defaultColor))
        }
    }

    @Suppress("UNCHECKED_CAST", "DEPRECATION")
    private fun headersOf(): Map<String, String> {
        val raw = intent.getSerializableExtra(EXTRA_HEADERS) as? HashMap<String, String>
            ?: return emptyMap()
        return ProxyHeaderPolicy.stripProxy(raw)
    }

    /**
     * 3.8.2：导出本进程 Cookie 快照。
     *
     * 只取 `CookieManager.getCookie(url)`（天然只含 `name=value`，不含 Path/Expires），
     * 编码交给 [WebLoginCookieSnapshot]（限额 8KB、超限整条丢弃并上报）。
     */
    private fun collectCookieSnapshot(): String? {
        val url = currentUrl ?: return null
        val cookieManager = CookieManager.getInstance()
        // 先落盘再读：避免刚写入的会话 Cookie 还没进 profile 就读不到
        runCatching { cookieManager.flush() }
        val raw = runCatching { cookieManager.getCookie(url) }.getOrNull()
        val result = WebLoginCookieSnapshot.encode(sourceKey, raw) ?: return null
        if (result.truncated) {
            AppLog.putWarn(
                "网页登录 Cookie 超限截断：kept=${result.kept} total=${result.total} " +
                    "limit=${WebLoginCookieSnapshot.MAX_BYTES}B src#${DiagEvent.hash8(sourceKey)}"
            )
        }
        return result.snapshot
    }

    private fun finishWithSnapshot(snapshot: String?) {
        if (snapshot.isNullOrBlank()) {
            // 有「完成」动作但无 Cookie：按能力失败处理，交主进程回退（不是用户取消）
            finishWithFailure(REASON_NO_COOKIE)
            return
        }
        setResult(RESULT_OK, Intent().putExtra(RESULT_COOKIE_SNAPSHOT, snapshot))
        clearWebProfile()
        finish()
    }

    private fun finishWithFailure(reason: String) {
        setResult(
            RESULT_CANCELED,
            Intent()
                .putExtra(EXTRA_ABORTED, false)
                .putExtra(EXTRA_FAILURE_REASON, reason)
        )
        clearWebProfile()
        finish()
    }

    private fun finishAborted() {
        setResult(RESULT_CANCELED, Intent().putExtra(EXTRA_ABORTED, true))
        clearWebProfile()
        finish()
    }

    /**
     * 3.7/3.8.4：窗口结束即清理本子进程 profile（Cookie + localStorage/IndexedDB）。
     *
     * 为什么必须清：同一子进程的 profile 会被**后续窗口复用**。若不清，任务 A 在站点 S 的
     * 登录态会被任务 B 的下一个窗口读到（页面直接以 A 的身份打开，快照也就串到了 B 的槽位）。
     * 清理后每次窗口都是干净会话，登录态的唯一权威是主进程按「源/任务 key」分开的 CookieStore 槽位。
     *
     * 失败不影响结果：清理是尽力而为（下一窗口最坏退化为旧行为）。
     */
    private fun clearWebProfile() {
        // API<28 时子进程没有独立数据目录、也从未创建 WebView ⇒ 一律不得触碰 CookieManager
        // （否则会去初始化与主进程共用的 profile，正是 3.8.1 真机验证过的杀主进程路径）
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.P) return
        runCatching {
            val cookieManager = CookieManager.getInstance()
            cookieManager.removeAllCookies(null)
            cookieManager.flush()
            WebStorage.getInstance().deleteAllData()
        }
    }

    /**
     * 站内导航（3.8.4）：仅 http/https 在窗口内继续；其它协议一律拦截，不外跳其它应用。
     *
     * 证书错误沿用项目唯一策略 [SilentSslWebViewClient]（静默放行），与主进程登录页一致。
     */
    private inner class LoginWebViewClient : SilentSslWebViewClient() {

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            url?.let { currentUrl = it }
            super.onPageStarted(view, url, favicon)
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            url?.let { currentUrl = it }
            super.onPageFinished(view, url)
        }

        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest
        ): Boolean = !isInWindowScheme(request.url?.scheme)

        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION", "KotlinRedundantDiagnosticSuppress")
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
            !isInWindowScheme(runCatching { android.net.Uri.parse(url).scheme }.getOrNull())
    }

    private fun isInWindowScheme(scheme: String?): Boolean =
        scheme.equals("http", ignoreCase = true) || scheme.equals("https", ignoreCase = true)

    override fun onDestroy() {
        val view = webView
        webView = null
        if (view != null) {
            runCatching {
                view.stopLoading()
                view.destroy()
            }
        }
        super.onDestroy()
    }
}

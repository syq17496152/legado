package io.legado.app.ui.login

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import io.legado.app.R
import io.legado.app.base.VMBaseActivity
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.BaseSource
import io.legado.app.databinding.ActivitySourceLoginBinding
import io.legado.app.help.config.AppConfig
import io.legado.app.help.http.CookieStore
import io.legado.app.help.http.ProxyHeaderPolicy
import io.legado.app.help.login.LoginHeaderScopePolicy
import io.legado.app.help.login.WebLoginCookieSnapshot
import io.legado.app.help.login.WebLoginWindowLock
import io.legado.app.help.log.DiagEvent
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding

/**
 * 书源 / 订阅源 / 自动任务的登录入口（全部 58 处调用点仍指向本 Activity）。
 *
 * W2-3.8 后本 Activity 只做**调度**，不再自己承载网页：
 * - `loginUi` 非空 ⇒ 仍走 [SourceLoginDialog]（自定义表单，无需 WebView）；
 * - 否则在 API 28+ 拉起独立进程窗口 [SourceLoginProxyActivity]（3.8.1/3.8.2）；
 * - 低版本 / 子进程异常 / 快照非法 ⇒ 回退内置 [WebViewLoginFragment]（3.8.3）；
 * - 同一时间只允许一个独立窗口，由 [WebLoginWindowLock] 裁定（3.8.4）。
 */
class SourceLoginActivity : VMBaseActivity<ActivitySourceLoginBinding, SourceLoginViewModel>() {

    companion object {
        /** 独立窗口交接超时（3.8.3）：超时只解锁并记录，用户已有的登录页不被强行打断。 */
        const val PROXY_TIMEOUT_MS = 180_000L

        private const val FRAGMENT_TAG_IN_PROCESS = "webViewLogin"
    }

    override val binding by viewBinding(ActivitySourceLoginBinding::inflate)
    override val viewModel by viewModels<SourceLoginViewModel>()

    private var source: BaseSource? = null

    /** 主进程已解析的登录页绝对地址（回写 WebView 域层时复用）。 */
    private var absoluteLoginUrl: String? = null

    /** 回退只做一次：超时与迟到结果可能都会尝试回退。 */
    private var fallbackShown = false

    private val timeoutHandler = Handler(Looper.getMainLooper())
    private val timeoutRunnable = Runnable { onProxyTimeout() }

    private val proxyLoginLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result -> onProxyResult(result) }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        viewModel.initData(intent, success = { source ->
            this.source = source
            openLogin(source)
        }, error = {
            finish()
        })
    }

    private fun openLogin(source: BaseSource) {
        if (!source.loginUi.isNullOrEmpty()) {
            showDialogFragment<SourceLoginDialog>()
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            // 低版本无法给子进程独立 WebView profile（见 App 的 setDataDirectorySuffix 约束）
            toastOnUi(getString(R.string.web_login_low_api))
            showInProcessLogin()
            return
        }
        if (!WebLoginWindowLock.acquire()) {
            toastOnUi(getString(R.string.web_login_window_busy))
            finish()
            return
        }
        val loginUrl = source.loginUrl
        if (loginUrl.isNullOrBlank()) {
            // 无登录页：与改造前一致（窗口内空白），不占用独立窗口
            WebLoginWindowLock.release()
            showInProcessLogin()
            return
        }
        val absoluteUrl = NetworkUtils.getAbsoluteURL(source.getKey(), loginUrl)
        absoluteLoginUrl = absoluteUrl
        val headers = ProxyHeaderPolicy.stripProxy(
            LoginHeaderScopePolicy.sanitizeHeaders(
                viewModel.headerMap,
                AppConfig.loginHeaderScopeStrict,
                source.getKey(),
                absoluteUrl
            )
        )
        proxyLoginLauncher.launch(
            SourceLoginProxyActivity.intent(this, absoluteUrl, source.getKey(), headers)
        )
        timeoutHandler.postDelayed(timeoutRunnable, PROXY_TIMEOUT_MS)
    }

    private fun onProxyResult(result: ActivityResult) {
        timeoutHandler.removeCallbacks(timeoutRunnable)
        WebLoginWindowLock.release()
        val data = result.data
        if (result.resultCode != Activity.RESULT_OK) {
            // 用户主动取消：直接收尾，不能回退（否则会莫名其妙弹第二次登录）
            if (data?.getBooleanExtra(SourceLoginProxyActivity.EXTRA_ABORTED, false) == true) {
                finish()
                return
            }
            fallback(
                data?.getStringExtra(SourceLoginProxyActivity.EXTRA_FAILURE_REASON)
                    ?: "child_gone"
            )
            return
        }
        val decoded = WebLoginCookieSnapshot.decode(
            data?.getStringExtra(SourceLoginProxyActivity.RESULT_COOKIE_SNAPSHOT)
        )
        val current = source
        if (decoded == null || current == null) {
            fallback("snapshot_invalid")
            return
        }
        if (decoded.domain != current.getKey()) {
            // 快照 domain 与当前源不符 ⇒ 拒绝写入（跨源串 Cookie 是最危险的错写）
            fallback("snapshot_domain_mismatch")
            return
        }
        // 源可读存储层（OkHttp CookieJar）+ 主进程 WebView 域层，两层都写，与内置登录行为对齐
        CookieStore.setCookie(current.getKey(), decoded.cookie)
        absoluteLoginUrl?.let { CookieStore.setWebCookie(it, decoded.cookie) }
        setResult(RESULT_OK)
        finish()
    }

    /** 3.8.3：任何「拿不到可信快照」的路径都回退内置登录（已有 Cookie 不被空值覆盖）。 */
    private fun fallback(reason: String) {
        if (fallbackShown) return
        fallbackShown = true
        AppLog.putWarn(
            "网页登录独立窗口不可用，回退内置登录：reason=$reason " +
                "src#${DiagEvent.hash8(source?.getKey().orEmpty())}"
        )
        val messageRes = when (reason) {
            SourceLoginProxyActivity.REASON_LOW_API -> R.string.web_login_low_api
            SourceLoginProxyActivity.REASON_NO_COOKIE -> R.string.web_login_no_cookie
            else -> R.string.web_login_child_abnormal
        }
        toastOnUi(getString(messageRes))
        showInProcessLogin()
    }

    /** 3.8.3：超时只解锁并记录；用户若稍后完成，仍按结果回写快照。 */
    private fun onProxyTimeout() {
        if (!WebLoginWindowLock.isHeld()) return
        WebLoginWindowLock.release()
        AppLog.putWarn(
            "网页登录独立窗口 ${PROXY_TIMEOUT_MS / 1000}s 未返回，已解除窗口锁（等待迟到结果）" +
                " src#${DiagEvent.hash8(source?.getKey().orEmpty())}"
        )
    }

    private fun showInProcessLogin() {
        if (supportFragmentManager.findFragmentByTag(FRAGMENT_TAG_IN_PROCESS) != null) return
        supportFragmentManager.beginTransaction()
            .replace(R.id.fl_fragment, WebViewLoginFragment(), FRAGMENT_TAG_IN_PROCESS)
            .commit()
    }

    override fun onDestroy() {
        timeoutHandler.removeCallbacks(timeoutRunnable)
        // 页面销毁时兜底解锁，避免一次异常退出导致后续登录永远被「已有窗口」拒绝
        WebLoginWindowLock.release()
        super.onDestroy()
    }
}

package io.legado.app.ui.welcome

import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.postDelayed
import androidx.lifecycle.lifecycleScope
import io.legado.app.base.BaseActivity
import io.legado.app.constant.PreferKey
import io.legado.app.constant.Theme
import io.legado.app.data.appDb
import androidx.viewbinding.ViewBinding
import io.legado.app.base.attachComposeContent
import io.legado.app.base.composeShell
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ThemeConfig
import io.legado.app.help.perf.StartupTrace
import io.legado.app.lib.theme.backgroundColor
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.main.MainActivity
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.utils.BitmapUtils
import io.legado.app.utils.fullScreen
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.getPrefString
import io.legado.app.utils.setStatusBarColorAuto
import io.legado.app.utils.startActivity
import io.legado.app.utils.windowSize
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 欢迎/启动页（S6 弹窗/展示页，L-C17）
 * Compose 化：S6 展示族壳层 WelcomeScreen，欢迎图背景/导航（startMainActivity+defaultToRead）/
 * FLAG_ACTIVITY_BROUGHT_TO_FRONT 防重复/文字图标显隐（日/夜）逻辑保留 Activity
 */
open class WelcomeActivity : BaseActivity<ViewBinding>() {

    override val binding: ViewBinding by lazy { composeShell(this) }

    // Compose 桥接状态：文字/图标显隐（日/夜两套）
    private var showTitle by mutableStateOf(true)
    private var showSubtitle by mutableStateOf(true)
    private var showIcon by mutableStateOf(true)
    private var showSlogan by mutableStateOf(true)

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        StartupTrace.mark("welcome.created")
        if (intent.flags and Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT != 0) {
            // 避免从桌面启动程序后，会重新实例化入口类的activity
            finish()
            return
        }
        // 与欢迎页配置页默认值（0）保持一致：未设置时直接进主页，避免“配置页显示 0 但仍闪欢迎页”。
        val welcomeShowTime = welcomeDelayMillis(getPrefInt(PreferKey.welcomeShowTime, 0))
        if (welcomeShowTime == 0) {
            // R20.2①：停留 0ms ⇒ 不挂 Compose 欢迎 UI（避免首帧组合成本），直接启动主界面
            startMainActivity()
            return
        }
        initComposeHost()
        binding.root.postDelayed(welcomeShowTime.toLong()) { startMainActivity() }
    }

    private fun initComposeHost() {
        binding.root.attachComposeContent {
            StartupTrace.mark("welcome.compose")
            LegadoTheme {
                WelcomeScreen(
                    showTitle = showTitle,
                    showSubtitle = showSubtitle,
                    showIcon = showIcon,
                    showSlogan = showSlogan
                )
            }
        }
    }

    override fun setupSystemBar() {
        fullScreen()
        setStatusBarColorAuto(backgroundColor, true, fullScreen)
        upNavigationBarColor()
    }

    override fun upBackgroundImage() {
        // R20.2①：直达快路下欢迎页不展示任何内容 ⇒ 跳过背景图解码（避免与主界面重复解码/绘制）
        if (welcomeFastPath(
                getPrefInt(PreferKey.welcomeShowTime, 0),
                getPrefBoolean(PreferKey.customWelcome)
            )
        ) {
            return
        }
        if (getPrefBoolean(PreferKey.customWelcome)) {
            kotlin.runCatching {
                when (ThemeConfig.getTheme()) {
                    Theme.Dark -> {
                        getPrefString(PreferKey.welcomeImageDark)?.let { path ->
                            decodeWelcomeImage(path)
                        }
                        showTitle = AppConfig.welcomeShowTextDark
                        showSubtitle = AppConfig.welcomeShowTextDark
                        showIcon = AppConfig.welcomeShowIconDark
                        showSlogan = AppConfig.welcomeShowTextDark
                        return
                    }
                    else -> {
                        getPrefString(PreferKey.welcomeImage)?.let { path ->
                            decodeWelcomeImage(path)
                        }
                        showTitle = AppConfig.welcomeShowText
                        showSubtitle = AppConfig.welcomeShowText
                        showIcon = AppConfig.welcomeShowIcon
                        showSlogan = AppConfig.welcomeShowText
                        return
                    }
                }
            }
        }
        super.upBackgroundImage()
    }

    private fun decodeWelcomeImage(path: String) {
        if (path.endsWith(".9.png")) {
            BitmapUtils.decodeNinePatchDrawable(path)?.let {
                window.decorView.background = it
            }
        } else {
            val size = windowManager.windowSize
            BitmapUtils.decodeBitmap(path, size.widthPixels, size.heightPixels)?.let {
                window.decorView.background = it.toDrawable(resources)
            }
        }
    }

    private fun startMainActivity() {
        StartupTrace.mark("welcome.startMain")
        startActivity<MainActivity>()
        lifecycleScope.launch(IO) {
            val lastReadBook = appDb.bookDao.lastReadBook
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                if (getPrefBoolean(PreferKey.defaultToRead) && lastReadBook != null) {
                    startActivity<ReadBookActivity>()
                }
            }
        }
        finish()
    }

}

/** 欢迎页停留毫秒：0 = 直接进主页；钳位 0..800（与欢迎页配置页滑条范围一致）。 */
internal fun welcomeDelayMillis(stored: Int): Int = stored.coerceIn(0, 800)

/**
 * R20.2① 欢迎页直达快路判定：停留 0ms 且未启用自定义欢迎页时，欢迎页不铺 Compose 欢迎内容、
 * 不解码背景图（窗口底色沿用 AppTheme.Welcome + 主题兜底色），直接启动主界面。
 * 自定义欢迎页（customWelcome=true）即使停留 0ms 也保留原路径，避免吞掉用户配置的展示行为。
 */
internal fun welcomeFastPath(storedShowTime: Int, customWelcome: Boolean): Boolean =
    welcomeDelayMillis(storedShowTime) == 0 && !customWelcome

class Launcher1 : WelcomeActivity()
class Launcher2 : WelcomeActivity()
class Launcher3 : WelcomeActivity()
class Launcher4 : WelcomeActivity()
class Launcher5 : WelcomeActivity()
class Launcher6 : WelcomeActivity()
class Launcher7 : WelcomeActivity()

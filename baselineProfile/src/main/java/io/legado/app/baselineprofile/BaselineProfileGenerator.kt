package io.legado.app.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 生成 baseline profile（降级路径：com.android.test + BaselineProfileRule）。
 *
 * 包名取 `io.legado.miss.app`（以 build-legado.bat 实际产出为准，实施时复核一次）。
 * 运行后产出的 baseline-prof.txt 需**手动**复制到 `app/src/main/`（impl-eng-03 §3 降级路径）。
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(packageName = PACKAGE_NAME) {
        pressHome()
        startActivityAndWait()
        // 选择器以真实资源 id 为准；找不到时降级为固定等待，避免生成中断。
        device.wait(Until.hasObject(By.pkg(PACKAGE_NAME)), 5_000)
    }

    companion object {
        const val PACKAGE_NAME = "io.legado.miss.app"
    }
}

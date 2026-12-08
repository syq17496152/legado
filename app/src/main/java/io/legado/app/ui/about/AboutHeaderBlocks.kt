package io.legado.app.ui.about

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.widget.compose.rememberAppSettingPalette

/**
 * 关于页「定位句 + 四条承诺」（AD-01 / 1.2）。
 *
 * 原实现位于 `AboutFragment` 的 footer（可滚动内容内）；本次按需求上移到关于页头部与列表之间，
 * 改为由 `AboutActivity` 的 Compose 列直接渲染（`SettingPageSpec` 无 header 槽，见 design F2）。
 *
 * 文案纪律（tasks §10）：只陈述已交付能力、禁夸张词、平实可核对。
 * 取色复用 `rememberAppSettingPalette()`（与 `AboutBuildFooter` 同源）⇒ 零新增 token、零硬编码色。
 */
@Composable
internal fun AboutPositioningBlock() {
    val palette = rememberAppSettingPalette()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = stringResource(R.string.about_positioning),
            color = palette.primaryText,
            fontSize = MaterialTheme.typography.bodyMedium.fontSize,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        // 四条承诺：零账号 / 跨内容 / 你的图书馆 / 无广告 —— 逐条对应已交付能力
        listOf(
            R.string.about_promise_no_account,
            R.string.about_promise_cross_content,
            R.string.about_promise_your_library,
            R.string.about_promise_no_ads,
        ).forEach { res ->
            Text(
                text = "· " + stringResource(res),
                color = palette.secondaryText,
                fontSize = MaterialTheme.typography.bodySmall.fontSize,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

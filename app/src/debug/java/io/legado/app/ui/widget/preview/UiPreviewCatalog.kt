package io.legado.app.ui.widget.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.ui.widget.components.AppMotion
import io.legado.app.ui.widget.components.AppShapes

/**
 * C1b · Compose `@Preview` **规格目录**（12 个样本 × 8 态 = 96 个预览变体）。
 *
 * 为什么放在 `src/debug`：`@Preview` 只服务设计/开发期，放 debug 源集可保证**发布包零体积**，
 * 同时 debug 单测（`testAppDebugUnitTest`）仍能直接渲染本目录出图（Roborazzi）。
 *
 * 与既有 `roborazzi-specimen` 的关系：那份是「一个页面」的整页样板；本目录是**逐元素**规格样本，
 * 用来发现「换语种/放大字号/横屏/夜间」时单个元素（行、卡、胶囊、空态、图标块…）的塌陷与裁切。
 *
 * 8 态口径见 [UiEightStates]：日/夜 × 字号 1.0/1.3 × 中文/英文 × 竖/横——覆盖最易碎的四类变量。
 */

/**
 * 8 态多预览注解（multipreview）：`@Preview` 的可复用组合。
 *
 * 状态矩阵：①日中 1.0 ②夜中 1.0 ③日中 1.3 ④夜中 1.3 ⑤日英 ⑥夜英 ⑦日横屏 ⑧夜横屏。
 * 选这 8 个的理由：换语种会拉长文案、放大字号会顶高行、横屏会压缩高度、夜间会换面 token——
 * 四类变量两两组合即 8 态，恰好覆盖「裁切/塌陷/对比度」三类历史问题。
 */
@Preview(name = "日·中·1.0×", showBackground = true, backgroundColor = 0xFFF6F4FA)
@Preview(
    name = "夜·中·1.0×", showBackground = true, backgroundColor = 0xFF201A2E,
    uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES
)
@Preview(name = "日·中·1.3×", showBackground = true, backgroundColor = 0xFFF6F4FA, fontScale = 1.3f)
@Preview(
    name = "夜·中·1.3×", showBackground = true, backgroundColor = 0xFF201A2E, fontScale = 1.3f,
    uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES
)
@Preview(name = "日·英", showBackground = true, backgroundColor = 0xFFF6F4FA, locale = "en")
@Preview(
    name = "夜·英", showBackground = true, backgroundColor = 0xFF201A2E, locale = "en",
    uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES
)
@Preview(name = "日·横屏", showBackground = true, backgroundColor = 0xFFF6F4FA, widthDp = 800, heightDp = 360)
@Preview(
    name = "夜·横屏", showBackground = true, backgroundColor = 0xFF201A2E, widthDp = 800, heightDp = 360,
    uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES
)
annotation class UiEightStates

// ---- 样本 1/12：设置行（标题 + 副标题 + 右侧开关位） ----
@UiEightStates
@Composable
fun PreviewSettingRow() = SpecSurface {
    SpecCard {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("减弱视觉效果", fontSize = 16.sp, color = SpecText())
                Text("关闭模糊、缩放与转场（无障碍 / 低端机）", fontSize = 13.sp, color = SpecSubText())
            }
            Box(Modifier.size(44.dp, 24.dp).background(Color(0xFF3B82F6), AppShapes.Capsule))
        }
    }
}

// ---- 样本 2/12：分组标题 + 卡片（页面主节奏） ----
@UiEightStates
@Composable
fun PreviewSectionCard() = SpecSurface {
    Column {
        Text("外观", fontSize = 13.sp, color = SpecSubText(), modifier = Modifier.padding(16.dp, 12.dp))
        SpecCard {
            Column(Modifier.padding(16.dp)) {
                Text("装扮中心", fontSize = 16.sp, color = SpecText())
                Text("主题、顶栏、导航、封面与阅读外观，一处搞定", fontSize = 13.sp, color = SpecSubText())
            }
        }
    }
}

// ---- 样本 3/12：胶囊按钮行（主/次/危险三态） ----
@UiEightStates
@Composable
fun PreviewButtonRow() = SpecSurface {
    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SpecPill("保存", Color(0xFF3B82F6), Color.White)
        SpecPill("取消", Color(0xFFE7E3EF), SpecText())
        SpecPill("删除", Color(0xFFD1435B), Color.White)
    }
}

// ---- 样本 4/12：空态（图标块 + 标题 + 说明） ----
@UiEightStates
@Composable
fun PreviewEmptyState() = SpecSurface {
    Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(56.dp).background(Color(0x1A3B82F6), RoundedCornerShape(AppShapes.PANEL_RADIUS_DP.dp)))
        Text("这里还没有内容", fontSize = 16.sp, color = SpecText(), modifier = Modifier.padding(top = 12.dp))
        Text("导入书源或添加一本书后会显示在这里", fontSize = 13.sp, color = SpecSubText())
    }
}

// ---- 样本 5/12：搜索框（胶囊 + 前缀图标位） ----
@UiEightStates
@Composable
fun PreviewSearchBar() = SpecSurface {
    Row(
        Modifier.fillMaxWidth().padding(12.dp).height(40.dp)
            .background(Color(0xFFEDE9F4), AppShapes.Capsule).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(16.dp).background(SpecSubText(), RoundedCornerShape(AppShapes.TINY_RADIUS_DP.dp)))
        Text("搜索设置", fontSize = 14.sp, color = SpecSubText(), modifier = Modifier.padding(start = 8.dp))
    }
}

// ---- 样本 6/12：列表行（图标块 + 单行标题） ----
@UiEightStates
@Composable
fun PreviewListRow() = SpecSurface {
    SpecCard {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).background(Color(0x1A3B82F6), RoundedCornerShape(AppShapes.PANEL_RADIUS_DP.dp)))
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text("书源管理", fontSize = 16.sp, color = SpecText())
                Text("新建、导入、编辑或管理书源", fontSize = 13.sp, color = SpecSubText())
            }
        }
    }
}

// ---- 样本 7/12：顶栏（展开态） ----
@UiEightStates
@Composable
fun PreviewTopBarExpanded() = SpecSurface {
    Column(Modifier.fillMaxWidth().background(Color(0xCCFFFFFF))) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("应用主题", fontSize = 20.sp, color = SpecText(), modifier = Modifier.weight(1f))
            Text("＋", fontSize = 20.sp, color = SpecText())
        }
    }
}

// ---- 样本 8/12：顶栏（收起态，标题 18sp） ----
@UiEightStates
@Composable
fun PreviewTopBarCollapsed() = SpecSurface {
    Column(Modifier.fillMaxWidth().background(Color(0xCCFFFFFF))) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("应用主题", fontSize = 18.sp, color = SpecText(), modifier = Modifier.weight(1f))
            Text("＋", fontSize = 20.sp, color = SpecText())
        }
    }
}

// ---- 样本 9/12：底部胶囊导航（选中/未选中） ----
@UiEightStates
@Composable
fun PreviewBottomNav() = SpecSurface {
    Row(
        Modifier.fillMaxWidth().padding(16.dp).height(56.dp)
            .background(Color(0xE6FFFFFF), AppShapes.Capsule).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        SpecPill("书架", Color(0xFF3B82F6), Color.White)
        Text("发现", fontSize = 13.sp, color = SpecSubText())
        Text("订阅", fontSize = 13.sp, color = SpecSubText())
        Text("我的", fontSize = 13.sp, color = SpecSubText())
    }
}

// ---- 样本 10/12：指标行（三列等宽） ----
@UiEightStates
@Composable
fun PreviewMetricRow() = SpecSurface {
    SpecCard {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("在读 12" to "本", "今日 3.2h" to "时长", "累计 128" to "万字").forEach { (v, l) ->
                Column(Modifier.weight(1f)) {
                    Text(v, fontSize = 16.sp, color = SpecText())
                    Text(l, fontSize = 12.sp, color = SpecSubText())
                }
            }
        }
    }
}

// ---- 样本 11/12：弹层动作区（内缩分隔线 + 危险项） ----
@UiEightStates
@Composable
fun PreviewDialogActions() = SpecSurface {
    SpecCard {
        Column(Modifier.padding(16.dp)) {
            listOf("重命名", "导出", "删除").forEachIndexed { index, label ->
                if (index == 2) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x1F000000)))
                }
                Text(
                    label,
                    fontSize = 16.sp,
                    color = if (index == 2) Color(0xFFD1435B) else SpecText(),
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            }
        }
    }
}

// ---- 样本 12/12：主题套件卡（预览块 + 名称 + 副标题 + 色点） ----
@UiEightStates
@Composable
fun PreviewKitCard() = SpecSurface {
    SpecCard {
        Column(Modifier.padding(12.dp)) {
            Box(Modifier.fillMaxWidth().height(96.dp).background(Color(0xFF6E5AC8), RoundedCornerShape(AppShapes.PANEL_RADIUS_DP.dp)))
            Text("流光幻境", fontSize = 16.sp, color = SpecText(), modifier = Modifier.padding(top = 8.dp))
            Text("日间主题 / 夜间主题", fontSize = 13.sp, color = SpecSubText())
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(Color(0xFF6E5AC8), Color(0xFFE4572E), Color(0xFF3B82F6)).forEach {
                    Box(Modifier.size(10.dp).background(it, AppShapes.Capsule))
                }
            }
        }
    }
}

// ---- 规格样本的公共外壳（只做背景与留白；不引入业务状态，保证预览可离线渲染） ----
@Composable
private fun SpecSurface(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color(0x00FFFFFF)).padding(8.dp)) { content() }
}

@Composable
private fun SpecCard(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().background(SpecCardColor(), RoundedCornerShape(AppShapes.PANEL_RADIUS_DP.dp))) { content() }
}

@Composable
private fun SpecPill(text: String, bg: Color, fg: Color) {
    Box(
        Modifier.height(32.dp).background(bg, AppShapes.Capsule).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, fontSize = 14.sp, color = fg)
    }
}

/** 规格样本取色：只服务预览/截图，不参与业务（业务取色必须走 palette token，G-02）。 */
@Composable
private fun SpecText(): Color = Color(0xFF1F1B24)

@Composable
private fun SpecSubText(): Color = Color(0xFF6F6A78)

@Composable
private fun SpecCardColor(): Color = Color(0xFFFFFFFF)

/** 供 Roborazzi 遍历：12 个样本的名字 → 组合函数（顺序即目录顺序）。 */
object UiPreviewCatalog {

    val entries: List<Pair<String, @Composable () -> Unit>> = listOf(
        "setting-row" to { PreviewSettingRow() },
        "section-card" to { PreviewSectionCard() },
        "button-row" to { PreviewButtonRow() },
        "empty-state" to { PreviewEmptyState() },
        "search-bar" to { PreviewSearchBar() },
        "list-row" to { PreviewListRow() },
        "top-bar-expanded" to { PreviewTopBarExpanded() },
        "top-bar-collapsed" to { PreviewTopBarCollapsed() },
        "bottom-nav" to { PreviewBottomNav() },
        "metric-row" to { PreviewMetricRow() },
        "dialog-actions" to { PreviewDialogActions() },
        "kit-card" to { PreviewKitCard() },
    )

    /** 8 态标签（与 [UiEightStates] 一一对应），供出图命名。 */
    val states: List<String> = listOf(
        "day-zh-1.0", "night-zh-1.0", "day-zh-1.3", "night-zh-1.3",
        "day-en", "night-en", "day-land", "night-land",
    )

    /** 动效时长（样本本身不播动画，这里只把 token 带进预览依赖，防止目录与动效规范脱节）。 */
    const val BASE_ANIM_MS: Int = AppMotion.BASE_MS
}


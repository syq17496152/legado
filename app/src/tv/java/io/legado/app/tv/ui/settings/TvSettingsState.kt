package io.legado.app.tv.ui.settings

/**
 * TV 设置最小集（Phase 2.6）与纯逻辑状态。
 *
 * 首期只保留 5 项：接收推送 / 遥控速查 / 诊断导出 / 关于 / 退出。
 * 仅「接收推送」有持久化开关；其余为入口项。状态逻辑抽成纯 Kotlin 以便单测。
 */
enum class TvSettingItem(val title: String, val description: String) {
    PUSH("接收推送", "允许手机推送书源 / 订阅源与频道"),
    REMOTE_HELP("遥控速查", "查看按键与交互说明"),
    DIAG("诊断导出", "导出 TV 端诊断信息"),
    ABOUT("关于", "版本与更新说明"),
    EXIT("退出", "关闭 TV 版"),
}

class TvSettingsState(initialPushEnabled: Boolean = true) {

    var pushEnabled: Boolean = initialPushEnabled
        private set

    /** 切换开关；返回 true 表示状态已改变（调用方负责持久化）。 */
    fun toggle(item: TvSettingItem): Boolean {
        if (item != TvSettingItem.PUSH) return false
        pushEnabled = !pushEnabled
        return true
    }

    /** 列表右侧的状态/说明文案。 */
    fun describe(item: TvSettingItem): String = when (item) {
        TvSettingItem.PUSH -> if (pushEnabled) "已开启" else "已关闭"
        else -> item.description
    }
}

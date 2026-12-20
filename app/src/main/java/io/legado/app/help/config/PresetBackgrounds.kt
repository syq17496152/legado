package io.legado.app.help.config

/**
 * 阅读页预置背景资源：旧预设名 → 当前预设名的兼容映射。
 *
 * 背景图换代时移除了重复的羊皮纸与旧绿纸（护眼漫绿 → 护眼绿，新羊皮纸/羊皮纸1~4 → 羊皮纸），
 * 为避免老用户已保存的 curBgStr 指向不存在的 asset 而退回纯色，这里在读配置时做别名解析。
 */
object PresetBackgrounds {

    private val aliases: Map<String, String> = mapOf(
        "护眼漫绿.jpg" to "护眼绿.jpg",
        "新羊皮纸.jpg" to "羊皮纸.jpg",
        "羊皮纸1.jpg" to "羊皮纸.jpg",
        "羊皮纸2.jpg" to "羊皮纸.jpg",
        "羊皮纸3.jpg" to "羊皮纸.jpg",
        "羊皮纸4.jpg" to "羊皮纸.jpg",
    )

    /** 将旧预置背景名解析为当前存在的预置名；非别名原样返回。 */
    fun resolve(name: String): String = aliases[name] ?: name

    /** 预置背景在 assets 中的相对路径（阅读页与预览共用同一口径）。 */
    fun assetPath(name: String): String = "bg/${resolve(name)}"
}

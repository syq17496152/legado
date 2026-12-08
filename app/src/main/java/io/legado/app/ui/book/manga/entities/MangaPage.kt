package io.legado.app.ui.book.manga.entities

data class MangaPage(
    override val chapterIndex: Int = 0,//总章节位置
    val chapterSize: Int,//总章节数量
    val mImageUrl: String = "",//当前URL
    override val index: Int = 0,//当前章节位置（**页**序号：切条后同页的各条 index 相同，进度/页码不受切条影响）
    var imageCount: Int = 0,//当前章节内容总数
    val mChapterName: String = "",//章节名称
    // T1-36 长图切条：tileCount=1 表示整图（默认，行为与切条前一致）
    val tileIndex: Int = 0,//当前条序号（0 起）
    val tileCount: Int = 1,//本页总条数
    val tileTop: Int = 0,//本条在源图中的顶部像素
    val tileHeight: Int = 0,//本条源图像素高度（0=整图）
) : BaseMangaPage

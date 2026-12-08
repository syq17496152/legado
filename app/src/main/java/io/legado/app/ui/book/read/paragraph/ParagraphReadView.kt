package io.legado.app.ui.book.read.paragraph

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.help.reader.ParagraphDocument
import kotlin.math.abs

/**
 * R-01：段落阅读承载面（RecyclerView 段落流）。
 *
 * 与分页 Canvas（[io.legado.app.ui.book.read.page.ReadView]）并存：
 * 开启段落模式时本 View 可见、`ReadView` 隐藏（与 EPUB / 富渲染面的三面互斥同构）。
 *
 * 交互约定（与富渲染面一致）：
 * - 拖动/惯性滚动**不拦截**（交给 RecyclerView，保持原生滚动手感）；
 * - 单击（位移未越 slop）由本容器消费并回调 [onTap]，宿主据此分区翻屏/调出菜单；
 * - 滚动停止后回调 [onOffsetChanged]，宿主写回 `ReadBook.durChapterPos` 并保存。
 *
 * 进度语义：章节内**字符偏移**（与分页模式 `durChapterPos` 同口径）⇒ 两种模式可互切不丢进度。
 */
class ParagraphReadView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    /** 单击回调（容器坐标 + 容器尺寸） */
    var onTap: ((x: Float, y: Float, width: Int, height: Int) -> Unit)? = null

    /** 滚动停止后的当前字符偏移（宿主用于保存进度） */
    var onOffsetChanged: ((offset: Int) -> Unit)? = null

    private val layoutManager = LinearLayoutManager(context)
    private val adapter = ParagraphAdapter()
    private val recyclerView = RecyclerView(context).apply {
        layoutManager = this@ParagraphReadView.layoutManager
        adapter = this@ParagraphReadView.adapter
        itemAnimator = null
        overScrollMode = RecyclerView.OVER_SCROLL_NEVER
        clipToPadding = false
    }

    private val touchSlop by lazy { ViewConfiguration.get(context).scaledTouchSlop.toFloat() }
    private var downX = 0f
    private var downY = 0f
    private var dragging = false

    private var blocks: List<ParagraphDocument.Block> = emptyList()

    init {
        addView(
            recyclerView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )
        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    onOffsetChanged?.invoke(currentOffset())
                }
            }
        })
    }

    /** 加载新章节内容（`blocks` 由 [ParagraphDocument] 生成）。 */
    fun show(newBlocks: List<ParagraphDocument.Block>, startOffset: Int = 0) {
        blocks = newBlocks
        adapter.submit(newBlocks)
        scrollToOffset(startOffset, smooth = false)
    }

    /** 主题/字号变化后刷新 item 样式（不重建数据）。 */
    fun upStyle() {
        adapter.notifyItemRangeChanged(0, adapter.itemCount, PAYLOAD_STYLE)
    }

    /** 当前阅读进度（首个可见块的起始偏移；空文档返回 0）。 */
    fun currentOffset(): Int {
        if (blocks.isEmpty()) return 0
        val first = layoutManager.findFirstVisibleItemPosition()
        if (first == RecyclerView.NO_POSITION) return 0
        val block = blocks.getOrNull(first) ?: return 0
        // 部分滚出屏外的段落：按可见比例折算段内偏移，避免"翻了半屏仍算段首"
        val view = layoutManager.findViewByPosition(first)
        val inBlock = if (view != null && view.height > 0) {
            (block.text.length * (-view.top).coerceAtLeast(0) / view.height)
                .coerceIn(0, block.text.length)
        } else {
            0
        }
        return block.start + inBlock
    }

    /** 定位到字符偏移（打开章节 / 与分页模式互切时使用）。 */
    fun scrollToOffset(offset: Int, smooth: Boolean = false) {
        val index = ParagraphDocument.indexAtOffset(blocks, offset)
        if (index < 0) return
        if (smooth) {
            recyclerView.smoothScrollToPosition(index)
        } else {
            layoutManager.scrollToPositionWithOffset(index, 0)
        }
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                dragging = false
            }

            android.view.MotionEvent.ACTION_MOVE -> {
                if (!dragging && !isTap(ev.x - downX, ev.y - downY, touchSlop)) {
                    dragging = true
                }
            }

            android.view.MotionEvent.ACTION_UP -> {
                if (!dragging) {
                    cancelChildGesture(ev)
                    onOffsetChanged?.invoke(currentOffset())
                    onTap?.invoke(ev.x, ev.y, width, height)
                    return true
                }
            }

            android.view.MotionEvent.ACTION_CANCEL -> dragging = false

            else -> Unit
        }
        return super.dispatchTouchEvent(ev)
    }

    /** 翻一屏（点击左右 1/3 使用）。 */
    fun scrollByScreen(forward: Boolean) {
        val dy = (height * 0.88f).toInt().coerceAtLeast(1)
        recyclerView.scrollBy(0, if (forward) dy else -dy)
    }

    /** 子 View 已收到 DOWN ⇒ 补 CANCEL，避免停在"按下未抬起"的中间态。 */
    @SuppressLint("ClickableViewAccessibility")
    private fun cancelChildGesture(ev: android.view.MotionEvent) {
        runCatching {
            val cancel = android.view.MotionEvent.obtain(ev)
            cancel.action = android.view.MotionEvent.ACTION_CANCEL
            super.dispatchTouchEvent(cancel)
            cancel.recycle()
        }
    }

    /** 背景与内边距（由宿主按阅读主题调用）。 */
    fun applyTheme(background: android.graphics.drawable.Drawable?, paddingH: Int, paddingV: Int) {
        this.background = background
        recyclerView.setPadding(paddingH, paddingV, paddingH, paddingV)
    }

    companion object {
        /** item 样式刷新载荷（只重绑样式，不重建数据） */
        const val PAYLOAD_STYLE = "style"

        /** 单击判定（与富渲染面同口径；纯函数便于单测）。 */
        fun isTap(dx: Float, dy: Float, touchSlop: Float): Boolean =
            abs(dx) <= touchSlop && abs(dy) <= touchSlop
    }
}

package io.legado.app.ui.widget.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.widget.PopupWindow
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.R
import io.legado.app.base.adapter.ItemViewHolder
import io.legado.app.base.adapter.RecyclerAdapter
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.KeyboardAssist
import io.legado.app.databinding.ItemFilletTextBinding
import io.legado.app.databinding.PopupKeyboardToolBinding
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.lib.theme.themeCardColorOrDefault
import io.legado.app.utils.activity
import io.legado.app.utils.showDialogFragment
import io.legado.app.ui.widget.compose.showComposeChoiceListDialog
import io.legado.app.utils.windowSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import splitties.systemservices.layoutInflater
import splitties.systemservices.windowManager
import kotlin.math.abs

/**
 * 键盘帮助浮窗
 */
class KeyboardToolPop(
    private val context: Context,
    private val scope: CoroutineScope,
    private val rootView: View,
    private val callBack: CallBack
) : PopupWindow(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
    ViewTreeObserver.OnGlobalLayoutListener,
    KeyboardAssistsConfig.CallBack {

    private val helpChar = "❓"

    private val binding = PopupKeyboardToolBinding.inflate(LayoutInflater.from(context))
    private val adapter = Adapter(context)
    private var mIsSoftKeyBoardShowing = false
    var initialPadding = 0

    /** T1-33：attach 的窗口引用（detach 时据此摘除全局布局监听） */
    private var attachedWindow: Window? = null

    init {
        contentView = binding.root
        // AD-07：布局里 `@color/background_card` 是静态资源（不随装扮主题），改运行时主题卡片底色
        binding.root.setBackgroundColor(context.themeCardColorOrDefault())

        isTouchable = true
        isOutsideTouchable = false
        isFocusable = false
        inputMethodMode = INPUT_METHOD_NEEDED //解决遮盖输入法
        initRecyclerView()
        upAdapterData()
    }

    fun attachToWindow(window: Window) {
        attachedWindow = window
        window.decorView.viewTreeObserver.addOnGlobalLayoutListener(this)
        contentView.measure(
            View.MeasureSpec.UNSPECIFIED,
            View.MeasureSpec.UNSPECIFIED,
        )
    }

    /**
     * T1-33：宿主销毁时必须摘除全局布局监听。
     *
     * 原实现只在 `onDestroy` 里 `dismiss()`，`decorView.viewTreeObserver` 仍持有本 Popup
     * （连带 rootView/RecyclerView）⇒ 每次进出编辑页累积泄漏；这里同时复位内边距与弹窗状态。
     */
    fun detach() {
        attachedWindow?.let { window ->
            val observer = window.decorView.viewTreeObserver
            if (observer.isAlive) {
                observer.removeOnGlobalLayoutListener(this)
            }
        }
        attachedWindow = null
        rootView.setPadding(0, 0, 0, 0)
        if (isShowing) dismiss()
    }

    override fun onGlobalLayout() {
        val rect = Rect()
        // 获取当前页面窗口的显示范围
        rootView.getWindowVisibleDisplayFrame(rect)
        val screenHeight = windowManager.windowSize.heightPixels
        val keyboardHeight = screenHeight - rect.bottom // 输入法的高度
        val preShowing = mIsSoftKeyBoardShowing
        if (abs(keyboardHeight) > screenHeight / 5) {
            mIsSoftKeyBoardShowing = true // 超过屏幕五分之一则表示弹出了输入法
            rootView.setPadding(0, 0, 0, initialPadding + contentView.measuredHeight)
            if (!isShowing) {
                showAtLocation(rootView, Gravity.BOTTOM, 0, 0)
            }
        } else {
            mIsSoftKeyBoardShowing = false
            rootView.setPadding(0, 0, 0, 0)
            if (preShowing) {
                dismiss()
            }
        }
    }

    @SuppressLint("SetTextI18n")
    private fun initRecyclerView() {
        (binding.recyclerView.layoutManager as GridLayoutManager).spanCount = AppConfig.showBoardLine
        binding.recyclerView.adapter = adapter
        adapter.addHeaderView {
            ItemFilletTextBinding.inflate(context.layoutInflater, it, false).apply {
                textView.text = helpChar
                root.setOnClickListener {
                    helpAlert()
                }
            }
        }
        // 撤销重做
        adapter.addHeaderView {
            ItemFilletTextBinding.inflate(context.layoutInflater, it, false).apply {
                textView.text = "↩\uFE0F"
                root.setOnClickListener {
                    callBack.onUndoClicked()
                }
            }
        }
        adapter.addHeaderView {
            ItemFilletTextBinding.inflate(context.layoutInflater, it, false).apply {
                textView.text = "↪\uFE0F"
                root.setOnClickListener {
                    callBack.onRedoClicked()
                }
            }
        }
    }

    @Suppress("MemberVisibilityCanBePrivate")
    fun upAdapterData() {
        scope.launch {
            appDb.keyboardAssistsDao.flowByType(0).catch {
                AppLog.put("键盘帮助浮窗获取数据失败\n${it.localizedMessage}", it)
            }.flowOn(IO).collect {
                adapter.setItems(it)
            }
        }
    }

    private fun helpAlert() {
        val items = arrayListOf(
            SelectItem(context.getString(R.string.assists_key_config), "keyConfig")
        )
        items.addAll(callBack.helpActions())
        context.showComposeChoiceListDialog(
            title = context.getString(R.string.help),
            labels = items.map { it.title }
        ) { index ->
            when (items[index].value) {
                "keyConfig" -> config()
                else -> callBack.onHelpActionSelect(items[index].value)
            }
        }
    }

    private fun config() {
        contentView.activity?.showDialogFragment(KeyboardAssistsConfig(this))
    }

    override fun requestLayout() {
        (binding.recyclerView.layoutManager as GridLayoutManager).spanCount = AppConfig.showBoardLine
        binding.recyclerView.layoutManager?.requestLayout()
    }

    inner class Adapter(context: Context) :
        RecyclerAdapter<KeyboardAssist, ItemFilletTextBinding>(context) {

        private val itemClickListener = View.OnClickListener { view ->
            val holder = view.tag as? ItemViewHolder
            holder?.let {
                val position = holder.layoutPosition
                if (position != RecyclerView.NO_POSITION) {
                    getItemByLayoutPosition(position)?.let { item ->
                        callBack.sendText(item.value)
                    }
                }
            }
        }

        override fun getViewBinding(parent: ViewGroup): ItemFilletTextBinding {
            return ItemFilletTextBinding.inflate(inflater, parent, false)
        }

        override fun convert(
            holder: ItemViewHolder,
            binding: ItemFilletTextBinding,
            item: KeyboardAssist,
            payloads: MutableList<Any>
        ) {
            binding.run {
                textView.text = item.key
            }
        }

        override fun registerListener(holder: ItemViewHolder, binding: ItemFilletTextBinding) {
            holder.itemView.tag = holder
            holder.itemView.setOnClickListener(itemClickListener)
        }
    }

    interface CallBack {

        fun helpActions(): List<SelectItem<String>> = arrayListOf()

        fun onHelpActionSelect(action: String)

        fun sendText(text: String)

        fun onUndoClicked()
        fun onRedoClicked()
    }

}

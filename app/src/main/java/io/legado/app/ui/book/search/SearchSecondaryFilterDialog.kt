package io.legado.app.ui.book.search

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import io.legado.app.ui.theme.LegadoTheme
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.help.search.SearchResultFilter
import io.legado.app.ui.widget.compose.AppDialogFrame
import io.legado.app.ui.widget.compose.AppDialogSwitchRow
import io.legado.app.ui.widget.compose.ComposeDialogFragment
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.rememberAppDialogStyle
import io.legado.app.ui.widget.compose.toMiuixPalette

/**
 * CT-04：搜索结果二次筛选弹窗。
 *
 * 只产出 [SearchResultFilter.State]（经 [CallBack] 回传），筛选逻辑全部在纯函数里，
 * 本弹窗不触碰结果列表，保证「关闭即零变化」。
 */
class SearchSecondaryFilterDialog() : ComposeDialogFragment() {

    interface CallBack {
        fun onSecondaryFilterChanged(state: SearchResultFilter.State)
    }

    constructor(state: SearchResultFilter.State) : this() {
        arguments = Bundle().apply { putString(KEY_STATE, state.toJson()) }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val initial = SearchResultFilter.State.fromJson(arguments?.getString(KEY_STATE))
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                // G-37：宿主入口顶层必须自带主题作用域（弹窗与宿主 Activity 主题独立）
                LegadoTheme {
                    FilterContent(
                        initial = initial,
                        onConfirm = { state ->
                            val host: CallBack? =
                                (parentFragment as? CallBack) ?: (activity as? CallBack)
                            host?.onSecondaryFilterChanged(state)
                            dismissAllowingStateLoss()
                        }
                    )
                }
            }
        }
    }

    @Composable
    private fun FilterContent(
        initial: SearchResultFilter.State,
        onConfirm: (SearchResultFilter.State) -> Unit
    ) {
        val style = rememberAppDialogStyle()
        val palette = style.toMiuixPalette()
        var enabled by remember { mutableStateOf(initial.enabled) }
        var buckets by remember { mutableStateOf(initial.buckets) }
        var categoryText by remember { mutableStateOf(initial.categories.joinToString("，")) }

        AppDialogFrame(
            title = stringResource(R.string.search_secondary_filter),
            content = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppDialogSwitchRow(
                        text = stringResource(R.string.search_secondary_filter_enable),
                        checked = enabled,
                        onCheckedChange = { enabled = it }
                    )
                    Text(
                        text = stringResource(R.string.search_filter_word_count),
                        color = style.accent,
                        style = MaterialTheme.typography.titleSmall
                    )
                    SearchResultFilter.WordCountBucket.entries.forEach { bucket ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = bucket in buckets,
                                enabled = enabled,
                                onCheckedChange = { checked ->
                                    buckets = if (checked) buckets + bucket else buckets - bucket
                                }
                            )
                            Text(
                                text = stringResource(bucketLabel(bucket)),
                                color = style.primaryText,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.search_filter_category),
                        color = style.accent,
                        style = MaterialTheme.typography.titleSmall
                    )
                    OutlinedTextField(
                        value = categoryText,
                        onValueChange = { categoryText = it },
                        enabled = enabled,
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.search_filter_category_hint)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 4.dp)
                    )
                }
            },
            actions = {
                LegadoMiuixActionButton(
                    text = stringResource(R.string.reset),
                    palette = palette,
                    onClick = {
                        enabled = false
                        buckets = emptySet()
                        categoryText = ""
                    }
                )
                Spacer(modifier = Modifier.width(8.dp))
                LegadoMiuixActionButton(
                    text = stringResource(R.string.confirm),
                    palette = palette,
                    primary = true,
                    onClick = {
                        onConfirm(
                            SearchResultFilter.State(
                                enabled = enabled,
                                buckets = buckets,
                                categories = categoryText.split('，', ',')
                                    .map { it.trim() }
                                    .filter { it.isNotEmpty() }
                            )
                        )
                    }
                )
            }
        )
    }

    private fun bucketLabel(bucket: SearchResultFilter.WordCountBucket): Int = when (bucket) {
        SearchResultFilter.WordCountBucket.UNDER_30W -> R.string.search_filter_wc_under_30w
        SearchResultFilter.WordCountBucket.W30_100W -> R.string.search_filter_wc_30_100w
        SearchResultFilter.WordCountBucket.W100_300W -> R.string.search_filter_wc_100_300w
        SearchResultFilter.WordCountBucket.W300_500W -> R.string.search_filter_wc_300_500w
        SearchResultFilter.WordCountBucket.OVER_500W -> R.string.search_filter_wc_over_500w
    }

    companion object {
        private const val KEY_STATE = "searchSecondaryFilter.state"
        const val TAG = "SearchSecondaryFilterDialog"
    }
}

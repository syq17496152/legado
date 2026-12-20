package io.legado.app.ui.config

import android.content.Context
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.service.relay.RelayConfig
import io.legado.app.service.relay.RelayControlClient
import io.legado.app.service.relay.RelayShareRecord
import io.legado.app.service.relay.RelayShareStore
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * R28.5 中继分享操作（从 `RelaySettingsActivity` 抽出，保持单文件行数在 G-38 上限内）：
 * 失败原因映射（缺端点明确「暂不支持」）与「撤销全部」批量吊销（部分失败如实回告）。
 */
internal object RelayShareActions {

    /** 缺端点 / 未配对等明确回「暂不支持」，不得把失败静默当成功 */
    fun failureMessage(context: Context, error: Throwable): String {
        val raw = error.message.orEmpty()
        return when {
            raw.contains("404") || raw.contains("405") ||
                raw.contains("unsupported", ignoreCase = true) ||
                raw.contains("not support", ignoreCase = true) ->
                context.getString(R.string.public_web_relay_revoke_unsupported)
            raw.isNotBlank() -> raw
            else -> context.getString(R.string.public_web_relay_revoke_unsupported)
        }
    }

    /** 撤销全部：先二次确认（影响条数），确认后走 [revokeAll] 批处理 */
    fun confirmRevokeAll(
        activity: AppCompatActivity,
        current: List<RelayShareRecord>,
        onUpdated: (List<RelayShareRecord>) -> Unit,
    ) {
        val records = RelayShareStore.list(activity)
        if (records.isEmpty()) {
            activity.toastOnUi(R.string.public_web_relay_no_shares)
            return
        }
        activity.showComposeConfirmDialog(
            title = activity.getString(R.string.public_web_relay_revoke_all_confirm_title),
            message = activity.getString(R.string.public_web_relay_revoke_all_confirm_message, records.size),
            positiveText = activity.getString(R.string.public_web_relay_revoke_all),
            negativeText = activity.getString(R.string.cancel),
            dangerPositive = true,
            onPositive = {
                revokeAll(
                    activity = activity,
                    records = records,
                    current = current,
                    onUpdated = onUpdated,
                    onToast = { activity.toastOnUi(it) }
                )
            }
        )
    }

    fun revokeAll(
        activity: AppCompatActivity,
        records: List<RelayShareRecord>,
        current: List<RelayShareRecord>,
        onUpdated: (List<RelayShareRecord>) -> Unit,
        onToast: (String) -> Unit,
    ) {
        activity.lifecycleScope.launch {
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    val config = RelayConfig.load(activity).getOrThrow()
                    RelayControlClient(config).let { client ->
                        try {
                            val revokedIds = mutableListOf<String>()
                            var failed = 0
                            records.forEach { record ->
                                runCatching { client.revokeShare(record.id) }
                                    .onSuccess { revokedIds.add(record.id) }
                                    .onFailure { failed++ }
                            }
                            revokedIds to failed
                        } finally {
                            client.close()
                        }
                    }
                }
            }
            outcome.onSuccess { (revokedIds, failed) ->
                var updated = current
                revokedIds.forEach { id ->
                    updated = RelayShareStore.removeRecord(updated, id)
                }
                RelayShareStore.save(activity, updated)
                onUpdated(updated)
                if (failed == 0) {
                    onToast(activity.getString(R.string.public_web_relay_share_revoked))
                } else {
                    onToast(activity.getString(R.string.public_web_relay_revoke_partial, revokedIds.size, failed))
                }
            }.onFailure { onToast(failureMessage(activity, it)) }
        }
    }
}

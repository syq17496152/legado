package io.legado.app.ui.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.service.relay.RelayShareRecord
import io.legado.app.ui.theme.bodyTertiary
import io.legado.app.ui.widget.compose.AppManagementCard
import io.legado.app.ui.widget.compose.AppManagementPalette
import io.legado.app.ui.widget.compose.AppSettingSectionTitle
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton

/**
 * R28.5「我的分享」区块：本机持久化清单（链接/有效期/复制/单条吊销/撤销全部）。
 * 从 `RelaySettingsActivity` 抽出保持单文件行数在门禁上限内（G-38）。
 */
@Composable
internal fun RelaySharesSection(
    palette: AppManagementPalette,
    shareRecords: List<RelayShareRecord>,
    onCopyShare: (String) -> Unit,
    onRevokeShare: (String, (Boolean, String) -> Unit) -> Unit,
    onRevokeMessage: (String) -> Unit,
    onRevokeAllShares: () -> Unit,
) {
    if (shareRecords.isEmpty()) return
    AppSettingSectionTitle(
        title = stringResource(R.string.public_web_relay_my_shares),
        palette = palette.settings
    )
    AppManagementCard(palette = palette) {
        shareRecords.forEachIndexed { index, record ->
            if (index > 0) {
                Spacer(modifier = Modifier.height(14.dp))
            }
            Text(
                text = record.shareUrl,
                color = palette.settings.secondaryText,
                fontSize = MaterialTheme.typography.bodySmall.fontSize,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp)
            )
            Text(
                text = if (record.permanent) {
                    stringResource(R.string.public_web_relay_share_permanent)
                } else {
                    stringResource(
                        R.string.public_web_relay_share_expires,
                        formatRelayShareExpiry(record.expiresAtMs)
                    )
                },
                color = palette.settings.secondaryText,
                fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
                modifier = Modifier.padding(top = 4.dp)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LegadoMiuixActionButton(
                    text = stringResource(R.string.public_web_relay_copy_share),
                    palette = palette.miuix,
                    onClick = { onCopyShare(record.shareUrl) },
                    modifier = Modifier.weight(1f),
                    cornerRadius = palette.miuix.actionRadius
                )
                LegadoMiuixActionButton(
                    text = stringResource(R.string.public_web_relay_revoke_share),
                    palette = palette.miuix,
                    onClick = {
                        onRevokeShare(record.id) { _, message -> onRevokeMessage(message) }
                    },
                    modifier = Modifier.weight(1f),
                    danger = true,
                    cornerRadius = palette.miuix.actionRadius
                )
            }
        }
        LegadoMiuixActionButton(
            text = stringResource(R.string.public_web_relay_revoke_all),
            palette = palette.miuix,
            onClick = onRevokeAllShares,
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
            danger = true,
            cornerRadius = palette.miuix.actionRadius
        )
    }
}

/** R28.5：分享失效时间本地展示（`yyyy-MM-dd HH:mm`，与请求时区一致） */
internal fun formatRelayShareExpiry(expiresAtMs: Long): String =
    java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
        .format(java.util.Date(expiresAtMs))

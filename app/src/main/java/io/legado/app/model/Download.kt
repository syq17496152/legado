package io.legado.app.model

import android.content.Context
import io.legado.app.constant.AppLog
import io.legado.app.constant.IntentAction
import io.legado.app.service.DownloadScene
import io.legado.app.service.DownloadService
import io.legado.app.service.DownloadTaskType
import io.legado.app.utils.startService
import org.json.JSONObject

object Download {

    /**
     * 发起下载任务
     *
     * @param url       下载地址
     * @param fileName  默认文件名（视频标题），为空时服务端回退使用 URL 文件名
     * @param taskType  直链 or m3u8（为空时按 URL 后缀自动判断）
     * @param headers   下载请求头（防盗链 Referer/Cookie 等），透传给下载引擎
     * @param autoStart 是否入队后自动开始下载；false 仅持久化待手动恢复（download-manager-maturity FR-2/5.3）
     * @param retry     本任务最大自动重试次数（指数退避），默认取服务端上限（5.3 可选参数透传）
     * @param scene     下载场景（R21.1）：应用更新传 [DownloadScene.APP_UPDATE]，其余默认 [DownloadScene.OTHER]
     */
    fun start(
        context: Context,
        url: String,
        fileName: String? = null,
        taskType: DownloadTaskType? = null,
        headers: Map<String, String>? = null,
        autoStart: Boolean = true,
        retry: Int = DownloadService.MAX_AUTO_RETRY,
        scene: DownloadScene = DownloadScene.OTHER
    ) {
        // 诊断埋点（2026-09-15 日志盲区审计 P1）：任务创建入口原为黑盒（服务侧有日志，
        // 入口侧"点了下载没反应"无从定位）。记路径模式+任务类型+头数量，不记完整 URL 与头内容。
        AppLog.put(
            "DownloadDiag 任务创建: type=${taskType?.name ?: "auto"}, autoStart=$autoStart, " +
                "headers=${headers?.size ?: 0}, pathEnd=${url.takeLast(24)}"
        )
        context.startService<DownloadService> {
            action = IntentAction.start
            putExtra("url", url)
            putExtra("fileName", fileName)
            putExtra("taskType", taskType?.name)
            putExtra("autoStart", autoStart)
            putExtra("retry", retry)
            putExtra("scene", scene.name)
            if (!headers.isNullOrEmpty()) {
                putExtra("headers", JSONObject(headers).toString())
            }
        }
    }

}
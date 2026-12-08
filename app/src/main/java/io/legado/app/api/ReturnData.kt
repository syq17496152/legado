package io.legado.app.api

import androidx.annotation.Keep
import io.legado.app.api.error.ApiError

@Keep
class ReturnData {

    var isSuccess: Boolean = false
        private set

    var errorMsg: String = "未知错误,请联系开发者!"
        private set

    var data: Any? = null
        private set

    /**
     * 业务 / HTTP 状态码（web-mcp-productization 一期 · 3.1 / REQ-1-301）。
     *
     * **新增字段**：`isSuccess` / `errorMsg` / `data` 三字段语义**保持不变**（REQ-1-302 ⇒ 老 vue 页零改动）；
     * 默认 200 ⇒ 未显式设置时响应仍为 HTTP 200，与改造前行为一致。
     */
    var code: Int = 200
        private set

    /**
     * 统一错误体（AE-02，**唯一新增顶层字段**）。
     *
     * 成功响应恒为 `null` ⇒ Gson 默认不序列化 null，老前端看到的响应形状与改造前完全一致
     * （REQ-1-302 红线）。`@Keep`：R8 × Gson 反射模型（G-04）。
     */
    var error: ApiError? = null
        private set

    fun setErrorMsg(errorMsg: String): ReturnData {
        this.isSuccess = false
        this.errorMsg = errorMsg
        return this
    }

    /** 附加统一错误体（只加字段，不改 [isSuccess]/[errorMsg]/[data]/[code] 语义）。 */
    fun setError(error: ApiError): ReturnData {
        this.error = error
        return this
    }

    /**
     * 标记「调用方取消」（AE3-01）：**不是错误类别** ⇒ 只置失败与文案，**不产生 `error` 对象**。
     *
     * 与 [setErrorMsg] 分开的原因：取消不应被审计/前端当作失败错误处理
     * （ae-03 §2：不吞、不转码、不记失败审计），而统一错误契约 E1 要求「新增错误必须带类别」
     * —— 取消既然不是错误，就不该走错误入口。
     */
    fun setCancelled(message: String = "请求已取消"): ReturnData {
        this.isSuccess = false
        this.errorMsg = message
        return this
    }

    fun setData(data: Any): ReturnData {
        this.isSuccess = true
        this.errorMsg = ""
        this.data = data
        return this
    }

    /** 设置业务 / HTTP 状态码（与响应状态码一致，由 [io.legado.app.web.api.ApiEnvelope] / 鉴权层调用）。 */
    fun setCode(code: Int): ReturnData {
        this.code = code
        return this
    }
}

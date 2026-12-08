package io.legado.app.help.http

import androidx.annotation.Keep
import okhttp3.Headers
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.Response.Builder
import okhttp3.ResponseBody
import java.io.File

/**
 * An HTTP response.
 */
@Keep
@Suppress("unused", "MemberVisibilityCanBePrivate")
class StrResponse {
    var raw: Response
        private set
    private var bodyOrNull: String? = null

    /** 大响应落盘文件；首次读取 [body] 后自动删除并转为内存字符串。 */
    var bodyFile: File? = null
        private set
    private var bodyCharset: String? = null

    /**
     * 兼容 getter：内存优先；缺失时从 [bodyFile] 读取一次并缓存，保证旧调用方不回归。
     * 注意：文件读取是阻塞 IO，主线程路径应改用 [bodyFile] 流式解析。
     */
    val body: String?
        get() {
            bodyOrNull?.let { return it }
            val file = bodyFile ?: return null
            val text = HttpTempFileStore.readText(file, bodyCharset)
            if (text != null) {
                bodyOrNull = text
                bodyFile = null
                HttpTempFileStore.delete(file)
            }
            return text
        }
    /**
     * 二进制响应的原始字节（`JsExtensions.postBytes` 专用）。
     *
     * 为什么另立字段：`body` 是 UTF-8 解码视图，二进制（如 TTEncrypt 响应信封）解码会失真；
     * 需要逐字节判定的调用方（短剧匿名注册）改用本字段。其他请求路径保持 null。
     */
    var rawBytes: ByteArray? = null
        private set
    var errorBody: ResponseBody? = null
        private set
    var callTime = 0

    constructor(rawResponse: Response, body: String?) {
        this.raw = rawResponse
        this.bodyOrNull = body
    }

    /** 大响应落盘构造：body 为 null 时由 getter 从 [bodyFile] 按需读取。 */
    constructor(rawResponse: Response, bodyFile: File?, charsetName: String?) {
        this.raw = rawResponse
        this.bodyFile = bodyFile
        this.bodyCharset = charsetName
    }

    /** 二进制响应构造：同时保留 UTF-8 视图与原始字节 */
    constructor(rawResponse: Response, body: String?, rawBytes: ByteArray?) {
        this.raw = rawResponse
        this.bodyOrNull = body
        this.rawBytes = rawBytes
    }

    constructor(url: String, body: String?) {
        val request = try {
            Request.Builder().url(url).build()
        } catch (e: Exception) {
            Request.Builder().url("http://localhost/").build()
        }
        raw = Builder()
            .code(200)
            .message("OK")
            .protocol(Protocol.HTTP_1_1)
            .request(request)
            .build()
        this.bodyOrNull = body
    }

    constructor(rawResponse: Response, errorBody: ResponseBody?) {
        this.raw = rawResponse
        this.errorBody = errorBody
    }

    fun putCallTime(callTime: Int) {
        this.callTime = callTime
    }
    fun raw() = raw
    fun callTime() = callTime

    fun url(): String {
        raw.networkResponse?.let {
            return it.request.url.toString()
        }
        return raw.request.url.toString()
    }

    val url: String get() = url()

    fun body() = body

    /** 显式文本读取（与 [body] 同源），供需要语义清晰的调用方使用。 */
    fun bodyText(): String? = body

    /** 字符数/文件字节数的轻量长度，不触发文件回读；供日志/事件使用。 */
    fun bodyLength(): Long = bodyOrNull?.length?.toLong() ?: bodyFile?.length() ?: 0L

    /** 原始字节（仅 `postBytes` 路径非 null） */
    fun bytes() = rawBytes

    fun code(): Int {
        return raw.code
    }

    fun message(): String {
        return raw.message
    }

    fun headers(): Headers {
        return raw.headers
    }

    fun isSuccessful(): Boolean = raw.isSuccessful

    fun errorBody(): ResponseBody? {
        return errorBody
    }

    override fun toString(): String {
        return raw.toString()
    }

}
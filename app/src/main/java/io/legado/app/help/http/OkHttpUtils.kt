package io.legado.app.help.http

import io.legado.app.help.config.AppConfig
import io.legado.app.utils.EncodingDetect
import io.legado.app.utils.GSON
import io.legado.app.utils.Utf8BomUtils
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.buffer
import okio.source
import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import java.util.zip.ZipInputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

suspend fun OkHttpClient.newCallResponse(
    retry: Int = 0,
    builder: Request.Builder.() -> Unit
): Response {
    val requestBuilder = Request.Builder()
    requestBuilder.apply(builder)
    var response: Response? = null
    var currentRequest = requestBuilder.build()
    for (i in 0..retry) {
        // R-SK26-02：重试前释放上一次的 Response，否则连接与 body 一直悬着
        response?.close()
        response = newCall(currentRequest).await()
        if (response.isSuccessful) {
            return response
        }
        // 307/308 兜底：OkHttp 自动重定向未跟随时（如 body 一次性流），手动保持 method+body 跟随
        if (response.code == 307 || response.code == 308) {
            response.header("Location")?.let { location ->
                val redirectRequest = currentRequest.newBuilder()
                    .url(location)
                    .method(currentRequest.method, currentRequest.body)
                    .headers(currentRequest.headers)
                    .build()
                response.close()
                response = newCall(redirectRequest).await()
                if (response.isSuccessful) {
                    return response
                }
                currentRequest = redirectRequest
            }
        }
        // R-SK26-02：4xx 是确定性拒绝，重放只会放大副作用与计费；只重试可能是瞬时的状态码
        val current = requireNotNull(response)
        if (current.code !in 500..599 && current.code != 408 && current.code != 429) {
            return current
        }
    }
    return response!!
}

suspend fun OkHttpClient.newCallResponseBody(
    retry: Int = 0,
    builder: Request.Builder.() -> Unit
): ResponseBody {
    return newCallResponse(retry, builder).body
}

suspend fun OkHttpClient.newCallStrResponse(
    retry: Int = 0,
    builder: Request.Builder.() -> Unit
): StrResponse {
    val response = newCallResponse(retry, builder)
    val body = response.body
    if (!AppConfig.httpSpillEnabled) {
        return StrResponse(response, body.text())
    }
    val charset = body.contentType()?.charset()?.name()
    val threshold = HttpTempFileStore.thresholdBytes()
    // 已知长度且小于阈值：保持内存快路径（只解码一次）。
    if (body.contentLength() in 0..threshold) {
        return StrResponse(response, body.text())
    }
    // 大响应/未知长度（chunked）：流式读取，超过阈值即落盘；小响应仍走内存。
    return body.use { readBodyWithSpill(response, it, threshold, charset) }
}

/**
 * 读取响应体：先最多缓存 threshold+1 字节，若在此内结束则内存解码；否则写临时文件。
 * 这样既不会把未知长度的 chunked 响应全部落盘，也不会把大响应整串读进堆。
 */
private fun readBodyWithSpill(
    response: Response,
    body: ResponseBody,
    threshold: Long,
    charset: String?
): StrResponse {
    val source = body.source()
    val prefix = okio.Buffer()
    var total = 0L
    while (total <= threshold) {
        val read = source.read(prefix, threshold + 1 - prefix.size)
        if (read == -1L) break
        total += read
    }
    if (prefix.size <= threshold) {
        val bytes = prefix.readByteArray()
        return StrResponse(response, HttpTempFileStore.decodeBytes(bytes, charset))
    }
    val file = HttpTempFileStore.newFile()
    try {
        file.outputStream().use { out ->
            // 直接转写已读前缀，避免 readByteArray() 再整块复制一次（最大 1MB 临时分配）
            prefix.writeTo(out)
            source.inputStream().copyTo(out, DEFAULT_BUFFER_SIZE)
        }
        HttpTempFileStore.trim(keep = file)
        return StrResponse(response, file, charset)
    } catch (t: Throwable) {
        HttpTempFileStore.delete(file)
        throw t
    }
}

/**
 * W1-2.4（U-P0-3）：给请求打「所属自动任务」标记。
 *
 * Cookie 拦截器运行在 OkHttp 线程上，拿不到协程上下文；用 Request tag 传递是最小侵入的做法
 * （`newBuilder()` 会复制 tags ⇒ 307/308 手动跟随重定向不会丢标记；tag 不会写进网络）。
 */
fun Request.Builder.autoTaskTag(taskId: String?) {
    if (!taskId.isNullOrBlank()) {
        tag(AutoTaskTag::class.java, AutoTaskTag(taskId))
    }
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { block ->

    block.invokeOnCancellation {
        cancel()
    }

    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            block.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            block.resume(response)
        }
    })

}

fun ResponseBody.text(encode: String? = null): String {
    val responseBytes = Utf8BomUtils.removeUTF8BOM(bytes())
    var charsetName: String? = encode

    charsetName?.let {
        return String(responseBytes, Charset.forName(charsetName))
    }

    //根据http头判断
    contentType()?.charset()?.let { charset ->
        return String(responseBytes, charset)
    }

    //根据内容判断
    charsetName = EncodingDetect.getHtmlEncode(responseBytes)
    return String(responseBytes, Charset.forName(charsetName))
}

fun ResponseBody.decompressed(): ResponseBody {
    val contentType = contentType()?.toString()
    if (contentType != "application/zip") {
        return this
    }
    val source = ZipInputStream(byteStream()).apply {
        try {
            nextEntry
        } catch (e: Exception) {
            close()
            throw e
        }
    }.source().buffer()
    return source.asResponseBody(null, -1)
}

fun Request.Builder.addHeaders(headers: Map<String, String>) {
    headers.forEach {
        addHeader(it.key, it.value)
    }
}

fun Request.Builder.get(url: String, queryMap: Map<String, String>, encoded: Boolean = false) {
    val httpBuilder = url.toHttpUrl().newBuilder()
    queryMap.forEach {
        if (encoded) {
            httpBuilder.addEncodedQueryParameter(it.key, it.value)
        } else {
            httpBuilder.addQueryParameter(it.key, it.value)
        }
    }
    url(httpBuilder.build())
}

fun Request.Builder.get(url: String, encodedQuery: String?) {
    val httpBuilder = url.toHttpUrl().newBuilder()
    httpBuilder.encodedQuery(encodedQuery)
    url(httpBuilder.build())
}

private val formContentType = "application/x-www-form-urlencoded".toMediaType()

/**
 * 提交表单（REQ-09 / AD-14：新增可选 [charset]，默认 UTF-8 ⇒ 既有调用点行为零变化）。
 * 指定非 UTF-8 时同步改写 MediaType 的 charset 与请求体字节编码，使目标站能正确识别。
 */
fun Request.Builder.postForm(encodedForm: String, charset: Charset = Charsets.UTF_8) {
    val mediaType = if (charset == Charsets.UTF_8) {
        formContentType
    } else {
        "application/x-www-form-urlencoded; charset=${charset.name()}".toMediaType()
    }
    post(encodedForm.toByteArray(charset).toRequestBody(mediaType))
}

@Suppress("unused")
fun Request.Builder.postForm(
    form: Map<String, String>,
    encoded: Boolean = false,
    charset: Charset = Charsets.UTF_8
) {
    if (charset == Charsets.UTF_8) {
        // 既有默认路径（UTF-8）保持原实现，确保零变化
        val formBody = FormBody.Builder()
        form.forEach {
            if (encoded) {
                formBody.addEncoded(it.key, it.value)
            } else {
                formBody.add(it.key, it.value)
            }
        }
        post(formBody.build())
        return
    }
    // 非 UTF-8：FormBody 固定以 UTF-8 编码 ⇒ 按 charset 自建表单体（form-urlencode）
    val body = form.entries.joinToString("&") { (key, value) ->
        if (encoded) "$key=$value" else "${formEncode(key, charset)}=${formEncode(value, charset)}"
    }
    postForm(body, charset)
}

/** form-urlencode（与 `FormBody` 同语义：空格编成 `+`）。 */
private fun formEncode(value: String, charset: Charset): String =
    java.net.URLEncoder.encode(value, charset.name())

fun Request.Builder.postMultipart(type: String?, form: Map<String, Any>) {
    // T1-14：空表单时 MultipartBody.Builder().build() 会抛 IllegalStateException（要求至少一个 part）
    // ⇒ 改发空 body，避免「规则求值为空」直接把请求链打断
    if (form.isEmpty()) {
        post(ByteArray(0).toRequestBody(type?.toMediaType()))
        return
    }
    val multipartBody = MultipartBody.Builder()
    type?.let {
        multipartBody.setType(it.toMediaType())
    }
    form.forEach {
        when (val value = it.value) {
            is Map<*, *> -> {
                // T1-14：缺 fileName 时用字段名兜底（原 as String 会 NPE）
                val fileName = value["fileName"] as? String ?: it.key
                val file = value["file"]
                val mediaType = (value["contentType"] as? String)?.toMediaType()
                val requestBody = when (file) {
                    is File -> {
                        file.asRequestBody(mediaType)
                    }

                    is ByteArray -> {
                        file.toRequestBody(mediaType)
                    }

                    is String -> {
                        file.toRequestBody(mediaType)
                    }

                    else -> {
                        GSON.toJson(file).toRequestBody(mediaType)
                    }
                }
                multipartBody.addFormDataPart(it.key, fileName, requestBody)
            }

            else -> multipartBody.addFormDataPart(it.key, it.value.toString())
        }
    }
    post(multipartBody.build())
}

fun Request.Builder.postJson(json: String?) {
    json?.let {
        val requestBody = json.toRequestBody("application/json; charset=UTF-8".toMediaType())
        post(requestBody)
    }
}
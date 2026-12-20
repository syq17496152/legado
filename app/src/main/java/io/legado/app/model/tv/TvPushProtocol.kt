package io.legado.app.model.tv

/**
 * 手机 ↔ TV 推送协议共享契约（design-details §2.2）。
 *
 * 信封明文只含协议元数据，业务内容全部在加密 payload 中；手机端（[TvPushClient]）负责组装，
 * TV 端（`io.legado.app.tv.web.TvRoutes`）负责校验/解密。放在主源码保证两端同源，避免口径漂移。
 */
object TvPushProtocol {
    /** 当前协议版本；信封 version 不一致直接拒绝（防降级）。 */
    const val VERSION = 1

    /** 配对码 TTL（秒）：与 TvRoutes 的 pair/new 返回保持一致。 */
    const val PAIR_TTL_SECONDS = 600

    /** 单次推送上限（design-details §2.3 分批约束）。 */
    const val MAX_SOURCES_PER_BATCH = 50
    const val MAX_CHANNELS_PER_BATCH = 20
}

/** 外层信封：requestId 作幂等键，同时也是 AAD 组成部分。 */
data class TvPushEnvelope(
    val requestId: String = "",
    val version: Int = 0,
    val pairCode: String = "",
    /** base64(nonce + ciphertext)，由 [TvPushCrypto.encrypt] 产出。 */
    val payload: String = ""
)

/** 解密后的业务内容：源以 JSON 字符串列表传递（保持源规则原样）。 */
data class TvPushBody(
    val bookSources: List<String> = emptyList(),
    val rssSources: List<String> = emptyList(),
    val channels: TvChannelConfig? = null
)

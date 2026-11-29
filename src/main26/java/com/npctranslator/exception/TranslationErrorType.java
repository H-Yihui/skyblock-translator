package com.npctranslator.exception;

/**
 * 翻译与调度流程中的标准异常分类枚举。
 */
public enum TranslationErrorType {
    /** 当前译文来源设置为纯本地模式，禁止发起 AI 请求。 */
    AI_DISABLED,
    /** 内置/第三方厂商缺少 API Key。 */
    MISSING_API_KEY,
    /** 自定义 OpenAI 兼容接口缺少 Base URL 或模型配置。 */
    CUSTOM_NOT_CONFIGURED,
    /** HTTP 401/403 鉴权失败或 Key 无效。 */
    AUTH_FAILED,
    /** HTTP 429 或上游触发频率/额度限制。 */
    RATE_LIMITED,
    /** 请求或网络读取超时。 */
    TIMEOUT,
    /** SSL/TLS 握手或证书校验异常。 */
    SSL_ERROR,
    /** 调度器有界队列已满被拒绝。 */
    QUEUE_FULL,
    /** 上游返回非 JSON 或缺少有效 choices/content。 */
    INVALID_RESPONSE,
    /** 其他网络或传输故障。 */
    NETWORK_ERROR,
    /** 未归类的运行期异常。 */
    UNKNOWN
}

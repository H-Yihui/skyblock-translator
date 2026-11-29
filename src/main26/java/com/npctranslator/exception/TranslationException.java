package com.npctranslator.exception;

import com.npctranslator.config.enums.TranslationProvider;

/**
 * 模组翻译管线统一受检业务异常，携带错误分类、服务商与 HTTP 状态码供全局异常处理器分流。
 */
public class TranslationException extends Exception {
    private final TranslationErrorType type;
    private final TranslationProvider provider;
    private final int statusCode;

    public TranslationException(TranslationErrorType type, String message) {
        this(type, null, 0, message, null);
    }

    public TranslationException(TranslationErrorType type, TranslationProvider provider, int statusCode, String message) {
        this(type, provider, statusCode, message, null);
    }

    public TranslationException(TranslationErrorType type, TranslationProvider provider, int statusCode,
                                String message, Throwable cause) {
        super(message, cause);
        this.type = type == null ? TranslationErrorType.UNKNOWN : type;
        this.provider = provider;
        this.statusCode = statusCode;
    }

    /** 返回标准错误分类。 */
    public TranslationErrorType getType() {
        return type;
    }

    /** 返回触发异常的翻译服务商（可能为 null）。 */
    public TranslationProvider getProvider() {
        return provider;
    }

    /** 返回 HTTP 状态码（非 HTTP 错误时为 0）。 */
    public int getStatusCode() {
        return statusCode;
    }
}

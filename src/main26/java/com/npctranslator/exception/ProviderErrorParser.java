package com.npctranslator.exception;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.log.ModLog;

/**
 * 负责解析各翻译服务商（特别是 OpenAI 兼容网关）的响应正文与错误提示。
 */
public final class ProviderErrorParser {
    private static final Gson GSON = new Gson();

    private ProviderErrorParser() {}

    /**
     * 从 OpenAI 风格响应中读取 {@code choices[0].message.content}。
     * 部分网关（如 ClinePass）会将响应体包裹在 {@code {"data": {...}}} 中，需先解包。
     */
    public static String extractChatContent(String rawBody) throws TranslationException {
        JsonObject root = unwrapDataEnvelope(parseRootObject(rawBody));
        if (root == null || !root.has("choices") || !root.get("choices").isJsonArray()
                || root.getAsJsonArray("choices").isEmpty()) {
            ModLog.API.warn("Custom API 响应缺少有效 choices：{}", shorten(rawBody, 300));
            String apiMsg = extractApiErrorMessage(rawBody);
            throw new TranslationException(TranslationErrorType.INVALID_RESPONSE, TranslationProvider.CUSTOM, 0,
                    "Custom API returned no choices" + (apiMsg != null ? " (" + apiMsg + ")" : ""));
        }
        JsonObject first = root.getAsJsonArray("choices").get(0).getAsJsonObject();
        JsonObject message = first.has("message") && first.get("message").isJsonObject()
                ? first.getAsJsonObject("message")
                : null;
        JsonElement contentEl = message == null ? null : message.get("content");
        if (contentEl == null || contentEl.isJsonNull()) {
            throw new TranslationException(TranslationErrorType.INVALID_RESPONSE, TranslationProvider.CUSTOM, 0,
                    "Custom API returned empty content");
        }
        return contentEl.getAsString();
    }

    /** 根据 HTTP 状态码与原始响应体构造带精准错误类型的 {@link TranslationException}。 */
    public static TranslationException fromHttpFailure(TranslationProvider provider, int statusCode, String rawBody) {
        String apiMsg = extractApiErrorMessage(rawBody);
        TranslationErrorType type;
        if (statusCode == 401 || statusCode == 403) {
            type = TranslationErrorType.AUTH_FAILED;
        } else if (statusCode == 429) {
            type = TranslationErrorType.RATE_LIMITED;
        } else {
            type = TranslationErrorType.NETWORK_ERROR;
        }
        String label = provider == null ? "API" : provider.name() + " API";
        String msg = label + " failed. Status: " + statusCode + (apiMsg != null ? " (" + apiMsg + ")" : "");
        return new TranslationException(type, provider, statusCode, msg);
    }

    /** 从错误响应体中提取 {@code error.message} / {@code error} / {@code message} 字段，无则返回 null。 */
    public static String extractApiErrorMessage(String rawBody) {
        try {
            JsonObject o = GSON.fromJson(rawBody, JsonObject.class);
            if (o == null) return null;
            if (o.has("data") && o.get("data").isJsonObject() && !o.has("error")) {
                o = o.getAsJsonObject("data");
            }
            JsonElement err = o.get("error");
            if (err != null && err.isJsonObject() && err.getAsJsonObject().has("message")) {
                return shorten(err.getAsJsonObject().get("message").getAsString(), 120);
            }
            if (err != null && err.isJsonPrimitive()) {
                return shorten(err.getAsString(), 120);
            }
            if (o.has("message") && o.get("message").isJsonPrimitive()) {
                return shorten(o.get("message").getAsString(), 120);
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** 将长文本折叠换行并截断至指定上限，便于日志与 UI 展示。 */
    public static String shorten(String s, int max) {
        if (s == null) return "";
        String singleLine = s.replace('\n', ' ').replace('\r', ' ');
        return singleLine.length() > max ? singleLine.substring(0, max) + "…" : singleLine;
    }

    private static JsonObject parseRootObject(String rawBody) throws TranslationException {
        try {
            return GSON.fromJson(rawBody, JsonObject.class);
        } catch (Exception e) {
            throw new TranslationException(TranslationErrorType.INVALID_RESPONSE, TranslationProvider.CUSTOM, 0,
                    "Custom API returned non-JSON: " + shorten(rawBody, 120), e);
        }
    }

    private static JsonObject unwrapDataEnvelope(JsonObject root) {
        if (root != null && !root.has("choices") && root.has("data") && root.get("data").isJsonObject()) {
            return root.getAsJsonObject("data");
        }
        return root;
    }
}

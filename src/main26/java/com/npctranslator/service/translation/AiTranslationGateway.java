package com.npctranslator.service.translation;

import com.npctranslator.config.TranslationPolicy;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.engine.TranslationEngine;
import com.npctranslator.exception.TranslationErrorType;
import com.npctranslator.exception.TranslationException;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.translation.domain.TranslationContext;
import com.npctranslator.service.translation.provider.GeminiClient;
import com.npctranslator.service.translation.provider.GoogleTranslateClient;
import com.npctranslator.service.translation.provider.OpenAiCompatibleClient;
import com.npctranslator.service.translation.provider.TranslationProviderClient;
import com.npctranslator.text.TranslationUtil;

import java.net.http.HttpClient;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

/**
 * 统一 AI 翻译网关服务：负责把翻译请求提交到 {@link TranslationEngine}，
 * 并通过厂商策略路由执行实际 HTTP 请求与响应清洗。
 */
public final class AiTranslationGateway {
    private static final HttpClient HTTP_CLIENT = HttpClient.newHttpClient();
    private static final GoogleTranslateClient GOOGLE_CLIENT = new GoogleTranslateClient();
    private static final GeminiClient GEMINI_CLIENT = new GeminiClient();
    private static final OpenAiCompatibleClient OPENAI_CLIENT = new OpenAiCompatibleClient();

    private AiTranslationGateway() {}

    /** 同步执行批量翻译（必须在后台线程调用）。 */
    public static Map<Integer, String> translateBatch(List<String> lines, String langCode, String targetLang,
                                                      TranslationProvider provider,
                                                      TranslationContext context) throws Exception {
        return await(translateBatchAsync(lines, langCode, targetLang, provider, context));
    }

    /** 异步提交批量翻译；所有 I/O 均在统一引擎虚拟线程中消费。 */
    public static CompletableFuture<Map<Integer, String>> translateBatchAsync(List<String> lines, String langCode,
                                                                              String targetLang,
                                                                              TranslationProvider provider,
                                                                              TranslationContext context) {
        if (lines == null || lines.isEmpty()) {
            return CompletableFuture.completedFuture(new HashMap<>());
        }
        return translateAsync(TranslationUtil.buildBatch(lines), langCode, targetLang, provider, context)
                .thenApply(content -> TranslationUtil.parseBatch(content, lines.size()));
    }

    /** 同步执行单条文本翻译（必须在后台线程调用）。 */
    public static String translate(String content, String langCode, String langName,
                                   TranslationProvider provider, TranslationContext context) throws Exception {
        return await(translateAsync(content, langCode, langName, provider, context));
    }

    /** 提交单条翻译至统一调度引擎，并在完成时按需剥除推理模型思考标签。 */
    public static CompletableFuture<String> translateAsync(String content, String langCode, String langName,
                                                           TranslationProvider provider, TranslationContext context) {
        return TranslationEngine.INSTANCE.submit(() -> {
            if (!TranslationPolicy.aiAllowed()) {
                throw new TranslationException(TranslationErrorType.AI_DISABLED, provider, 0,
                        "当前译文来源不含 AI（设置 → 译文来源），未调用 AI");
            }
            String systemPrompt = SystemPromptBuilder.build(langName, content, context);
            String scene = context == null ? "DEFAULT"
                    : context.customSystemPrompt() != null ? "CHAT_INPUT"
                    : context.tooltip() ? "TOOLTIP" : "CHAT";
            ModLog.API.debug("发起翻译接口请求（接口：{}，场景：{}，目标语言：{}，字符数：{}）",
                    provider, scene, langCode, content != null ? content.length() : 0);
            TranslationProviderClient client = selectClient(provider);
            String result = client.translate(HTTP_CLIENT, content, langCode, langName, systemPrompt, provider);
            return provider == TranslationProvider.GOOGLE ? result : TranslationUtil.stripThink(result);
        });
    }

    /** 清理 Google 会话内存缓存。 */
    public static void clearMemoryCache() {
        GOOGLE_CLIENT.clearCache();
    }

    private static TranslationProviderClient selectClient(TranslationProvider provider) {
        if (provider == TranslationProvider.GOOGLE) return GOOGLE_CLIENT;
        if (provider == TranslationProvider.GEMINI) return GEMINI_CLIENT;
        return OPENAI_CLIENT;
    }

    private static <T> T await(CompletableFuture<T> task) throws Exception {
        try {
            return task.get();
        } catch (InterruptedException e) {
            task.cancel(true);
            Thread.currentThread().interrupt();
            throw e;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Exception cause) throw cause;
            if (e.getCause() instanceof Error cause) throw cause;
            throw new IllegalStateException(e.getCause());
        }
    }
}

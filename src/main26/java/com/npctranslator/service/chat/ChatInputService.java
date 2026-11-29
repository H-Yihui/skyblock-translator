package com.npctranslator.service.chat;

import com.npctranslator.config.ModConfig;
import com.npctranslator.config.TranslationPolicy;
import com.npctranslator.config.enums.TranslationLanguage;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.exception.TranslationErrorType;
import com.npctranslator.exception.TranslationException;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.translation.AiTranslationGateway;
import com.npctranslator.service.translation.domain.TranslationContext;
import com.npctranslator.text.TranslationUtil;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * 聊天输入框中文反译英文服务：供 {@code ChatScreenMixin} 在用户输入三个空格后异步转为英文发送文本。
 */
public final class ChatInputService {
    private ChatInputService() {}

    /** 检查是否允许使用聊天输入框翻译功能。 */
    public static boolean isEnabled() {
        return TranslationPolicy.isEnabled();
    }

    /** 异步将待发送聊天内容翻译为目标外语（通常为英文）。 */
    public static CompletableFuture<String> translateAsync(String input) throws TranslationException {
        ModConfig config = ModConfig.INSTANCE;
        TranslationProvider provider = validateAndResolveProvider(config);
        TranslationLanguage target = config.chat.inputTargetLanguage != null
                ? config.chat.inputTargetLanguage
                : TranslationLanguage.ENGLISH;
        String prompt = TranslationUtil.buildChatInputSystemPrompt(target.englishName, config.api.customPrompt);
        long t0 = System.currentTimeMillis();
        ModLog.API.info("聊天输入框开始翻译（接口：{}，目标语言：{}）：{}", provider, target.code, input);
        return AiTranslationGateway.translateAsync(
                        input, target.code, target.englishName, provider, TranslationContext.forChatInput(prompt))
                .whenComplete((result, err) -> {
                    long cost = System.currentTimeMillis() - t0;
                    if (err != null) {
                        Throwable root = err instanceof CompletionException && err.getCause() != null
                                ? err.getCause()
                                : err;
                        ModLog.API.warn("聊天输入框翻译失败（耗时 {} ms）：{}，原因：{}", cost, input, root.getMessage());
                    } else {
                        ModLog.API.info("聊天输入框翻译完成（耗时 {} ms）：{} => {}", cost, input, result);
                    }
                });
    }

    /** 校验聊天输入框翻译的前置条件（模组开关、AI 来源许可及服务商配置），通过时返回目标服务商，否则直接抛出业务异常。 */
    private static TranslationProvider validateAndResolveProvider(ModConfig config) throws TranslationException {
        if (config == null || !config.general.enabled) {
            throw new IllegalStateException("翻译模组未启用");
        }
        if (!TranslationPolicy.aiAllowed()) {
            throw new TranslationException(
                    TranslationErrorType.AI_DISABLED, "当前译文来源不含 AI（设置 → 译文来源），未调用 AI");
        }
        TranslationProvider provider = config.api.chatProvider;
        if (!TranslationPolicy.isProviderUsable(provider)) {
            throw new TranslationException(
                    TranslationErrorType.CUSTOM_NOT_CONFIGURED, provider, 401, "聊天输入翻译使用的 API 尚未配置");
        }
        return provider;
    }
}

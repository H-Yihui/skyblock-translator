package com.npctranslator.service.chat;

import com.npctranslator.config.ModConfig;
import com.npctranslator.config.TranslationPolicy;
import com.npctranslator.config.enums.ButtonPosition;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.config.enums.TtsMode;
import com.npctranslator.exception.GlobalExceptionHandler;
import com.npctranslator.exception.TranslationErrorType;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.chat.domain.ChatMessageParts;
import com.npctranslator.service.chat.domain.ChatMessageRecord;
import com.npctranslator.service.chat.domain.ChatSegment;
import com.npctranslator.service.lexicon.ContextText;
import com.npctranslator.service.lexicon.Glossary;
import com.npctranslator.service.lexicon.PhraseBook;
import com.npctranslator.service.lexicon.TableNames;
import com.npctranslator.service.telemetry.CollectorService;
import com.npctranslator.service.telemetry.CoverageService;
import com.npctranslator.service.translation.AiTranslationGateway;
import com.npctranslator.service.translation.DictionaryService;
import com.npctranslator.service.translation.domain.TranslationContext;
import com.npctranslator.text.ComponentFormatting;
import com.npctranslator.text.TranslationUtil;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * 入站聊天与 NPC 对话翻译服务：实现固定句式直译、词典自动展示、带交互事件分段翻译、
 * 重译/还原命令调度及气泡/TTS 联动。
 */
public final class ChatTranslationService {
    private ChatTranslationService() {}

    /**
     * 处理游戏入站非 ActionBar 消息，返回最终应当加入聊天栏的组件。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>旁路采集与跳过过滤</b>：非 ActionBar 消息先进入原文采集；模组关闭、空消息或已含翻译按钮标记时直接原样返回。</li>
     *   <li><b>固定句式与无需翻译判定</b>：优先尝试短语库/上下文固定句式直译；若已是目标语言或无需翻译，则仅联动气泡与 TTS 后原样返回。</li>
     *   <li><b>消息存档与词典自动展示</b>：保存消息快照，开启“自动展示已保存译文”且命中词典时直接返回包装后的已译消息。</li>
     *   <li><b>自动 AI 翻译或附加按钮</b>：触发气泡挂载后，若满足自动翻译条件则异步发起翻译并附加隐形重译占位标记；否则按配置播报 TTS 并决定是否拼接翻译按钮。</li>
     * </ol>
     */
    public static Component onIncomingMessage(Component text, boolean overlay) {
        // 1. 旁路采集与跳过过滤：采集非 ActionBar 原文，过滤未启用或含按钮标记的消息
        if (!overlay) {
            CollectorService.record(CollectorService.CHAT, "", text);
        }
        ModConfig config = ModConfig.INSTANCE;
        if (config == null || !config.general.enabled || overlay) return text;

        String rawText = text.getString();
        if (shouldSkipIncomingMessage(rawText)) return text;

        // 2. 固定句式与无需翻译判定：命中本地句式直接返回；目标语言消息仅做气泡与 TTS 联动
        Component fixed = tryFixedChatTranslation(config, text, rawText);
        if (fixed != null) return fixed;

        if (!needsChatTranslation(rawText, TranslationPolicy.getEffectiveLanguageCode())) {
            handleSkippedIncomingMessage(config, rawText);
            return text;
        }

        // 3. 消息存档与词典自动展示：写入消息仓库，命中词典缓存时直接返回已保存译文
        ChatMessageRecord record = ChatMessageStore.save(text, rawText);
        String msgId = record.msgId();
        Component stored = tryStoredChatTranslation(config, text, rawText, msgId);
        if (stored != null) return stored;

        // 4. 自动 AI 翻译或附加按钮：挂起气泡并分流至自动翻译或按钮展示
        String cachedTranslation = config.api.chatProvider != null
                ? DictionaryService.get(rawText, config.api.chatProvider.name())
                : null;
        ChatBubbleService.onChatMessage(msgId, rawText, cachedTranslation);

        if (config.chat.autoTranslate && (!config.chat.onlyTranslateNpc || rawText.contains("[NPC] "))) {
            handleTranslation(msgId);
            return Component.empty().append(text.copy()).append(Component.literal("\u200B")
                    .withStyle(s -> s.withClickEvent(new ClickEvent.RunCommand("/translate_npc " + msgId))));
        }

        speakIfMatched(config, rawText, false);
        return config.chat.showTranslateButton ? buildChatWithTranslateButton(config, text, msgId) : text;
    }

    /** 清除指定聊天消息的缓存译文后重新翻译。 */
    public static void handleRetranslate(String msgId) {
        ModLog.API.info("触发聊天消息重译（msgId={}）", msgId);
        try {
            ChatMessageRecord record = ChatMessageStore.get(msgId);
            ModConfig config = ModConfig.INSTANCE;
            if (record != null && config != null && config.api.chatProvider != null) {
                String dictProvider = config.api.chatProvider.name() + "_CHAT";
                String fullFormatted = ComponentFormatting.textToFormattedString(record.original());
                DictionaryService.forgetChatText(fullFormatted, dictProvider);
                ChatMessageParts parts = ChatMessageFilter.split(fullFormatted);
                if (parts.playerChat()) {
                    DictionaryService.forgetChatText(parts.body(), dictProvider);
                }
                for (ChatSegment seg : splitByEvents(record.original())) {
                    DictionaryService.forgetChatText(seg.formatted().trim(), dictProvider);
                }
                AiTranslationGateway.clearMemoryCache();
                DictionaryService.save();
            }
        } catch (Exception e) {
            ModLog.CLIENT.warn("准备重译聊天消息失败", e);
        }
        handleTranslation(msgId);
    }

    /**
     * 异步翻译指定 ID 对应的聊天消息，并在完成后原位替换聊天栏条目、更新气泡与按需触发 TTS 播报。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>前置校验与参数准备（调用线程）</b>：校验配置与聊天服务商；读取原始消息记录（缺失时回退 Base64 解码）并解析目标语言。</li>
     *   <li><b>原文提取与跳过过滤（后台线程）</b>：还原带 {@code §} 格式码的正文与首个点击事件，判定无需翻译时直接跳过。</li>
     *   <li><b>按交互事件分流翻译</b>：多点击事件走 {@code 3a} 分段保事件路径（不触发 TTS）；常规消息走 {@code 3b} 保前缀/NPC 上下文路径。</li>
     *   <li><b>后置联动与主线程回写</b>：更新头顶气泡、按 {@link TtsMode} 播报语音、回挂点击事件并包装按钮，切回主线程原位替换。</li>
     *   <li><b>异常兜底</b>：记录告警日志并交由 {@link GlobalExceptionHandler#notifyChat} 限频通知，保留原聊天栏内容。</li>
     * </ol>
     */
    public static void handleTranslation(String msgId) {
        // 1. 前置校验与参数准备（调用线程）：校验配置、解码回退原文、检查服务商并解析目标语言
        ModConfig config = ModConfig.INSTANCE;
        if (config == null) return;
        config.validate();

        ChatMessageRecord record = ChatMessageStore.get(msgId);
        String decodedMessage = decodeFallbackMessage(record != null ? record.base64() : msgId);
        if (decodedMessage == null) return;

        TranslationProvider chatProvider = config.api.chatProvider;
        if (!validateChatProvider(chatProvider)) return;

        String displayLanguageCode = TranslationPolicy.getEffectiveLanguageCode();
        String targetLangName = config.general.useGameLanguage
                ? ("the language for locale code: " + displayLanguageCode
                        + " (user locale: " + TranslationPolicy.clientLanguage() + ")")
                : config.general.targetLanguage.englishName;

        Minecraft client = Minecraft.getInstance();
        CompletableFuture.runAsync(() -> executeTranslationAsync(
                client, config, msgId, record, decodedMessage, chatProvider, displayLanguageCode, targetLangName));
    }

    /** 将已翻译的聊天消息还原回英文原文（附带重新翻译按钮）。 */
    public static void handleRevert(String msgId) {
        Minecraft client = Minecraft.getInstance();
        ModConfig config = ModConfig.INSTANCE;
        try {
            ChatMessageRecord record = ChatMessageStore.get(msgId);
            if (record == null) return;
            ModLog.CLIENT.info("聊天消息还原原文（msgId={}）：{}", msgId, record.original().getString());
            Component originalMessage = record.original();
            MutableComponent translateButton = createTranslateButton(msgId);
            MutableComponent fullOriginal;
            if (config != null && !config.chat.showTranslateButton) {
                fullOriginal = Component.empty().append(originalMessage.copy());
            } else if (config != null && config.chat.buttonPosition == ButtonPosition.END) {
                fullOriginal = Component.empty().append(originalMessage.copy()).append(" ").append(translateButton);
            } else {
                fullOriginal = Component.empty().append(translateButton).append(" ").append(originalMessage.copy());
            }
            String searchMarker = "revert_npc " + msgId;
            client.execute(() -> ChatMessageReplacer.replace(client, searchMarker, fullOriginal));
        } catch (Exception ignored) {
        }
    }

    /** 判断入站消息是否过短或已包含翻译按钮标记，命中时跳过后续处理。 */
    private static boolean shouldSkipIncomingMessage(String rawText) {
        if (rawText.trim().length() < 2) return true;
        String btnText = Component.translatable("npctranslator.button").getString();
        return rawText.contains("[Çevir]") || rawText.contains("[TR]") || rawText.contains("[Translate]")
                || rawText.contains("[EN]") || (!btnText.isEmpty() && rawText.contains(btnText));
    }

    /** 尝试按固定句式或 NPC 本地对话库直译入站消息，未命中或关闭时返回 null。 */
    private static Component tryFixedChatTranslation(ModConfig config, Component text, String rawText) {
        if (!config.item.usePhrasebook || !config.chat.fixedTranslation) return null;
        try {
            Component fixed = translateChatFixed(text);
            if (fixed != null) {
                ModLog.CLIENT.info("聊天固定句式翻译：{} => {}", rawText, fixed.getString());
                return fixed;
            }
        } catch (Exception e) {
            ModLog.CLIENT.warn("固定聊天翻译处理失败", e);
        }
        return null;
    }

    /** 通过链式前置过滤器判断剥离聊天头后的正文是否需要执行翻译。 */
    private static boolean needsChatTranslation(String text, String langCode) {
        return ChatMessageFilter.of(text)
                .stripPrefix()
                .targetLanguage(langCode)
                .excludeGlossary(Glossary.index())
                .needsTranslation();
    }

    /** 处理无需翻译的入站消息：通知气泡挂载并按配置触发 TTS。 */
    private static void handleSkippedIncomingMessage(ModConfig config, String rawText) {
        ModLog.API.debug("跳过无需翻译的聊天消息：{}", rawText);
        ChatBubbleService.onChatMessage(null, rawText, null);
        speakIfMatched(config, rawText, false);
    }

    /** 若开启了自动显示已保存译文且命中词典缓存，返回包装后的已译组件。 */
    private static Component tryStoredChatTranslation(ModConfig config, Component text, String rawText, String msgId) {
        if (!config.chat.autoShowStored) return null;
        try {
            Component stored = storedChatTranslation(text, msgId);
            if (stored != null) {
                ModLog.DICT.info("聊天命中词典缓存：{} => {}", rawText, stored.getString());
                return stored;
            }
        } catch (Exception e) {
            ModLog.CLIENT.warn("应用已保存聊天译文失败", e);
        }
        return null;
    }

    /** 根据 TTS 开关与模式策略决定是否朗读指定文本。 */
    private static void speakIfMatched(ModConfig config, String text, boolean isTranslatedOutput) {
        if (!config.tts.enabled) return;
        boolean isNpcMsg = text.contains("[NPC] ") || text.contains("NPC");
        boolean matched = config.tts.mode == TtsMode.ALL_CHAT
                || (isTranslatedOutput && config.tts.mode == TtsMode.TRANSLATED_ONLY)
                || (config.tts.mode == TtsMode.NPC_ONLY && isNpcMsg);
        if (matched) {
            TtsService.speak(text);
        }
    }

    /** 按配置把翻译按钮拼接到原始聊天消息的开头或末尾。 */
    private static MutableComponent buildChatWithTranslateButton(ModConfig config, Component text, String msgId) {
        MutableComponent originalMessage = text.copy();
        MutableComponent translateButton = createTranslateButton(msgId);
        return config.chat.buttonPosition == ButtonPosition.END
                ? Component.empty().append(originalMessage).append(" ").append(translateButton)
                : Component.empty().append(translateButton).append(" ").append(originalMessage);
    }

    private static String decodeFallbackMessage(String base64Message) {
        try {
            return new String(Base64.getDecoder().decode(base64Message), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    /** 校验聊天翻译所使用的服务商是否完成配置，不可用时向聊天栏发送错误提示。 */
    private static boolean validateChatProvider(TranslationProvider chatProvider) {
        if (chatProvider == TranslationProvider.CUSTOM && !TranslationPolicy.isCustomConfigured()) {
            GlobalExceptionHandler.notifyConfigErrorToChat(TranslationErrorType.CUSTOM_NOT_CONFIGURED);
            return false;
        }
        if ((chatProvider == TranslationProvider.GROQ || chatProvider == TranslationProvider.GEMINI)
                && !TranslationPolicy.isProviderUsable(chatProvider)) {
            GlobalExceptionHandler.notifyConfigErrorToChat(TranslationErrorType.MISSING_API_KEY);
            return false;
        }
        return true;
    }

    /** 在后台线程执行消息格式提取、按交互事件分流翻译、主线程回写及异常通知。 */
    private static void executeTranslationAsync(Minecraft client, ModConfig config, String msgId,
                                                ChatMessageRecord record, String decodedMessage,
                                                TranslationProvider chatProvider, String displayLanguageCode,
                                                String targetLangName) {
        long t0 = System.currentTimeMillis();
        String tempFormattedInput = decodedMessage;
        ClickEvent tempClickEvent = null;
        String searchMarker = "translate_npc " + msgId;
        try {
            // 2. 原文提取与跳过过滤（后台线程）：保留 § 格式码与首个点击事件，目标语言文本直接跳过
            Component originalMsg = record != null ? record.original() : null;
            if (originalMsg != null) {
                tempFormattedInput = ComponentFormatting.textToFormattedString(originalMsg);
                tempClickEvent = findFirstClickEvent(originalMsg);
            }
            String formattedInput = tempFormattedInput;
            String plainInput = TranslationUtil.stripColorCodes(formattedInput);
            if (!needsChatTranslation(formattedInput, displayLanguageCode)) {
                ModLog.API.info("聊天消息已是目标语言或无需翻译，已跳过（msgId={}）：{}", msgId, plainInput);
                return;
            }
            ModLog.API.info("聊天消息开始翻译（msgId={}，接口：{}）：{}", msgId, chatProvider, plainInput);

            // 3a. 多点击事件分段路径：按交互事件切分，跳过玩家前缀片段并逐段保事件翻译（不触发 TTS）
            ChatMessageParts parts = ChatMessageFilter.split(formattedInput);
            List<ChatSegment> segments = originalMsg != null ? splitByEvents(originalMsg) : null;
            if (segments != null && countClickEvents(segments) > 1) {
                translateMultiEventMessage(client, msgId, searchMarker, parts, segments,
                        displayLanguageCode, targetLangName, chatProvider, plainInput, t0);
                return;
            }

            // 3b. 常规整句路径：玩家聊天保护前缀仅译正文，非玩家/NPC 消息携带近期对话上下文整句翻译
            String translatedText = translateSingleMessage(
                    msgId, formattedInput, parts, displayLanguageCode, targetLangName, chatProvider);
            ModLog.API.info("聊天消息翻译完成（msgId={}，耗时 {} ms）：{} => {}",
                    msgId, System.currentTimeMillis() - t0,
                    plainInput, TranslationUtil.stripColorCodes(translatedText));

            // 4. 后置联动与主线程回写：更新头顶气泡、按策略播报 TTS、回挂点击事件并原位替换聊天栏条目
            deliverTranslatedMessage(client, config, msgId, searchMarker, formattedInput,
                    translatedText, tempClickEvent, displayLanguageCode);
        } catch (Exception e) {
            // 5. 异常兜底：记录警告日志并限频提示玩家，保留聊天栏原有消息
            ModLog.API.warn("聊天消息翻译失败（msgId={}，耗时 {} ms）：{}",
                    msgId, System.currentTimeMillis() - t0,
                    TranslationUtil.stripColorCodes(tempFormattedInput), e);
            GlobalExceptionHandler.notifyChat(e);
        }
    }

    /** 对含多个独立点击事件的消息按片段逐段翻译并保留各段原有交互事件（不触发 TTS）。 */
    private static void translateMultiEventMessage(Minecraft client, String msgId, String searchMarker,
                                                   ChatMessageParts parts, List<ChatSegment> segments,
                                                   String displayLanguageCode, String targetLangName,
                                                   TranslationProvider chatProvider, String plainInput, long t0) {
        MutableComponent body = Component.empty();
        StringBuilder joined = new StringBuilder();
        int prefixPlainLen = parts.hasPrefix()
                ? TranslationUtil.stripColorCodes(parts.prefix()).length()
                : 0;
        int plainOffset = 0;
        for (ChatSegment seg : segments) {
            int segEnd = plainOffset + TranslationUtil.stripColorCodes(seg.formatted()).length();
            boolean insidePrefix = prefixPlainLen > 0 && segEnd <= prefixPlainLen;
            plainOffset = segEnd;
            String tr = insidePrefix
                    ? seg.formatted()
                    : translateSegment(seg.formatted(), displayLanguageCode, targetLangName, chatProvider);
            joined.append(tr);
            body.append(buildStyledSegment(tr, seg));
        }
        ModLog.API.info("聊天消息分段翻译完成（msgId={}，共 {} 段，耗时 {} ms）：{} => {}",
                msgId, segments.size(), System.currentTimeMillis() - t0,
                plainInput, TranslationUtil.stripColorCodes(joined.toString()));
        ChatBubbleService.onTranslationComplete(msgId, joined.toString());
        MutableComponent translatedMessage = wrapTranslatedMessage(msgId, displayLanguageCode, body);
        client.execute(() -> ChatMessageReplacer.replace(client, searchMarker, translatedMessage));
    }

    /** 翻译单条非多段聊天消息：玩家聊天只译正文以保护昵称，NPC 消息附加滑动窗口上下文。 */
    private static String translateSingleMessage(String msgId, String formattedInput, ChatMessageParts parts,
                                                 String displayLanguageCode, String targetLangName,
                                                 TranslationProvider chatProvider) throws Exception {
        if (parts.playerChat()) {
            String translatedBody = translateChatCached(
                    parts.body(), displayLanguageCode, targetLangName, chatProvider, null);
            return parts.joinWith(translatedBody);
        }
        String npcCtx = ChatMessageStore.npcContext(msgId);
        return translateChatCached(formattedInput, displayLanguageCode, targetLangName, chatProvider, npcCtx);
    }

    /** 翻译完成后的统一后置联动：刷新气泡、按策略触发 TTS 并在主线程原位替换聊天条目。 */
    private static void deliverTranslatedMessage(Minecraft client, ModConfig config, String msgId,
                                                 String searchMarker, String formattedInput,
                                                 String translatedText, ClickEvent clickEvent,
                                                 String displayLanguageCode) {
        ChatBubbleService.onTranslationComplete(msgId, translatedText);
        if (config.tts.enabled) {
            boolean isNpcMsg = formattedInput.contains("[NPC] ") || formattedInput.contains("NPC");
            if (config.tts.mode == TtsMode.ALL_CHAT
                    || config.tts.mode == TtsMode.TRANSLATED_ONLY
                    || (config.tts.mode == TtsMode.NPC_ONLY && isNpcMsg)) {
                TtsService.speak(translatedText);
            }
        }
        MutableComponent translationContent = ComponentFormatting.formattedStringToText(translatedText);
        if (clickEvent != null) {
            translationContent.withStyle(s -> s.withClickEvent(clickEvent));
        }
        MutableComponent translatedMessage = wrapTranslatedMessage(msgId, displayLanguageCode, translationContent);
        client.execute(() -> ChatMessageReplacer.replace(client, searchMarker, translatedMessage));
    }

    private static Component translateChatFixed(Component text) {
        if (!PhraseBook.isReady()) return null;
        List<ClickEvent> clicks = new ArrayList<>();
        List<HoverEvent> hovers = new ArrayList<>();
        collectEvents(text, clicks, hovers);
        if (clicks.size() > 1) return null;

        String formatted = ComponentFormatting.textToFormattedString(text);
        String plain = TranslationUtil.stripColorCodes(formatted).trim();
        String result = null;
        if (plain.startsWith("[NPC] ")) {
            int idx = formatted.indexOf(": ");
            if (idx > 0) {
                String speaker = TranslationUtil.stripColorCodes(formatted.substring(0, idx)).trim().substring(6).trim();
                String tb = ContextText.npcDialogue(speaker, formatted.substring(idx + 2));
                if (tb == null) tb = PhraseBook.translate(formatted.substring(idx + 2));
                if (tb != null) {
                    String prefix = formatted.substring(0, idx + 2);
                    String zhName = TableNames.npcName(speaker);
                    if (zhName != null && !zhName.isEmpty() && prefix.contains(speaker)) {
                        prefix = prefix.replace(speaker, zhName);
                    }
                    result = prefix + tb;
                }
            }
        } else {
            result = PhraseBook.translate(formatted);
        }
        CoverageService.record(formatted, result != null, "聊天");
        if (result == null) return null;

        MutableComponent comp = ComponentFormatting.formattedStringToText(result);
        ClickEvent ce = clicks.isEmpty() ? null : clicks.get(0);
        HoverEvent he = hovers.isEmpty() ? null : hovers.get(0);
        if (ce != null || he != null) {
            comp = Component.empty().append(comp).withStyle(st -> st.withClickEvent(ce).withHoverEvent(he));
        }
        return comp;
    }

    /**
     * 尝试从持久化词典组装已保存的聊天译文组件。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>参数与原文拆分</b>：获取聊天服务商与语言代码，拆分消息前缀与交互事件分段。</li>
     *   <li><b>分段或整句查库</b>：多点击事件走分段词典拼接，否则走整句/玩家正文查库并恢复首个事件。</li>
     *   <li><b>包装按钮返回</b>：未命中返回 null，命中则包装还原/重译按钮后返回。</li>
     * </ol>
     */
    private static Component storedChatTranslation(Component text, String msgId) {
        // 1. 参数与原文拆分：检查服务商并提取消息前缀与交互事件分段
        ModConfig config = ModConfig.INSTANCE;
        TranslationProvider provider = config.api.chatProvider;
        if (provider == null) return null;
        String dictProvider = provider.name() + "_CHAT";
        String code = TranslationPolicy.getEffectiveLanguageCode();
        String formatted = ComponentFormatting.textToFormattedString(text);
        ChatMessageParts parts = ChatMessageFilter.split(formatted);
        List<ChatSegment> segments = splitByEvents(text);

        // 2. 分段或整句查库：依据点击事件数量选择拼接方式
        MutableComponent body = countClickEvents(segments) > 1
                ? buildStoredSegmentedBody(segments, parts, code, dictProvider)
                : buildStoredSingleBody(text, formatted, parts, dictProvider);

        // 3. 包装按钮返回：未命中词典时返回 null
        return body == null ? null : wrapTranslatedMessage(msgId, code, body);
    }

    /** 逐段查询词典缓存并保留各段事件，任一待译片段未命中则返回 null。 */
    private static MutableComponent buildStoredSegmentedBody(List<ChatSegment> segments, ChatMessageParts parts,
                                                           String code, String dictProvider) {
        MutableComponent body = Component.empty();
        boolean any = false;
        int prefixPlainLen = parts.hasPrefix() ? TranslationUtil.stripColorCodes(parts.prefix()).length() : 0;
        int plainOffset = 0;
        for (ChatSegment seg : segments) {
            int segEnd = plainOffset + TranslationUtil.stripColorCodes(seg.formatted()).length();
            boolean insidePrefix = prefixPlainLen > 0 && segEnd <= prefixPlainLen;
            plainOffset = segEnd;
            String tr = seg.formatted();
            if (!insidePrefix && needsSegmentTranslation(seg.formatted(), code)) {
                tr = storedLine(seg.formatted().trim(), dictProvider);
                if (tr == null) return null;
                any = true;
            }
            body.append(buildStyledSegment(tr, seg));
        }
        return any ? body : null;
    }

    /** 查询整句（或玩家聊天正文）的词典缓存，并回挂原有单个点击/悬停事件。 */
    private static MutableComponent buildStoredSingleBody(Component text, String formatted,
                                                        ChatMessageParts parts, String dictProvider) {
        String tr = null;
        if (parts.playerChat()) {
            String bodyTr = storedLine(parts.body(), dictProvider);
            if (bodyTr != null) tr = parts.joinWith(bodyTr);
        }
        if (tr == null) {
            tr = storedLine(formatted, dictProvider);
        }
        if (tr == null) return null;
        MutableComponent body = ComponentFormatting.formattedStringToText(tr);
        List<ClickEvent> clicks = new ArrayList<>();
        List<HoverEvent> hovers = new ArrayList<>();
        collectEvents(text, clicks, hovers);
        ClickEvent ce = clicks.isEmpty() ? null : clicks.get(0);
        HoverEvent he = hovers.isEmpty() ? null : hovers.get(0);
        if (ce != null || he != null) {
            body = Component.empty().append(body).withStyle(st -> st.withClickEvent(ce).withHoverEvent(he));
        }
        return body;
    }

    private static boolean needsSegmentTranslation(String text, String code) {
        return ChatMessageFilter.of(text)
                .targetLanguage(code)
                .excludeGlossary(Glossary.index())
                .needsTranslation();
    }

    private static MutableComponent buildStyledSegment(String tr, ChatSegment seg) {
        MutableComponent part = ComponentFormatting.formattedStringToText(tr);
        if (seg.click() != null || seg.hover() != null) {
            part = Component.empty().append(part)
                    .withStyle(st -> st.withClickEvent(seg.click()).withHoverEvent(seg.hover()));
        }
        return part;
    }

    private static String storedLine(String formatted, String dictProvider) {
        ModConfig config = ModConfig.INSTANCE;
        boolean normalize = config == null || config.api.normalizeNumbers;
        TranslationUtil.Template t = normalize
                ? TranslationUtil.normalize(formatted)
                : TranslationUtil.Template.raw(formatted);
        String tr = DictionaryService.get(t.text, dictProvider);
        if (tr != null && !tr.isEmpty() && TranslationUtil.placeholdersMatch(t.text, tr)) {
            return TranslationUtil.restore(tr, t.numbers);
        }
        return null;
    }

    /** 翻译单个事件片段（跳过无需翻译的片段，保留首尾原有空格）。 */
    private static String translateSegment(String formatted, String langCode, String langName,
                                           TranslationProvider provider) {
        String plain = TranslationUtil.stripColorCodes(formatted);
        if (!needsSegmentTranslation(plain, langCode)) {
            return formatted;
        }
        String tr = lookupOrTranslateSegment(formatted.trim(), langCode, langName, provider);
        if (tr == null || tr.isEmpty()) return formatted;
        return restoreSegmentPadding(plain, tr);
    }

    /** 依次尝试短语库与缓存/AI 接口翻译去空格后的片段文本。 */
    private static String lookupOrTranslateSegment(String trimmed, String langCode, String langName,
                                                   TranslationProvider provider) {
        ModConfig config = ModConfig.INSTANCE;
        try {
            String tr = (config == null || config.item.usePhrasebook) ? PhraseBook.translate(trimmed) : null;
            return tr != null ? tr : translateChatCached(trimmed, langCode, langName, provider, null);
        } catch (Exception e) {
            ModLog.API.warn("分段文本翻译失败", e);
            return null;
        }
    }

    /** 恢复片段原有的前导与尾部空格，避免相邻交互片段粘连。 */
    private static String restoreSegmentPadding(String plain, String tr) {
        String trPlain = TranslationUtil.stripColorCodes(tr);
        int lead = 0;
        while (lead < plain.length() && plain.charAt(lead) == ' ') lead++;
        int trail = 0;
        while (trail < plain.length() - lead && plain.charAt(plain.length() - 1 - trail) == ' ') trail++;
        if (lead > 0 && !trPlain.startsWith(" ")) tr = " ".repeat(lead) + tr;
        if (trail > 0 && !trPlain.endsWith(" ")) tr = tr + " ".repeat(trail);
        return tr;
    }

    private static String translateChatCached(String formattedInput, String langCode, String langName,
                                              TranslationProvider provider, String npcCtx) throws Exception {
        String dictProvider = provider.name() + "_CHAT";
        ModConfig config = ModConfig.INSTANCE;
        boolean normalize = config == null || config.api.normalizeNumbers;
        TranslationUtil.Template t = normalize
                ? TranslationUtil.normalize(formattedInput)
                : TranslationUtil.Template.raw(formattedInput);
        String cached = DictionaryService.get(t.text, dictProvider);
        if (cached != null && !cached.isEmpty()) {
            return TranslationUtil.restore(cached, t.numbers);
        }
        TranslationContext ctx = TranslationContext.forChat(npcCtx);
        String tr = AiTranslationGateway.translate(t.text, langCode, langName, provider, ctx);
        if (tr != null && !tr.isEmpty() && TranslationUtil.placeholdersMatch(t.text, tr)) {
            if (!tr.equals(t.text)) {
                DictionaryService.put(t.text, tr, dictProvider);
                DictionaryService.save();
            }
            return TranslationUtil.restore(tr, t.numbers);
        }
        if (t.hasNumbers()) {
            return AiTranslationGateway.translate(formattedInput, langCode, langName, provider, ctx);
        }
        return tr;
    }

    private static List<ChatSegment> splitByEvents(Component msg) {
        List<ChatSegment> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        ClickEvent[] click = { null };
        HoverEvent[] hover = { null };
        boolean[] started = { false };
        msg.visit((style, string) -> {
            if (string.isEmpty()) return Optional.empty();
            ClickEvent ce = style.getClickEvent();
            HoverEvent he = style.getHoverEvent();
            if (started[0] && (!Objects.equals(ce, click[0]) || !Objects.equals(he, hover[0]))) {
                out.add(new ChatSegment(cur.toString(), click[0], hover[0]));
                cur.setLength(0);
            }
            started[0] = true;
            click[0] = ce;
            hover[0] = he;
            ComponentFormatting.appendFormatted(cur, style, string);
            return Optional.empty();
        }, Style.EMPTY);
        if (started[0]) out.add(new ChatSegment(cur.toString(), click[0], hover[0]));
        return out;
    }

    private static int countClickEvents(List<ChatSegment> segments) {
        List<ClickEvent> seen = new ArrayList<>();
        for (ChatSegment seg : segments) {
            if (seg.click() != null && !seen.contains(seg.click())) seen.add(seg.click());
        }
        return seen.size();
    }

    private static void collectEvents(Component c, List<ClickEvent> clicks, List<HoverEvent> hovers) {
        Style st = c.getStyle();
        if (st != null) {
            if (st.getClickEvent() != null && !clicks.contains(st.getClickEvent())) clicks.add(st.getClickEvent());
            if (st.getHoverEvent() != null && hovers.isEmpty()) hovers.add(st.getHoverEvent());
        }
        for (Component sib : c.getSiblings()) collectEvents(sib, clicks, hovers);
    }

    private static ClickEvent findFirstClickEvent(Component originalMsg) {
        if (originalMsg.getStyle() != null && originalMsg.getStyle().getClickEvent() != null) {
            return originalMsg.getStyle().getClickEvent();
        }
        for (Component sibling : originalMsg.getSiblings()) {
            if (sibling.getStyle() != null && sibling.getStyle().getClickEvent() != null) {
                return sibling.getStyle().getClickEvent();
            }
        }
        return null;
    }

    private static MutableComponent createTranslateButton(String msgId) {
        return Component.translatable("npctranslator.button")
                .withStyle(style -> style.withColor(ChatFormatting.AQUA)
                        .withClickEvent(new ClickEvent.RunCommand("/translate_npc " + msgId))
                        .withHoverEvent(new HoverEvent.ShowText(Component.translatable("npctranslator.hover"))));
    }

    private static MutableComponent wrapTranslatedMessage(String msgId, String langCode, Component body) {
        MutableComponent prefix = Component
                .translatable("npctranslator.translated", langCode.toUpperCase())
                .withStyle(style -> style.withColor(ChatFormatting.GREEN)
                        .withClickEvent(new ClickEvent.RunCommand("/revert_npc " + msgId))
                        .withHoverEvent(new HoverEvent.ShowText(Component.translatable("npctranslator.hover_revert"))));
        MutableComponent retranslateBtn = Component.literal(" \u21bb").withStyle(st -> st
                .withColor(ChatFormatting.DARK_GRAY)
                .withClickEvent(new ClickEvent.RunCommand("/retranslate_npc " + msgId))
                .withHoverEvent(new HoverEvent.ShowText(Component.translatable("npctranslator.retranslate.hover"))));
        return Component.empty().append(prefix).append(body).append(retranslateBtn);
    }
}

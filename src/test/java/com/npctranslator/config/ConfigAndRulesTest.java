package com.npctranslator.config;

import com.npctranslator.config.enums.ApiPreset;
import com.npctranslator.config.enums.ButtonPosition;
import com.npctranslator.config.enums.EnchantHintMode;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.config.enums.TranslationSource;
import com.npctranslator.engine.TranslationEngine;
import com.npctranslator.exception.GlobalExceptionHandler;
import com.npctranslator.exception.ProviderErrorParser;
import com.npctranslator.exception.TranslationErrorType;
import com.npctranslator.exception.TranslationException;
import com.npctranslator.service.chat.ChatMessageFilter;
import com.npctranslator.service.chat.ChatMessageStore;
import com.npctranslator.service.chat.domain.ChatMessageParts;
import com.npctranslator.service.chat.domain.ChatMessageRecord;
import com.npctranslator.service.item.ItemTooltipStateStore;
import com.npctranslator.service.lexicon.LocalRules;
import com.npctranslator.service.lexicon.PhraseMatcher;
import com.npctranslator.service.lexicon.ShardPhraseMatcher;
import com.npctranslator.service.translation.DictionaryService;
import com.npctranslator.service.translation.domain.DictNamespace;
import com.npctranslator.text.TranslationUtil;
import com.npctranslator.trigger.ChatTrigger;
import net.minecraft.network.chat.Component;

import javax.net.ssl.SSLHandshakeException;
import java.io.StringReader;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** 配置分组迁移、内置规则与核心模块化契约回归入口；通过 Gradle configTest 执行，无需启动 Minecraft。 */
public final class ConfigAndRulesTest {
    public static void main(String[] args) throws Exception {
        localRulesLoadCorrectly();
        legacyFlatJsonMigratesToSections();
        groupedJsonAndMissingSectionsParse();
        matchersWorkWithExternalizedRulesAndPatterns();
        providerErrorParserAndGlobalExceptionHandler();
        translationPolicyAndDictNamespace();
        itemStateStoreAndChatContextStore();
        chatMessageFilterAndPrefixSplit();
        triggerBoundaryGuards();
        System.out.println("ConfigAndRules behavioral checks passed (9 scenarios)");
    }

    private static void localRulesLoadCorrectly() {
        require(LocalRules.DEFAULT_CUSTOM_PROMPT != null && LocalRules.DEFAULT_CUSTOM_PROMPT.contains("Hypixel SkyBlock"),
                "defaultCustomPrompt must load from local_rules.json");
        require(LocalRules.GLYPHS.size() == 31 && Character.valueOf('\u2694').equals(LocalRules.GLYPHS.get('\uE001')),
                "glyphs map must contain all 31 PUA mappings");
        require(LocalRules.PHRASE_SUFFIXES.size() == 27 && "时运".equals(LocalRules.PHRASE_SUFFIXES.get("Fortune")),
                "phrase suffixes must contain 27 entries");
        require(LocalRules.PHRASE_PREFIXES.size() == 3 && "附魔".equals(LocalRules.PHRASE_PREFIXES.get("Enchanted")),
                "phrase prefixes must contain 3 entries");
        require(LocalRules.ITEM_CATEGORIES.size() == 16 && "挖矿".equals(LocalRules.ITEM_CATEGORIES.get("Mining")),
                "item categories must contain 16 entries");
        require(LocalRules.BAZAAR_UNITS.size() == 4 && "分钟".equals(LocalRules.BAZAAR_UNITS.get("m")),
                "bazaar units must contain 4 entries");
        require(LocalRules.BAZAAR_ACTIONS.size() == 8 && "即时出售".equals(LocalRules.BAZAAR_ACTIONS.get("Instant Sell")),
                "bazaar actions must contain 8 entries");
        require(!LocalRules.CLOSING.isEmpty() && !LocalRules.OPENING.isEmpty() && !LocalRules.SOFT_AFTER.isEmpty(),
                "wrapping punctuation and soft break rules must load");
    }

    private static void legacyFlatJsonMigratesToSections() {
        String flatJson = """
                {
                  "hasSeenWelcomeScreen": true,
                  "enabled": false,
                  "checkUpdates": false,
                  "translationSource": "FULL",
                  "useGameLanguage": false,
                  "targetLanguage": "CHINESE",
                  "collectMenuText": false,
                  "customPreset": "DEEPSEEK",
                  "customBaseUrl": "https://api.deepseek.com/v1",
                  "customApiKey": "sk-test",
                  "customModel": "deepseek-chat",
                  "customTemperature": 0.2,
                  "customTimeoutSeconds": 90,
                  "concurrencyMode": "AUTOMATIC",
                  "translationConcurrency": 8,
                  "timeoutBackoffMode": "LINEAR",
                  "timeoutRetries": 4,
                  "timeoutBackoffMillis": 3000,
                  "useGlossary": false,
                  "normalizeNumbers": false,
                  "clearDictOnDisconnect": true,
                  "autoTranslateChat": true,
                  "onlyTranslateNpcChat": false,
                  "showTranslateButton": false,
                  "buttonPosition": "END",
                  "fixedChatTranslation": false,
                  "autoShowStoredChat": false,
                  "autoTranslateItems": true,
                  "autoTranslatePage": true,
                  "rememberTranslatedItems": false,
                  "usePhrasebook": false,
                  "translateModTooltips": false,
                  "nameSubtitleMode": "SHIFT",
                  "enchantHintMode": "ALWAYS",
                  "translateSidebar": false,
                  "translateHeldItemName": false,
                  "translateWorldText": false,
                  "hudUseAI": false,
                  "enableTts": true,
                  "ttsSpeed": 1.5,
                  "ttsPitch": 1.2,
                  "enableChatBubbles": false,
                  "chatBubbleDuration": 12,
                  "chatBubbleNpcOnly": false,
                  "chatBubbleMaxDistance": 24
                }
                """;
        ModConfig.ParseResult res = ModConfig.parse(new StringReader(flatJson));
        require(res.migrated(), "legacy flat JSON must be marked as migrated");
        ModConfig cfg = res.config();
        require(cfg.general.hasSeenWelcomeScreen && !cfg.general.enabled && !cfg.general.checkUpdates,
                "general booleans must migrate cleanly");
        require(cfg.general.translationSource == TranslationSource.FULL && !cfg.general.useGameLanguage,
                "general source/language must migrate cleanly");
        require(cfg.api.preset == ApiPreset.DEEPSEEK && "https://api.deepseek.com/v1".equals(cfg.api.baseUrl)
                        && "sk-test".equals(cfg.api.apiKey) && "deepseek-chat".equals(cfg.api.model),
                "api credentials and preset must migrate cleanly");
        require(cfg.api.concurrencyMode == TranslationEngine.ConcurrencyMode.AUTOMATIC && cfg.api.concurrency == 8
                        && cfg.api.timeoutBackoffMode == TranslationEngine.BackoffMode.LINEAR
                        && cfg.api.timeoutRetries == 4 && cfg.api.timeoutBackoffMillis == 3000,
                "api scheduler settings must migrate cleanly");
        require(cfg.api.chatProvider == TranslationProvider.CUSTOM && cfg.api.enableCustomItem && !cfg.api.enableGoogleItem,
                "validate() must enforce Chinese edition provider constraints after migration");
        require(cfg.chat.autoTranslate && !cfg.chat.onlyTranslateNpc && !cfg.chat.showTranslateButton
                        && cfg.chat.buttonPosition == ButtonPosition.END
                        && !cfg.chat.fixedTranslation && !cfg.chat.autoShowStored,
                "chat settings must migrate cleanly");
        require(cfg.item.autoTranslate && cfg.item.autoTranslatePage && !cfg.item.rememberTranslated
                        && !cfg.item.usePhrasebook && !cfg.item.translateModTooltips
                        && cfg.item.nameSubtitleMode == EnchantHintMode.SHIFT
                        && cfg.item.enchantHintMode == EnchantHintMode.ALWAYS,
                "item settings must migrate cleanly");
        require(!cfg.hud.translateSidebar && !cfg.hud.translateHeldItemName && !cfg.hud.translateWorldText && !cfg.hud.useAi,
                "hud settings must migrate cleanly");
        require(cfg.tts.enabled && Math.abs(cfg.tts.speed - 1.5f) < 0.001f && Math.abs(cfg.tts.pitch - 1.2f) < 0.001f,
                "tts settings must migrate cleanly");
        require(!cfg.chatBubble.enabled && cfg.chatBubble.duration == 12
                        && !cfg.chatBubble.npcOnly && cfg.chatBubble.maxDistance == 24,
                "chatBubble settings must migrate cleanly");

        ModConfig.ParseResult badEnum = ModConfig.parse(new StringReader("{\"translationSource\":\"BROKEN\"}"));
        require(badEnum.migrated() && badEnum.config().general.translationSource == TranslationSource.TABLE_ONLY,
                "invalid enum value in legacy config must fall back safely");
    }

    private static void groupedJsonAndMissingSectionsParse() {
        String grouped = """
                {
                  "general": {
                    "enabled": false,
                    "translationSource": "TABLE_AND_CORPUS"
                  },
                  "api": {
                    "baseUrl": "https://example.com/v1",
                    "concurrency": 99
                  }
                }
                """;
        ModConfig.ParseResult res = ModConfig.parse(new StringReader(grouped));
        require(!res.migrated(), "grouped JSON must not trigger legacy migration");
        ModConfig cfg = res.config();
        require(!cfg.general.enabled && cfg.general.translationSource == TranslationSource.TABLE_AND_CORPUS,
                "grouped general fields must load cleanly");
        require("https://example.com/v1".equals(cfg.api.baseUrl) && cfg.api.concurrency == 32,
                "grouped api fields must load and validate must clamp concurrency");
        require(cfg.chat != null && cfg.item != null && cfg.hud != null && cfg.tts != null && cfg.chatBubble != null,
                "missing sections must be initialized to default objects");
    }

    private static void matchersWorkWithExternalizedRulesAndPatterns() {
        PhraseMatcher pm = new PhraseMatcher(List.<String[]>of(
                new String[] { "§7Grants §a+%s §c❤ Health.", "§7提供 §a+%s §c❤ 生命值。" }));
        String out = pm.translate("§7Grants §a+50 §c\uE010 Health.");
        require(out != null && out.contains("提供") && out.contains("50") && out.contains("\uE010"),
                "PhraseMatcher must normalize and restore PUA glyphs from LocalRules");

        ShardPhraseMatcher spm = new ShardPhraseMatcher(List.<String[]>of(
                new String[] { "Grants +%s ❤ Health.", "提供 +%s ❤ 生命值。" }), true);
        String shardOut = spm.translate("§7Grants §a+10 §c\uE010 Health.");
        require(shardOut != null && shardOut.contains("提供") && shardOut.contains("10") && shardOut.contains("\uE010"),
                "ShardPhraseMatcher must normalize and restore PUA glyphs from LocalRules");
    }

    private static void providerErrorParserAndGlobalExceptionHandler() throws Exception {
        String wrapped = "{\"data\":{\"choices\":[{\"message\":{\"content\":\"你好\"}}]}}";
        require("你好".equals(ProviderErrorParser.extractChatContent(wrapped)),
                "ProviderErrorParser must unwrap ClinePass-style data envelope");

        TranslationException ex401 = ProviderErrorParser.fromHttpFailure(
                TranslationProvider.CUSTOM, 401, "{\"error\":{\"message\":\"invalid key\"}}");
        require(ex401.getType() == TranslationErrorType.AUTH_FAILED && !GlobalExceptionHandler.isRetryable(ex401),
                "401 auth failure must be classified and marked non-retryable");

        TranslationException ex429 = ProviderErrorParser.fromHttpFailure(
                TranslationProvider.CUSTOM, 429, "{\"message\":\"rate limited\"}");
        require(ex429.getType() == TranslationErrorType.RATE_LIMITED && GlobalExceptionHandler.isRetryable(ex429),
                "429 rate limit must be classified as RATE_LIMITED and retryable");

        SSLHandshakeException sslEx = new SSLHandshakeException("cert expired");
        require(GlobalExceptionHandler.classify(sslEx) == TranslationErrorType.SSL_ERROR
                        && !GlobalExceptionHandler.isRetryable(sslEx),
                "SSLHandshakeException must not be retryable");
    }

    private static void translationPolicyAndDictNamespace() {
        ModConfig prev = ModConfig.INSTANCE;
        try {
            ModConfig cfg = new ModConfig();
            cfg.general.translationSource = TranslationSource.TABLE_ONLY;
            ModConfig.INSTANCE = cfg;
            require(!TranslationPolicy.corpusAllowed() && !TranslationPolicy.aiAllowed(),
                    "TABLE_ONLY must disallow corpus and AI");

            cfg.general.translationSource = TranslationSource.TABLE_AND_CORPUS;
            require(TranslationPolicy.corpusAllowed() && !TranslationPolicy.aiAllowed(),
                    "TABLE_AND_CORPUS must allow corpus only");

            cfg.general.translationSource = TranslationSource.FULL;
            require(TranslationPolicy.corpusAllowed() && TranslationPolicy.aiAllowed(),
                    "FULL must allow corpus and AI");

            DictNamespace ns = new DictNamespace(TranslationProvider.CUSTOM, "Bazaar ➜ Mining");
            require("CUSTOM@Bazaar ➜ Mining".equals(ns.scopedKey()) && "CUSTOM".equals(ns.sharedKey()),
                    "DictNamespace must build provider@menu scoped key");
            require("CUSTOM@Auction".equals(DictionaryService.namespace(TranslationProvider.CUSTOM, "Auction")),
                    "DictionaryService.namespace must match DictNamespace");
        } finally {
            ModConfig.INSTANCE = prev;
        }
    }

    private static void itemStateStoreAndChatContextStore() {
        ItemTooltipStateStore.clearOnDisconnect();
        String keyA = "item_a@Bazaar";
        String keyB = "item_b@Pets";
        ItemTooltipStateStore.clearForRetranslate(keyA, TranslationProvider.CUSTOM, false);
        ItemTooltipStateStore.putCachedTooltip(keyA, Collections.emptyList());
        ItemTooltipStateStore.clearForRetranslate(keyB, TranslationProvider.CUSTOM, false);
        ItemTooltipStateStore.putCachedTooltip(keyB, Collections.emptyList());
        require(ItemTooltipStateStore.isAlreadyTranslated(keyA) && ItemTooltipStateStore.isAlreadyTranslated(keyB),
                "ItemTooltipStateStore must track active translated items");

        ItemTooltipStateStore.invalidateMenu("Bazaar");
        require(!ItemTooltipStateStore.isAlreadyTranslated(keyA) && ItemTooltipStateStore.isAlreadyTranslated(keyB),
                "invalidateMenu must only evict entries for the matching menu");

        ChatMessageRecord first = ChatMessageStore.save(Component.empty(), "[NPC] Elle: Hello adventurer.");
        ChatMessageRecord second = ChatMessageStore.save(Component.empty(), "[NPC] Elle: Bring me sulfur!");
        String ctx = ChatMessageStore.npcContext(second.msgId());
        require(ctx != null && ctx.contains("Hello adventurer.") && ctx.contains("Bring me sulfur!")
                        && !first.msgId().equals(second.msgId()),
                "ChatMessageStore must track recent NPC dialogue context within time window");
    }

    private static void chatMessageFilterAndPrefixSplit() {
        Map<String, String> glossaryTerms = new HashMap<>();
        glossaryTerms.put("Hyperion", "海伯利安");
        glossaryTerms.put("Crimson Isle", "猩红屿");
        glossaryTerms.put("Kuudra", "库德拉");
        glossaryTerms.put("Wither Blade", "凋灵之刃");
        glossaryTerms.put("Sell", "出售");
        glossaryTerms.put("Good", "好");
        glossaryTerms.put("Book", "书");
        TranslationUtil.GlossaryIndex glossary = new TranslationUtil.GlossaryIndex(glossaryTerms);

        // 1. 复现核心缺陷：[151] ❂ [VIP] Ktriasia: 我靠 必须跳过且正确拆出前缀
        String cnChat = "[151] ❂ [VIP] Ktriasia: 我靠";
        ChatMessageParts cnParts = ChatMessageFilter.split(cnChat);
        require(cnParts.playerChat()
                        && "[151] ❂ [VIP] Ktriasia: ".equals(cnParts.prefix())
                        && "我靠".equals(cnParts.body()),
                "player chat prefix and Chinese body must split cleanly");
        require(!ChatMessageFilter.of(cnChat)
                        .stripPrefix()
                        .targetLanguage("zh-CN")
                        .excludeGlossary(glossary)
                        .needsTranslation(),
                "Chinese player chat with English username prefix must be skipped");

        // 2. 带 § 色码与 §r 重置码的英文玩家聊天：保留前缀颜色与半角 ": "
        String coloredChat = "§8[151] §b❂ §a[VIP] Ktriasia§f: §ranyone selling hyperion?";
        ChatMessageParts coloredParts = ChatMessageFilter.split(coloredChat);
        require(coloredParts.playerChat()
                        && "§8[151] §b❂ §a[VIP] Ktriasia§f: §r".equals(coloredParts.prefix())
                        && "anyone selling hyperion?".equals(coloredParts.body()),
                "formatted chat prefix must preserve color codes, colon, space, and trailing §r");
        require("§8[151] §b❂ §a[VIP] Ktriasia§f: §r有人卖海伯利安吗？"
                        .equals(coloredParts.joinWith("有人卖海伯利安吗？")),
                "joinWith must reconstruct message with original prefix intact");

        // 3. 多种 Hypixel 聊天前缀格式（频道、私聊、无段位、双徽章）
        String[] skippedHeaders = {
                "Party > [MVP+] Alice: 有人打 f7 吗",
                "Guild > Bob [TAG]: 这波 gg",
                "From [VIP] Alice: 去 ah 看看",
                "To Steve: 我等下过去",
                "[42] Steve: 我去下副本",
                "[151] ♲ ❂ [MVP++] Alice: 我刚出了个 MVP 皮肤"
        };
        for (String msg : skippedHeaders) {
            ChatMessageParts p = ChatMessageFilter.split(msg);
            require(p.playerChat(), "must recognize player chat header: " + msg);
            require(!ChatMessageFilter.of(msg)
                            .stripPrefix()
                            .targetLanguage("zh-CN")
                            .excludeGlossary(glossary)
                            .needsTranslation(),
                    "Chinese body under Hypixel header must be skipped: " + msg);
        }

        // 4. 中文为主 + SkyBlock 专有名词 -> 跳过
        String[] mixedTermOnly = {
                "[151] ❂ [VIP] Ktriasia: 我刚出了一个 Hyperion",
                "[151] ❂ [VIP] Ktriasia: 去 Crimson Isle 打 Kuudra",
                "[151] ❂ [VIP] Ktriasia: 卖个 Wither Blade 要的私"
        };
        for (String msg : mixedTermOnly) {
            require(!ChatMessageFilter.of(msg)
                            .stripPrefix()
                            .targetLanguage("zh-CN")
                            .excludeGlossary(glossary)
                            .needsTranslation(),
                    "Chinese chat containing only SkyBlock glossary terms must be skipped: " + msg);
        }

        // 5. 中文为主 + 单个未收录普通英文词 -> 跳过；包含英文从句或短小写常见词 -> 翻译
        require(!ChatMessageFilter.of("[151] ❂ [VIP] Ktriasia: 刚才在 Discord 上看到")
                        .stripPrefix()
                        .targetLanguage("zh-CN")
                        .excludeGlossary(glossary)
                        .needsTranslation(),
                "Chinese chat with single foreign word must be skipped");
        require(ChatMessageFilter.of("[151] ❂ [VIP] Ktriasia: 兄弟 can you help me with Kuudra")
                        .stripPrefix()
                        .targetLanguage("zh-CN")
                        .excludeGlossary(glossary)
                        .needsTranslation(),
                "Chinese chat with full English clause must still require translation");
        require(ChatMessageFilter.of("[151] ❂ [VIP] Ktriasia: 我需要 sell good book")
                        .stripPrefix()
                        .targetLanguage("zh-CN")
                        .excludeGlossary(glossary)
                        .needsTranslation(),
                "short lowercase common English words must not be masked by glossary");

        // 6. 纯英文玩家聊天 -> 需翻译；纯 URL/数字/指令与中文系统消息 -> 跳过
        require(ChatMessageFilter.of("[151] ❂ [VIP] Ktriasia: anyone selling hyperion?")
                        .stripPrefix()
                        .targetLanguage("zh-CN")
                        .excludeGlossary(glossary)
                        .needsTranslation(),
                "English player chat must require translation");
        require(ChatMessageFilter.of("Hyperion")
                        .stripPrefix()
                        .targetLanguage("zh-CN")
                        .excludeGlossary(glossary)
                        .needsTranslation(),
                "standalone English term without Chinese must still be translated");
        require(!ChatMessageFilter.of("https://hypixel.net 12345 /warp minecraft:diamond_sword")
                        .stripPrefix()
                        .targetLanguage("zh-CN")
                        .excludeGlossary(glossary)
                        .needsTranslation(),
                "URLs, numbers, commands, and resource IDs must be skipped");
        require(!ChatMessageFilter.of("/visit me")
                        .stripPrefix()
                        .targetLanguage("zh-CN")
                        .excludeGlossary(glossary)
                        .needsTranslation(),
                "standalone slash commands must be skipped");
        require(!ChatMessageFilter.of("[翻译失败] 请求超时")
                        .stripPrefix()
                        .targetLanguage("zh-CN")
                        .excludeGlossary(glossary)
                        .needsTranslation(),
                "Chinese system notice must be skipped");
        require(!ChatMessageFilter.of("[SkyHanni] 已完成扫描")
                        .stripPrefix()
                        .targetLanguage("zh-CN")
                        .excludeGlossary(glossary)
                        .needsTranslation(),
                "Chinese mod message must be skipped");

        // 7. NPC 前缀区分：playerChat=false，中英文判定准确
        ChatMessageParts npcEn = ChatMessageFilter.split("[NPC] Elle: Bring me sulfur!");
        require(!npcEn.playerChat() && "[NPC] Elle: ".equals(npcEn.prefix()),
                "NPC prefix must keep playerChat=false");
        require(ChatMessageFilter.of("[NPC] Elle: Bring me sulfur!")
                        .stripPrefix()
                        .targetLanguage("zh-CN")
                        .excludeGlossary(glossary)
                        .needsTranslation(),
                "English NPC line must require translation");
        require(!ChatMessageFilter.of("[NPC] Elle: 你好冒险者")
                        .stripPrefix()
                        .targetLanguage("zh-CN")
                        .excludeGlossary(glossary)
                        .needsTranslation(),
                "Chinese NPC line must be skipped");

        // 8. 目标语言为英文时的反向判断与 Prompt 兜底约束
        require(!ChatMessageFilter.of("[151] ❂ [VIP] Alice: hello team")
                        .stripPrefix()
                        .targetLanguage("en")
                        .needsTranslation(),
                "English chat with English target must be skipped");
        require(ChatMessageFilter.of("[151] ❂ [VIP] Alice: 你好")
                        .stripPrefix()
                        .targetLanguage("en")
                        .needsTranslation(),
                "Chinese chat with English target must require translation");
        String chatPrompt = TranslationUtil.buildSystemPrompt(false, "Chinese (Simplified)", "", Collections.emptyMap());
        require(chatPrompt.contains("already in Chinese (Simplified)") && chatPrompt.contains("completely untouched"),
                "chat system prompt must instruct model to keep target-language segments untouched");
    }

    private static void triggerBoundaryGuards() {
        AtomicBoolean ran = new AtomicBoolean(false);
        GlobalExceptionHandler.runSafe("test:runOk", () -> ran.set(true));
        require(ran.get(), "runSafe must execute action");

        AtomicBoolean fallbackRan = new AtomicBoolean(false);
        GlobalExceptionHandler.runSafe("test:runFail", () -> {
            throw new IllegalStateException("boom");
        }, () -> fallbackRan.set(true));
        require(fallbackRan.get(), "runSafe must invoke fallback on failure without throwing");

        require("ok".equals(GlobalExceptionHandler.callSafe("test:callOk", () -> "ok", "fallback")),
                "callSafe must return computed value on success");
        require("fallback".equals(GlobalExceptionHandler.callSafe("test:callFail", () -> {
            throw new RuntimeException("boom");
        }, "fallback")), "callSafe must return fallback on failure");

        AtomicInteger lazyCalls = new AtomicInteger();
        String okLazy = GlobalExceptionHandler.callSafeLazy("test:lazyOk", () -> "direct", () -> {
            lazyCalls.incrementAndGet();
            return "lazy";
        });
        require("direct".equals(okLazy) && lazyCalls.get() == 0,
                "callSafeLazy must not evaluate fallback supplier on success");
        String failLazy = GlobalExceptionHandler.callSafeLazy("test:lazyFail", () -> {
            throw new RuntimeException("boom");
        }, () -> {
            lazyCalls.incrementAndGet();
            return "lazy";
        });
        require("lazy".equals(failLazy) && lazyCalls.get() == 1,
                "callSafeLazy must evaluate fallback supplier on failure");

        require("A_ok".equals(GlobalExceptionHandler.callSafe("test:fnOk", s -> s + "_ok", "A", "fb")),
                "single-arg callSafe must forward argument and return result");
        require("fb".equals(GlobalExceptionHandler.callSafe("test:fnFail", (String s) -> {
            throw new Exception("boom");
        }, "A", "fb")), "single-arg callSafe must return fallback on checked exception");

        CompletableFuture<String> okFuture = GlobalExceptionHandler.asyncSafe(
                () -> CompletableFuture.completedFuture("done"));
        require("done".equals(okFuture.join()), "asyncSafe must pass through completed future");

        CompletableFuture<String> failedFuture = GlobalExceptionHandler.asyncSafe(() -> {
            throw new TranslationException(TranslationErrorType.AI_DISABLED, "disabled");
        });
        require(failedFuture.isCompletedExceptionally(), "asyncSafe must convert checked exception to failed future");
        try {
            failedFuture.join();
            throw new AssertionError("asyncSafe failed future must throw on join");
        } catch (CompletionException ce) {
            require(ce.getCause() instanceof TranslationException te
                            && te.getType() == TranslationErrorType.AI_DISABLED,
                    "asyncSafe must preserve original TranslationException cause");
        }

        CompletableFuture<String> nullFuture = GlobalExceptionHandler.asyncSafe(() -> null);
        require(nullFuture.isCompletedExceptionally(), "asyncSafe must guard null future return");

        ModConfig prev = ModConfig.INSTANCE;
        try {
            ModConfig cfg = new ModConfig();
            cfg.general.enabled = false;
            ModConfig.INSTANCE = cfg;
            CompletableFuture<String> disabledChat = ChatTrigger.onTranslateChatInput("测试");
            require(disabledChat.isCompletedExceptionally(),
                    "ChatTrigger must fail asynchronously when mod is disabled");

            cfg.general.enabled = true;
            cfg.general.translationSource = TranslationSource.TABLE_ONLY;
            CompletableFuture<String> noAiChat = ChatTrigger.onTranslateChatInput("测试");
            try {
                noAiChat.join();
                throw new AssertionError("ChatTrigger must reject AI_DISABLED");
            } catch (CompletionException ce) {
                require(ce.getCause() instanceof TranslationException te
                                && te.getType() == TranslationErrorType.AI_DISABLED,
                        "ChatTrigger must propagate AI_DISABLED through asyncSafe");
            }
        } finally {
            ModConfig.INSTANCE = prev;
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

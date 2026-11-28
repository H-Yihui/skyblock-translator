package com.npctranslator.config;

import com.npctranslator.LocalRules;
import com.npctranslator.PhraseMatcher;
import com.npctranslator.ShardPhraseMatcher;
import com.npctranslator.config.enums.ApiPreset;
import com.npctranslator.config.enums.ButtonPosition;
import com.npctranslator.config.enums.EnchantHintMode;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.config.enums.TranslationSource;
import com.npctranslator.engine.TranslationEngine;

import java.io.StringReader;
import java.util.List;

/** 配置分组迁移与内置规则加载回归入口；通过 Gradle configTest 执行，无需启动 Minecraft。 */
public final class ConfigAndRulesTest {
    public static void main(String[] args) {
        localRulesLoadCorrectly();
        legacyFlatJsonMigratesToSections();
        groupedJsonAndMissingSectionsParse();
        matchersWorkWithExternalizedRulesAndPatterns();
        System.out.println("ConfigAndRules behavioral checks passed (4 scenarios)");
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

        // 非法枚举值必须安全回退而不抛异常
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
                new String[]{"§7Grants §a+%s §c❤ Health.", "§7提供 §a+%s §c❤ 生命值。"}));
        String out = pm.translate("§7Grants §a+50 §c\uE010 Health.");
        require(out != null && out.contains("提供") && out.contains("50") && out.contains("\uE010"),
                "PhraseMatcher must normalize and restore PUA glyphs from LocalRules");

        ShardPhraseMatcher spm = new ShardPhraseMatcher(List.<String[]>of(
                new String[]{"Grants +%s ❤ Health.", "提供 +%s ❤ 生命值。"}), true);
        String shardOut = spm.translate("§7Grants §a+10 §c\uE010 Health.");
        require(shardOut != null && shardOut.contains("提供") && shardOut.contains("10") && shardOut.contains("\uE010"),
                "ShardPhraseMatcher must normalize and restore PUA glyphs from LocalRules");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

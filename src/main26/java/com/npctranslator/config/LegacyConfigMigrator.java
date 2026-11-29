package com.npctranslator.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.npctranslator.config.enums.ApiPreset;
import com.npctranslator.config.enums.ButtonPosition;
import com.npctranslator.config.enums.EnchantHintMode;
import com.npctranslator.config.enums.GeminiModel;
import com.npctranslator.config.enums.GroqModel;
import com.npctranslator.config.enums.MistralModel;
import com.npctranslator.config.enums.OpenRouterModel;
import com.npctranslator.config.enums.TranslationLanguage;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.config.enums.TranslationSource;
import com.npctranslator.config.enums.TtsEngine;
import com.npctranslator.config.enums.TtsMode;
import com.npctranslator.engine.TranslationEngine;

import java.util.Set;

/**
 * 旧版扁平 JSON 配置文件（所有字段直接放在根对象）向新版分组配置结构的无损迁移器。
 */
final class LegacyConfigMigrator {
    private static final Set<String> SECTION_KEYS = Set.of(
            "general", "api", "chat", "item", "hud", "tts", "chatBubble");

    private static final Set<String> LEGACY_KEYS = Set.of(
            "hasSeenWelcomeScreen", "enabled", "checkUpdates", "chatTranslationProvider",
            "enableGoogleItem", "enableGeminiItem", "enableGroqItem", "enableMistralItem",
            "enableOpenRouterItem", "autoFallbackOnLimit", "customPreset", "groqApiKey",
            "geminiApiKey", "mistralApiKey", "mistralModel", "openRouterApiKey",
            "openRouterModel", "groqModel", "geminiModel", "useGameLanguage",
            "targetLanguage", "chatInputTargetLanguage", "autoTranslateChat", "onlyTranslateNpcChat",
            "showTranslateButton", "buttonPosition", "autoTranslateItems", "autoTranslatePage",
            "collectMenuText", "rememberTranslatedItems", "customBaseUrl", "customApiKey",
            "customModel", "customTemperature", "customTimeoutSeconds", "concurrencyMode",
            "translationConcurrency", "timeoutBackoffMode", "timeoutRetries", "timeoutBackoffMillis",
            "enableCustomItem", "customPrompt", "useGlossary", "normalizeNumbers",
            "clearDictOnDisconnect", "autoItemProvider", "usePhrasebook", "fixedChatTranslation",
            "autoShowStoredChat", "translateSidebar", "translateHeldItemName", "translateWorldText",
            "translateModTooltips", "hudUseAI", "translationSource", "nameSubtitleMode",
            "enchantHintMode", "enableTts", "ttsMode", "ttsEngine", "ttsSpeed", "ttsPitch",
            "enableChatBubbles", "chatBubbleDuration", "chatBubbleNpcOnly", "chatBubbleMaxDistance");

    private LegacyConfigMigrator() {}

    /** 判断 JSON 对象是否为需要升级的旧版扁平格式（不含新分组键，且包含已知旧配置字段）。 */
    static boolean isLegacyFlatJson(JsonObject root) {
        if (root == null || root.isEmpty()) return false;
        for (String section : SECTION_KEYS) {
            if (root.has(section)) return false;
        }
        for (String key : root.keySet()) {
            if (LEGACY_KEYS.contains(key)) return true;
        }
        return false;
    }

    /** 将旧版扁平 JSON 对象逐字段映射到分组后的 {@link ModConfig}。 */
    static ModConfig fromFlatJson(JsonObject root) {
        ModConfig cfg = new ModConfig();
        if (root == null) return cfg;

        // general
        cfg.general.hasSeenWelcomeScreen = readBool(root, "hasSeenWelcomeScreen", cfg.general.hasSeenWelcomeScreen);
        cfg.general.enabled = readBool(root, "enabled", cfg.general.enabled);
        cfg.general.checkUpdates = readBool(root, "checkUpdates", cfg.general.checkUpdates);
        cfg.general.translationSource = readEnum(root, "translationSource", TranslationSource.class, cfg.general.translationSource);
        cfg.general.useGameLanguage = readBool(root, "useGameLanguage", cfg.general.useGameLanguage);
        cfg.general.targetLanguage = readEnum(root, "targetLanguage", TranslationLanguage.class, cfg.general.targetLanguage);
        cfg.general.collectMenuText = readBool(root, "collectMenuText", cfg.general.collectMenuText);

        // api
        cfg.api.preset = readEnum(root, "customPreset", ApiPreset.class, cfg.api.preset);
        cfg.api.baseUrl = readString(root, "customBaseUrl", cfg.api.baseUrl);
        cfg.api.apiKey = readString(root, "customApiKey", cfg.api.apiKey);
        cfg.api.model = readString(root, "customModel", cfg.api.model);
        cfg.api.temperature = readFloat(root, "customTemperature", cfg.api.temperature);
        cfg.api.timeoutSeconds = readInt(root, "customTimeoutSeconds", cfg.api.timeoutSeconds);
        cfg.api.customPrompt = readString(root, "customPrompt", cfg.api.customPrompt);
        cfg.api.useGlossary = readBool(root, "useGlossary", cfg.api.useGlossary);
        cfg.api.normalizeNumbers = readBool(root, "normalizeNumbers", cfg.api.normalizeNumbers);
        cfg.api.clearDictOnDisconnect = readBool(root, "clearDictOnDisconnect", cfg.api.clearDictOnDisconnect);
        cfg.api.concurrencyMode = readEnum(root, "concurrencyMode", TranslationEngine.ConcurrencyMode.class, cfg.api.concurrencyMode);
        cfg.api.concurrency = readInt(root, "translationConcurrency", cfg.api.concurrency);
        cfg.api.timeoutBackoffMode = readEnum(root, "timeoutBackoffMode", TranslationEngine.BackoffMode.class, cfg.api.timeoutBackoffMode);
        cfg.api.timeoutRetries = readInt(root, "timeoutRetries", cfg.api.timeoutRetries);
        cfg.api.timeoutBackoffMillis = readInt(root, "timeoutBackoffMillis", cfg.api.timeoutBackoffMillis);
        cfg.api.chatProvider = readEnum(root, "chatTranslationProvider", TranslationProvider.class, cfg.api.chatProvider);
        cfg.api.autoItemProvider = readEnum(root, "autoItemProvider", TranslationProvider.class, cfg.api.autoItemProvider);
        cfg.api.enableCustomItem = readBool(root, "enableCustomItem", cfg.api.enableCustomItem);
        cfg.api.enableGoogleItem = readBool(root, "enableGoogleItem", cfg.api.enableGoogleItem);
        cfg.api.enableGeminiItem = readBool(root, "enableGeminiItem", cfg.api.enableGeminiItem);
        cfg.api.enableGroqItem = readBool(root, "enableGroqItem", cfg.api.enableGroqItem);
        cfg.api.enableMistralItem = readBool(root, "enableMistralItem", cfg.api.enableMistralItem);
        cfg.api.enableOpenRouterItem = readBool(root, "enableOpenRouterItem", cfg.api.enableOpenRouterItem);
        cfg.api.autoFallbackOnLimit = readBool(root, "autoFallbackOnLimit", cfg.api.autoFallbackOnLimit);
        cfg.api.groqApiKey = readString(root, "groqApiKey", cfg.api.groqApiKey);
        cfg.api.groqModel = readEnum(root, "groqModel", GroqModel.class, cfg.api.groqModel);
        cfg.api.geminiApiKey = readString(root, "geminiApiKey", cfg.api.geminiApiKey);
        cfg.api.geminiModel = readEnum(root, "geminiModel", GeminiModel.class, cfg.api.geminiModel);
        cfg.api.mistralApiKey = readString(root, "mistralApiKey", cfg.api.mistralApiKey);
        cfg.api.mistralModel = readEnum(root, "mistralModel", MistralModel.class, cfg.api.mistralModel);
        cfg.api.openRouterApiKey = readString(root, "openRouterApiKey", cfg.api.openRouterApiKey);
        cfg.api.openRouterModel = readEnum(root, "openRouterModel", OpenRouterModel.class, cfg.api.openRouterModel);

        // chat
        cfg.chat.autoTranslate = readBool(root, "autoTranslateChat", cfg.chat.autoTranslate);
        cfg.chat.onlyTranslateNpc = readBool(root, "onlyTranslateNpcChat", cfg.chat.onlyTranslateNpc);
        cfg.chat.inputTargetLanguage = readEnum(root, "chatInputTargetLanguage", TranslationLanguage.class, cfg.chat.inputTargetLanguage);
        cfg.chat.showTranslateButton = readBool(root, "showTranslateButton", cfg.chat.showTranslateButton);
        cfg.chat.buttonPosition = readEnum(root, "buttonPosition", ButtonPosition.class, cfg.chat.buttonPosition);
        cfg.chat.fixedTranslation = readBool(root, "fixedChatTranslation", cfg.chat.fixedTranslation);
        cfg.chat.autoShowStored = readBool(root, "autoShowStoredChat", cfg.chat.autoShowStored);

        // item
        cfg.item.autoTranslate = readBool(root, "autoTranslateItems", cfg.item.autoTranslate);
        cfg.item.autoTranslatePage = readBool(root, "autoTranslatePage", cfg.item.autoTranslatePage);
        cfg.item.rememberTranslated = readBool(root, "rememberTranslatedItems", cfg.item.rememberTranslated);
        cfg.item.usePhrasebook = readBool(root, "usePhrasebook", cfg.item.usePhrasebook);
        cfg.item.translateModTooltips = readBool(root, "translateModTooltips", cfg.item.translateModTooltips);
        cfg.item.nameSubtitleMode = readEnum(root, "nameSubtitleMode", EnchantHintMode.class, cfg.item.nameSubtitleMode);
        cfg.item.enchantHintMode = readEnum(root, "enchantHintMode", EnchantHintMode.class, cfg.item.enchantHintMode);

        // hud
        cfg.hud.translateSidebar = readBool(root, "translateSidebar", cfg.hud.translateSidebar);
        cfg.hud.translateHeldItemName = readBool(root, "translateHeldItemName", cfg.hud.translateHeldItemName);
        cfg.hud.translateWorldText = readBool(root, "translateWorldText", cfg.hud.translateWorldText);
        cfg.hud.useAi = readBool(root, "hudUseAI", cfg.hud.useAi);

        // tts
        cfg.tts.enabled = readBool(root, "enableTts", cfg.tts.enabled);
        cfg.tts.mode = readEnum(root, "ttsMode", TtsMode.class, cfg.tts.mode);
        cfg.tts.engine = readEnum(root, "ttsEngine", TtsEngine.class, cfg.tts.engine);
        cfg.tts.speed = readFloat(root, "ttsSpeed", cfg.tts.speed);
        cfg.tts.pitch = readFloat(root, "ttsPitch", cfg.tts.pitch);

        // chatBubble
        cfg.chatBubble.enabled = readBool(root, "enableChatBubbles", cfg.chatBubble.enabled);
        cfg.chatBubble.duration = readInt(root, "chatBubbleDuration", cfg.chatBubble.duration);
        cfg.chatBubble.npcOnly = readBool(root, "chatBubbleNpcOnly", cfg.chatBubble.npcOnly);
        cfg.chatBubble.maxDistance = readInt(root, "chatBubbleMaxDistance", cfg.chatBubble.maxDistance);

        cfg.validate();
        return cfg;
    }

    private static boolean readBool(JsonObject obj, String key, boolean fallback) {
        JsonElement el = obj.get(key);
        if (el instanceof JsonPrimitive p && p.isBoolean()) {
            return p.getAsBoolean();
        }
        return fallback;
    }

    private static int readInt(JsonObject obj, String key, int fallback) {
        JsonElement el = obj.get(key);
        if (el instanceof JsonPrimitive p && p.isNumber()) {
            return p.getAsInt();
        }
        return fallback;
    }

    private static float readFloat(JsonObject obj, String key, float fallback) {
        JsonElement el = obj.get(key);
        if (el instanceof JsonPrimitive p && p.isNumber()) {
            return p.getAsFloat();
        }
        return fallback;
    }

    private static String readString(JsonObject obj, String key, String fallback) {
        JsonElement el = obj.get(key);
        if (el instanceof JsonPrimitive p && p.isString()) {
            return p.getAsString();
        }
        return fallback;
    }

    private static <E extends Enum<E>> E readEnum(JsonObject obj, String key, Class<E> enumType, E fallback) {
        JsonElement el = obj.get(key);
        if (el instanceof JsonPrimitive p && p.isString()) {
            try {
                return Enum.valueOf(enumType, p.getAsString().trim());
            } catch (IllegalArgumentException ignored) {
                return fallback;
            }
        }
        return fallback;
    }
}

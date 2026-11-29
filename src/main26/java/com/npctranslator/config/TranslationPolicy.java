package com.npctranslator.config;

import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.config.enums.TranslationSource;
import net.minecraft.client.Minecraft;

import java.util.Map;

/**
 * 模组译文来源门禁、语言代码归一化及引擎可用性判断策略。
 * 放在 {@code config} 包内且仅依赖配置与轻量客户端选项，避免业务域之间产生循环依赖。
 */
public final class TranslationPolicy {
    private static final Map<String, String> LOCALE_MAP = Map.ofEntries(
            Map.entry("zh_cn", "zh-CN"), Map.entry("zh_hans", "zh-CN"),
            Map.entry("zh_tw", "zh-TW"), Map.entry("zh_hk", "zh-TW"), Map.entry("zh_hant", "zh-TW"),
            Map.entry("pt_br", "pt-BR"), Map.entry("pt_pt", "pt"),
            Map.entry("he_il", "he"), Map.entry("fil_ph", "tl"), Map.entry("tl_ph", "tl"),
            Map.entry("brb", "nl"), Map.entry("vls_be", "nl"), Map.entry("zea_nl", "nl"), Map.entry("li_li", "nl"),
            Map.entry("bar_at", "de"), Map.entry("gsw_ch", "de"), Map.entry("nds_de", "de"),
            Map.entry("ksh_de", "de"), Map.entry("pfl_de", "de"),
            Map.entry("szl_pl", "pl"), Map.entry("csb_pl", "pl"),
            Map.entry("vec_it", "it"), Map.entry("lmo_it", "it"), Map.entry("scn_it", "it"),
            Map.entry("nap_it", "it"), Map.entry("fur_it", "it"), Map.entry("pms_it", "it"),
            Map.entry("ast_es", "es"), Map.entry("an_es", "es"), Map.entry("ext_es", "es"),
            Map.entry("val_es", "ca"), Map.entry("sr_sp", "sr"), Map.entry("az_az", "az"),
            Map.entry("mt_mt", "mt"), Map.entry("nb_no", "no"), Map.entry("nn_no", "no"));
    private static volatile TranslationSource dataSource = null;

    private TranslationPolicy() {}

    /** 当前配置的译文来源模式（空配置时默认仅使用人工校对表）。 */
    public static TranslationSource source() {
        ModConfig c = ModConfig.INSTANCE;
        return c == null || c.general.translationSource == null ? TranslationSource.TABLE_ONLY : c.general.translationSource;
    }

    /** 最近一次加载内置数据时使用的译文来源配置。 */
    public static TranslationSource loadedSource() {
        return dataSource != null ? dataSource : source();
    }

    /** 记录当前已加载语料所对应的译文来源，供设置界面检查是否需要热重载语料。 */
    public static void markDataSourceLoaded() {
        dataSource = source();
    }

    /** 是否允许使用 SkyBlockZH 社区语料及额外的本地规则。 */
    public static boolean corpusAllowed() {
        return source() != TranslationSource.TABLE_ONLY;
    }

    /** 仅当译文来源选择“校对表 + 社区语料 + AI”时才允许使用 AI 翻译（及其保存的译文）。 */
    public static boolean aiAllowed() {
        return source() == TranslationSource.FULL;
    }

    /** 模组总开关是否开启。 */
    public static boolean isEnabled() {
        ModConfig c = ModConfig.INSTANCE;
        return c != null && c.general.enabled;
    }

    /** 是否开启了原文采集。 */
    public static boolean collectEnabled() {
        ModConfig c = ModConfig.INSTANCE;
        return c == null || c.general.collectMenuText;
    }

    /** 自定义 OpenAI 兼容接口是否已填写基础地址与模型名称。 */
    public static boolean isCustomConfigured() {
        ModConfig c = ModConfig.INSTANCE;
        return c != null && !isBlank(c.api.baseUrl) && !isBlank(c.api.model);
    }

    /** 检查指定服务商是否已具备可发起请求的基本凭证或配置。 */
    public static boolean isProviderUsable(TranslationProvider p) {
        ModConfig c = ModConfig.INSTANCE;
        if (p == null || c == null) return false;
        return switch (p) {
            case GOOGLE -> true;
            case GEMINI -> !isBlank(c.api.geminiApiKey);
            case GROQ -> !isBlank(c.api.groqApiKey);
            case MISTRAL -> !isBlank(c.api.mistralApiKey);
            case OPENROUTER -> !isBlank(c.api.openRouterApiKey);
            case CUSTOM -> !isBlank(c.api.baseUrl) && !isBlank(c.api.model);
        };
    }

    /** 检查指定服务商的物品提示框开关是否处于启用状态。 */
    public static boolean isItemProviderEnabled(TranslationProvider p) {
        ModConfig c = ModConfig.INSTANCE;
        if (p == null || c == null) return false;
        return switch (p) {
            case GOOGLE -> c.api.enableGoogleItem;
            case GEMINI -> c.api.enableGeminiItem;
            case GROQ -> c.api.enableGroqItem;
            case MISTRAL -> c.api.enableMistralItem;
            case OPENROUTER -> c.api.enableOpenRouterItem;
            case CUSTOM -> c.api.enableCustomItem;
        };
    }

    /** 解析整页翻译应选用的服务商，不可用时返回 null。 */
    public static TranslationProvider pageProvider() {
        ModConfig c = ModConfig.INSTANCE;
        if (c == null) return null;
        if (c.api.enableCustomItem && isCustomConfigured()) return TranslationProvider.CUSTOM;
        TranslationProvider p = c.api.autoItemProvider != null ? c.api.autoItemProvider : TranslationProvider.CUSTOM;
        return isProviderUsable(p) ? p : null;
    }

    /** 获取当前有效目标语言代码（结合游戏客户端语言与区域方言回退）。 */
    public static String getEffectiveLanguageCode() {
        ModConfig c = ModConfig.INSTANCE;
        if (c == null) return "zh-CN";
        if (!c.general.useGameLanguage) {
            return c.general.targetLanguage.code;
        }
        return normalizeClientLocale(clientLanguage());
    }

    /** 按目标语言代码生成与提示词模板对齐的语言描述文本。 */
    public static String targetLanguageName(String langCode) {
        ModConfig c = ModConfig.INSTANCE;
        if (c == null) return "Chinese (Simplified)";
        return c.general.useGameLanguage
                ? ("the language for locale code: " + langCode)
                : c.general.targetLanguage.englishName;
    }

    /** 读取 Minecraft 客户端当前设置的语言编码。 */
    public static String clientLanguage() {
        Minecraft client = Minecraft.getInstance();
        return (client != null && client.options != null) ? client.options.languageCode : "en_us";
    }

    private static String normalizeClientLocale(String rawLang) {
        if (rawLang == null || rawLang.trim().isEmpty()) return "tr";
        String userLang = rawLang.toLowerCase().trim();
        String mapped = LOCALE_MAP.get(userLang);
        if (mapped != null) return mapped;
        return userLang.contains("_") ? userLang.split("_")[0] : userLang;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}

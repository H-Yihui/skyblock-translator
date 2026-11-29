package com.npctranslator.config.section;

import com.npctranslator.service.lexicon.LocalRules;
import com.npctranslator.config.enums.ApiPreset;
import com.npctranslator.config.enums.GeminiModel;
import com.npctranslator.config.enums.GroqModel;
import com.npctranslator.config.enums.MistralModel;
import com.npctranslator.config.enums.OpenRouterModel;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.engine.TranslationEngine;

/** AI 接口与全局请求调度配置。 */
public class ApiConfig {
    /** 中文增强版：自定义 API 的服务商预设（选中后自动填充地址与推荐模型）。 */
    public ApiPreset preset = ApiPreset.CUSTOM;
    /** OpenAI 兼容接口地址，例如 https://api.deepseek.com/v1。 */
    public String baseUrl = "";
    public String apiKey = "";
    public String model = "";
    /** 小于 0 表示不发送 temperature 参数（部分推理模型要求不传此参数）。 */
    public float temperature = 0.3f;
    public int timeoutSeconds = 60;
    /** 附加到所有 AI 服务商系统 Prompt 末尾的额外上下文。 */
    public String customPrompt = LocalRules.DEFAULT_CUSTOM_PROMPT;
    /** 将 config/npcTranslator/glossary.json 中命中的术语注入 Prompt。 */
    public boolean useGlossary = true;
    /** 缓存与翻译前将动态数字替换为 {0}、{1}... 占位符。 */
    public boolean normalizeNumbers = true;
    /** 原模组会在每次断线时清空词典；现改为可选开关。 */
    public boolean clearDictOnDisconnect = false;

    public TranslationEngine.ConcurrencyMode concurrencyMode = TranslationEngine.ConcurrencyMode.FIXED;
    public int concurrency = 3;
    public TranslationEngine.BackoffMode timeoutBackoffMode = TranslationEngine.BackoffMode.FIXED;
    public int timeoutRetries = 2;
    public int timeoutBackoffMillis = 2000;

    public TranslationProvider chatProvider = TranslationProvider.CUSTOM;
    /** “自动翻译物品”使用的服务商（原版硬编码为 Google）。 */
    public TranslationProvider autoItemProvider = TranslationProvider.CUSTOM;
    public boolean enableCustomItem = true;
    public boolean enableGoogleItem = false;
    public boolean enableGeminiItem = false;
    public boolean enableGroqItem = false;
    public boolean enableMistralItem = false;
    public boolean enableOpenRouterItem = false;
    public boolean autoFallbackOnLimit = false;

    public String groqApiKey = "";
    public GroqModel groqModel = GroqModel.LLAMA_3_3_70B;
    public String geminiApiKey = "";
    public GeminiModel geminiModel = GeminiModel.GEMINI_2_5_FLASH;
    public String mistralApiKey = "";
    public MistralModel mistralModel = MistralModel.MISTRAL_LARGE_2512;
    public String openRouterApiKey = "";
    public OpenRouterModel openRouterModel = OpenRouterModel.OPENROUTER_FREE;

    /** 校验并归一化 API、服务商与全局并发调度参数。 */
    public void validate() {
        enforceChineseEditionProviders();
        normalizeCustomEndpointFields();
        normalizeLegacyProviderFields();
        clampEngineSchedulingFields();
    }

    /** 中文增强版：仅使用国内能直连的自定义（OpenAI 兼容）接口；保留字段用于兼容旧版反序列化。 */
    private void enforceChineseEditionProviders() {
        chatProvider = TranslationProvider.CUSTOM;
        autoItemProvider = TranslationProvider.CUSTOM;
        enableGoogleItem = false;
        enableGeminiItem = false;
        enableGroqItem = false;
        enableMistralItem = false;
        enableOpenRouterItem = false;
        autoFallbackOnLimit = false;
        enableCustomItem = true;
    }

    private void normalizeCustomEndpointFields() {
        if (preset == null) preset = ApiPreset.CUSTOM;
        if (baseUrl == null) baseUrl = "";
        if (apiKey == null) apiKey = "";
        if (model == null) model = "";
        if (customPrompt == null) customPrompt = LocalRules.DEFAULT_CUSTOM_PROMPT;
        if (timeoutSeconds < 5) timeoutSeconds = 60;
    }

    private void normalizeLegacyProviderFields() {
        if (groqApiKey == null) groqApiKey = "";
        if (geminiApiKey == null) geminiApiKey = "";
        if (mistralApiKey == null) mistralApiKey = "";
        if (openRouterApiKey == null) openRouterApiKey = "";
        if (groqModel == null) groqModel = GroqModel.LLAMA_3_3_70B;
        if (geminiModel == null) geminiModel = GeminiModel.GEMINI_2_5_FLASH;
        if (mistralModel == null) mistralModel = MistralModel.MISTRAL_LARGE_2512;
        if (openRouterModel == null) openRouterModel = OpenRouterModel.OPENROUTER_FREE;
    }

    private void clampEngineSchedulingFields() {
        if (concurrencyMode == null) concurrencyMode = TranslationEngine.ConcurrencyMode.FIXED;
        if (timeoutBackoffMode == null) timeoutBackoffMode = TranslationEngine.BackoffMode.FIXED;
        concurrency = Math.max(1, Math.min(32, concurrency));
        timeoutRetries = Math.max(0, Math.min(5, timeoutRetries));
        timeoutBackoffMillis = Math.max(100, Math.min(60000, timeoutBackoffMillis));
    }
}

package com.npctranslator.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.npctranslator.engine.TranslationEngine;
import net.fabricmc.loader.api.FabricLoader;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;

public class ModConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final File FILE = new File(FabricLoader.getInstance().getConfigDir().toFile(), "npc_translator.json");
    
    public static ModConfig INSTANCE = new ModConfig();

    public static void load() {
        if (FILE.exists()) {
            try (FileReader reader = new FileReader(FILE)) {
                INSTANCE = GSON.fromJson(reader, ModConfig.class);
                if (INSTANCE == null) {
                    INSTANCE = new ModConfig();
                } else {
                    INSTANCE.validate();
                }
            } catch (Exception e) {
                e.printStackTrace();
                INSTANCE = new ModConfig();
            }
        }
    }

    public void validate() {
        // 中文增强版：只用国内能直连的自定义（OpenAI 兼容）接口；Google / Gemini / Groq / Mistral / OpenRouter 不再使用
        chatTranslationProvider = TranslationProvider.CUSTOM;
        autoItemProvider = TranslationProvider.CUSTOM;
        enableGoogleItem = false;
        enableGeminiItem = false;
        enableGroqItem = false;
        enableMistralItem = false;
        enableOpenRouterItem = false;
        enableCustomItem = true;
        autoFallbackOnLimit = false;
        if (customPreset == null) customPreset = ApiPreset.CUSTOM;
        if (translationSource == null) translationSource = TranslationSource.TABLE_ONLY;
        if (nameSubtitleMode == null) nameSubtitleMode = EnchantHintMode.ALWAYS;
        if (mistralModel == null) mistralModel = MistralModel.MISTRAL_LARGE_2512;
        if (openRouterModel == null) openRouterModel = OpenRouterModel.OPENROUTER_FREE;
        if (groqModel == null) groqModel = GroqModel.LLAMA_3_3_70B;
        if (geminiModel == null) geminiModel = GeminiModel.GEMINI_2_5_FLASH;
        if (targetLanguage == null) targetLanguage = TranslationLanguage.TURKISH;
        if (chatInputTargetLanguage == null) chatInputTargetLanguage = TranslationLanguage.ENGLISH;
        if (ttsMode == null) ttsMode = TtsMode.NPC_ONLY;
        if (ttsEngine == null) ttsEngine = TtsEngine.GOOGLE_TTS;
        if (ttsSpeed <= 0.1f) ttsSpeed = 1.0f;
        if (ttsPitch <= 0.1f) ttsPitch = 1.0f;
        if (buttonPosition == null) buttonPosition = ButtonPosition.START;
        if (chatBubbleDuration <= 0) chatBubbleDuration = 6;
        if (chatBubbleMaxDistance <= 0) chatBubbleMaxDistance = 16;
        if (customBaseUrl == null) customBaseUrl = "";
        if (customApiKey == null) customApiKey = "";
        if (customModel == null) customModel = "";
        if (customPrompt == null) customPrompt = DEFAULT_CUSTOM_PROMPT;
        if (customTimeoutSeconds < 5) customTimeoutSeconds = 60;
        if (concurrencyMode == null) concurrencyMode = TranslationEngine.ConcurrencyMode.FIXED;
        if (timeoutBackoffMode == null) timeoutBackoffMode = TranslationEngine.BackoffMode.FIXED;
        translationConcurrency = Math.max(1, Math.min(32, translationConcurrency));
        timeoutRetries = Math.max(0, Math.min(5, timeoutRetries));
        timeoutBackoffMillis = Math.max(100, Math.min(60000, timeoutBackoffMillis));
    }

    public static void save() {
        if (INSTANCE != null) {
            INSTANCE.validate();
        }
        try (FileWriter writer = new FileWriter(FILE)) {
            GSON.toJson(INSTANCE, writer);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public boolean hasSeenWelcomeScreen = false;

    public boolean enabled = true;
    /** 中文增强版：进服时检查 GitHub 上有没有新版本 */
    public boolean checkUpdates = true;
    public TranslationProvider chatTranslationProvider = TranslationProvider.CUSTOM;
    public boolean enableGoogleItem = false;
    public boolean enableGeminiItem = false;
    public boolean enableGroqItem = false;
    public boolean enableMistralItem = false;
    public boolean enableOpenRouterItem = false;
    public boolean autoFallbackOnLimit = false;
    /** 中文增强版：自定义 API 的服务商预设（选了会自动填 Base URL 和模型名） */
    public ApiPreset customPreset = ApiPreset.CUSTOM;
    public String groqApiKey = "";
    public String geminiApiKey = "";
    
    public String mistralApiKey = "";
    public MistralModel mistralModel = MistralModel.MISTRAL_LARGE_2512;
    
    public String openRouterApiKey = "";
    public OpenRouterModel openRouterModel = OpenRouterModel.OPENROUTER_FREE;
    public GroqModel groqModel = GroqModel.LLAMA_3_3_70B;
    public GeminiModel geminiModel = GeminiModel.GEMINI_2_5_FLASH;
    public boolean useGameLanguage = true;
    public TranslationLanguage targetLanguage = TranslationLanguage.TURKISH;
    /** Target language used when three trailing spaces translate the current chat input. */
    public TranslationLanguage chatInputTargetLanguage = TranslationLanguage.ENGLISH;
    public boolean autoTranslateChat = false;
    public boolean onlyTranslateNpcChat = true;
    public boolean showTranslateButton = true;
    public ButtonPosition buttonPosition = ButtonPosition.START;
    public boolean autoTranslateItems = false;
    /** 中文增强版：打开菜单时在后台把整页物品一次翻完 */
    public boolean autoTranslatePage = false;
    /** 中文增强版：把打开过的菜单文字记录到 config/npc_translator_menu_text.tsv，用来补术语表 */
    public boolean collectMenuText = true;
    /** Items you translated once are shown translated again automatically (e.g. after reopening a menu). */
    public boolean rememberTranslatedItems = true;

    // ── 中文增强版新增 ─────────────────────────────────────────────
    public static final String DEFAULT_CUSTOM_PROMPT =
            "The text comes from Hypixel SkyBlock, a Minecraft MMORPG server. "
          + "Translate naturally for players. Keep SkyBlock proper nouns consistent: item names, reforges, enchantments, "
          + "pets, mobs, bosses, slayers, dungeons floors, NPC names, locations, collections and skill names. "
          + "If you are not sure about the standard translation of such a proper noun, keep the original English name. "
          + "Keep stat names short (e.g. Strength, Crit Damage, Mana) in their common community translation.";

    /** OpenAI-compatible endpoint, e.g. https://api.deepseek.com/v1 */
    public String customBaseUrl = "";
    public String customApiKey = "";
    public String customModel = "";
    /** < 0 means "do not send temperature" (needed for some reasoning models). */
    public float customTemperature = 0.3f;
    public int customTimeoutSeconds = 60;
    public TranslationEngine.ConcurrencyMode concurrencyMode = TranslationEngine.ConcurrencyMode.FIXED;
    public int translationConcurrency = 3;
    public TranslationEngine.BackoffMode timeoutBackoffMode = TranslationEngine.BackoffMode.FIXED;
    public int timeoutRetries = 2;
    public int timeoutBackoffMillis = 2000;
    public boolean enableCustomItem = true;

    /** Extra context appended to the system prompt of every AI provider. */
    public String customPrompt = DEFAULT_CUSTOM_PROMPT;
    /** Inject matching entries of config/npc_translator_glossary.json into the prompt. */
    public boolean useGlossary = true;
    /** Replace numbers with {0},{1}.. before caching/translating. */
    public boolean normalizeNumbers = true;
    /** Original mod deleted the dictionary on every disconnect; now opt-in. */
    public boolean clearDictOnDisconnect = false;
    /** Provider used by "auto translate items" (original was hardcoded to Google). */
    public TranslationProvider autoItemProvider = TranslationProvider.CUSTOM;

    /** Fixed translations from config/npc_translator_phrasebook.json (no API call). */
    public boolean usePhrasebook = true;
    /** Replace chat system messages / NPC lines that have a fixed translation. */
    public boolean fixedChatTranslation = true;
    /** Chat messages whose translation is already stored in the dictionary are shown translated automatically. */
    public boolean autoShowStoredChat = true;
    /** Translate the scoreboard sidebar. */
    public boolean translateSidebar = true;
    /** Translate the item name shown above the hotbar when switching items. */
    public boolean translateHeldItemName = true;
    /** Translate floating text in the world: NPC names/subtitles, holograms, text displays. */
    public boolean translateWorldText = true;
    /** Translate lines other mods add to tooltips (prices etc.) and widget/button tooltips. */
    public boolean translateModTooltips = true;
    /** Grey subtitle per enchantment ("中文名 English - function") under item tooltips. */
    public EnchantHintMode enchantHintMode = EnchantHintMode.SHIFT;
    /** 译文来源：仅校对表 / 校对表 + 社区语料 / 再加 AI */
    public TranslationSource translationSource = TranslationSource.TABLE_ONLY;
    /** 物品名下方显示英文原名与社区别称 */
    public EnchantHintMode nameSubtitleMode = EnchantHintMode.ALWAYS;
    /** Let sidebar lines / item names without a known translation be sent to the AI (auto-translate provider). */
    public boolean hudUseAI = true;

    /** 中文增强版：译文从哪里来 */
    public enum TranslationSource {
        TABLE_ONLY("npctranslator.config.source.table"),
        TABLE_AND_CORPUS("npctranslator.config.source.table_corpus"),
        FULL("npctranslator.config.source.full");

        public final String key;

        TranslationSource(String key) {
            this.key = key;
        }
    }

    public enum EnchantHintMode {
        OFF("npctranslator.config.enchant_hint.off"),
        SHIFT("npctranslator.config.enchant_hint.shift"),
        ALWAYS("npctranslator.config.enchant_hint.always");

        public final String key;

        EnchantHintMode(String key) {
            this.key = key;
        }
    }

    public enum ButtonPosition {
        START("npctranslator.config.button_position.start"),
        END("npctranslator.config.button_position.end");

        public final String key;

        ButtonPosition(String key) {
            this.key = key;
        }

        @Override
        public String toString() {
            return key;
        }
    }

    public boolean enableTts = false;
    public TtsMode ttsMode = TtsMode.NPC_ONLY;
    public TtsEngine ttsEngine = TtsEngine.GOOGLE_TTS;
    public float ttsSpeed = 1.0f;
    public float ttsPitch = 1.0f;

    // Chat Bubbles (Sohbet Balonları)
    public boolean enableChatBubbles = true;
    public int chatBubbleDuration = 6;
    public boolean chatBubbleNpcOnly = true;
    public int chatBubbleMaxDistance = 16;

    public enum TtsMode {
        NPC_ONLY("npctranslator.config.tts.mode.npc_only"),
        ALL_CHAT("npctranslator.config.tts.mode.all_chat"),
        TRANSLATED_ONLY("npctranslator.config.tts.mode.translated_only");

        public final String key;

        TtsMode(String key) {
            this.key = key;
        }

        @Override
        public String toString() {
            return key;
        }
    }

    public enum TtsEngine {
        GOOGLE_TTS("npctranslator.config.tts.engine.google");

        public final String key;

        TtsEngine(String key) {
            this.key = key;
        }

        @Override
        public String toString() {
            return key;
        }
    }


    /** 国内能直连的 OpenAI 兼容服务商。模型名会随服务商更新，以服务商文档为准。 */
    public enum ApiPreset {
        DEEPSEEK("DeepSeek 深度求索", "https://api.deepseek.com/v1", "deepseek-flash", "https://platform.deepseek.com/api_keys"),
        QWEN("阿里云百炼（通义千问）", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus", "https://bailian.console.aliyun.com/"),
        ZHIPU("智谱 GLM", "https://open.bigmodel.cn/api/paas/v4", "glm-5.3", "https://bigmodel.cn/"),
        KIMI("Kimi 月之暗面", "https://api.moonshot.cn/v1", "kimi-k2.6", "https://platform.moonshot.cn/"),
        SILICONFLOW("硅基流动", "https://api.siliconflow.cn/v1", "deepseek-ai/DeepSeek-V3", "https://cloud.siliconflow.cn/"),
        VOLCENGINE("火山方舟（豆包）", "https://ark.cn-beijing.volces.com/api/v3", "", "https://console.volcengine.com/ark"),
        CUSTOM("其他 / 中转站（手动填写）", "", "", "");

        public final String displayName, baseUrl, model, keyPage;

        ApiPreset(String displayName, String baseUrl, String model, String keyPage) {
            this.displayName = displayName;
            this.baseUrl = baseUrl;
            this.model = model;
            this.keyPage = keyPage;
        }

        @Override
        public String toString() { return displayName; }
    }

    public enum TranslationProvider {
        GOOGLE("Google Translate"),
        GEMINI("Gemini AI"),
        GROQ("Groq AI"),
        MISTRAL("Mistral AI"),
        OPENROUTER("OpenRouter AI"),
        CUSTOM("Custom API (OpenAI-compatible)");

        public final String displayName;

        TranslationProvider(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public enum GroqModel {
        LLAMA_3_3_70B("llama-3.3-70b-versatile", "Llama 3.3 70B", "30 RPM | 1K/day | Balanced & Powerful | Recommended"),
        LLAMA_3_1_8B("llama-3.1-8b-instant", "Llama 3.1 8B", "30 RPM | 14.4K/day | Fastest | High Volume"),
        LLAMA_4_SCOUT("meta-llama/llama-4-scout-17b-16e-instruct", "Llama 4 Scout 17B", "30 RPM | 1K/day | Latest Llama 4"),
        QWEN3_32B("qwen/qwen3-32b", "Qwen3 32B ⭐", "60 RPM | 1K/day | Highest RPM | Multilingual"),
        QWEN3_6_27B("qwen/qwen3.6-27b", "Qwen3.6 27B", "30 RPM | 1K/day | Latest Qwen3"),
        GPT_OSS_120B("openai/gpt-oss-120b", "GPT OSS 120B", "30 RPM | 1K/day | Largest OSS model"),
        GPT_OSS_20B("openai/gpt-oss-20b", "GPT OSS 20B", "30 RPM | 1K/day | OpenAI Open-Weight"),
        COMPOUND("groq/compound", "Groq Compound", "30 RPM | 250/day | 70K TPM | No token limit"),
        COMPOUND_MINI("groq/compound-mini", "Groq Compound Mini", "30 RPM | 250/day | 70K TPM | Fast"),
        ALLAM_2_7B("allam-2-7b", "Allam 2 7B", "30 RPM | 7K/day | Multilingual Arabic Focus");

        public final String modelId;
        public final String displayName;
        public final String description;

        GroqModel(String modelId, String displayName, String description) {
            this.modelId = modelId;
            this.displayName = displayName;
            this.description = description;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public enum GeminiModel {
        GEMINI_2_5_FLASH("gemini-2.5-flash", "Gemini 2.5 Flash", "Fast & Smart | Reasoning | Recommended"),
        GEMINI_2_5_PRO("gemini-2.5-pro", "Gemini 2.5 Pro", "Most Powerful | Reasoning | Slower"),
        GEMINI_2_0_FLASH("gemini-2.0-flash", "Gemini 2.0 Flash", "Fast & Versatile | Stable"),
        GEMINI_2_0_FLASH_001("gemini-2.0-flash-001", "Gemini 2.0 Flash 001", "Stable 001 | Production Ready"),
        GEMINI_2_0_FLASH_LITE("gemini-2.0-flash-lite", "Gemini 2.0 Flash-Lite ∞", "Unlimited RPM | Lightest | Ideal for Free Tier"),
        GEMINI_2_0_PRO_EXP("gemini-2.0-pro-exp-02-05", "Gemini 2.0 Pro Exp", "Experimental Pro | High Quality"),
        GEMINI_2_0_FLASH_THINKING("gemini-2.0-flash-thinking-exp-01-21", "Gemini 2.0 Flash Thinking", "Experimental Flash Thinking");

        public final String modelId;
        public final String displayName;
        public final String description;

        GeminiModel(String modelId, String displayName, String description) {
            this.modelId = modelId;
            this.displayName = displayName;
            this.description = description;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public enum MistralModel {
        MISTRAL_LARGE_2512("mistral-large-2512", "Mistral Large 2512", "Smartest model | Free tier (low TPS)"),
        MISTRAL_MEDIUM_LATEST("mistral-medium-latest", "Mistral Medium Latest", "Balanced model | Free tier"),
        MISTRAL_SMALL_2603("mistral-small-2603", "Mistral Small 2603", "Fast and effective | Free tier"),
        OPEN_MISTRAL_NEMO("open-mistral-nemo", "Open Mistral Nemo", "Open source model | Free tier"),
        MINISTRAL_3B_2512("ministral-3b-2512", "Ministral 3B 2512", "Ultra fast model | High TPS limit"),
        MINISTRAL_8B_2512("ministral-8b-2512", "Ministral 8B 2512", "Fast small model | High TPS limit"),
        MINISTRAL_14B_2512("ministral-14b-2512", "Ministral 14B 2512", "Medium model"),
        CODESTRAL_2508("codestral-2508", "Codestral 2508", "Code focused model"),
        MAGISTRAL_MEDIUM_2509("magistral-medium-2509", "Magistral Medium 2509", "Magistral model"),
        MAGISTRAL_SMALL_2509("magistral-small-2509", "Magistral Small 2509", "Magistral small model"),
        DEVSTRAL_2512("devstral-2512", "Devstral 2512", "Developer model"),
        LABS_LEANSTRAL_1_5_1("labs-leanstral-1-5-1", "Labs Leanstral", "Experimental model");

        public final String modelId;
        public final String displayName;
        public final String description;

        MistralModel(String modelId, String displayName, String description) {
            this.modelId = modelId;
            this.displayName = displayName;
            this.description = description;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public enum OpenRouterModel {
        OPENROUTER_FREE("openrouter/free", "OpenRouter Auto (Free)", "Free | Auto selects available model"),
        NEMOTRON_3_ULTRA("nvidia/nemotron-3-ultra-550b-a55b:free", "Nemotron 3 Ultra 550B", "Free | NVIDIA huge model"),
        NEMOTRON_3_SUPER("nvidia/nemotron-3-super-120b-a12b:free", "Nemotron 3 Super 120B", "Free | NVIDIA powerful model"),
        NEMOTRON_3_NANO("nvidia/nemotron-3-nano-30b-a3b:free", "Nemotron 3 Nano 30B", "Free | NVIDIA fast model"),
        NEMOTRON_3_NANO_OMNI("nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free", "Nemotron 3 Nano Omni", "Free | Reasoning model"),
        NEMOTRON_NANO_12B_VL("nvidia/nemotron-nano-12b-v2-vl:free", "Nemotron Nano 12B VL", "Free"),
        NEMOTRON_NANO_9B("nvidia/nemotron-nano-9b-v2:free", "Nemotron Nano 9B", "Free"),
        NEMOTRON_3_5_SAFETY("nvidia/nemotron-3.5-content-safety:free", "Nemotron 3.5 Safety", "Free"),
        LAGUNA_M1("poolside/laguna-m1:free", "Laguna M1", "Free | Poolside model"),
        LAGUNA_XS_2("poolside/laguna-xs-2:free", "Laguna XS 2", "Free"),
        LAGUNA_XS_2_1("poolside/laguna-xs-2.1:free", "Laguna XS 2.1", "Free"),
        NORTH_MINI("cohere/north-mini:free", "Cohere North Mini", "Free | Cohere fast model"),
        GPT_OSS_120B("openai/gpt-oss-120b:free", "GPT OSS 120B", "Free"),
        GPT_OSS_20B("openai/gpt-oss-20b:free", "GPT OSS 20B", "Free"),
        GEMMA_4_31B("google/gemma-4-31b-it:free", "Gemma 4 31B IT", "Free | Google Gemma"),
        GEMMA_4_26B("google/gemma-4-26b-a4b-it:free", "Gemma 4 26B", "Free"),
        LFM_2_5_THINKING("liquid/lfm-2.5-1.2b-thinking:free", "Liquid LFM 2.5 Thinking", "Free"),
        LFM_2_5_1_2B("liquid/lfm-2.5-1.2b:free", "Liquid LFM 2.5 1.2B", "Free"),
        QWEN3_NEXT_80B("qwen/qwen3-next-80b-a3b-instruct:free", "Qwen3 Next 80B", "Free"),
        QWEN3_CODER_480B("qwen/qwen3-coder-480b-a35b-instruct:free", "Qwen3 Coder 480B", "Free | Giant Qwen model"),
        LLAMA_3_3_70B("meta-llama/llama-3.3-70b-instruct:free", "Llama 3.3 70B", "Free | Powerful Meta model"),
        LLAMA_3_2_3B("meta-llama/llama-3.2-3b-instruct:free", "Llama 3.2 3B", "Free"),
        HERMES_3_405B("nousresearch/hermes-3-llama-3.1-405b:free", "Hermes 3 405B", "Free | Giant Hermes model"),
        DOLPHIN_MISTRAL("cognitivecomputations/dolphin-mistral-24b-venice-edition:free", "Dolphin Mistral 24B", "Free");

        public final String modelId;
        public final String displayName;
        public final String description;

        OpenRouterModel(String modelId, String displayName, String description) {
            this.modelId = modelId;
            this.displayName = displayName;
            this.description = description;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    public enum TranslationLanguage {
        TURKISH("tr", "Turkish (Türkçe)"),
        ENGLISH("en", "English"),
        CHINESE("zh", "Chinese (中文)"),
        SPANISH("es", "Spanish (Español)"),
        HINDI("hi", "Hindi (हिन्दी)"),
        ARABIC("ar", "Arabic (العربية)"),
        FRENCH("fr", "French (Français)"),
        RUSSIAN("ru", "Russian (Русский)"),
        PORTUGUESE("pt", "Portuguese (Português)"),
        INDONESIAN("id", "Indonesian (Bahasa Indonesia)"),
        GERMAN("de", "German (Deutsch)"),
        JAPANESE("ja", "Japanese (日本語)"),
        KOREAN("ko", "Korean (한국어)"),
        VIETNAMESE("vi", "Vietnamese (Tiếng Việt)"),
        ITALIAN("it", "Italian (Italiano)"),
        POLISH("pl", "Polish (Polski)"),
        UKRAINIAN("uk", "Ukrainian (Українська)");

        public final String code;
        public final String englishName;

        TranslationLanguage(String code, String englishName) {
            this.code = code;
            this.englishName = englishName;
        }

        @Override
        public String toString() {
            return englishName;
        }
    }
}

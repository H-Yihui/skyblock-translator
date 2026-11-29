package com.npctranslator.config.enums;

/** OpenRouter 预设模型枚举（兼容原版配置与调用逻辑）。 */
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

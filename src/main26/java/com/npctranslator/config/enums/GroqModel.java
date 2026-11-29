package com.npctranslator.config.enums;

/** Groq 预设模型枚举（兼容原版配置与调用逻辑）。 */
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

package com.npctranslator.config.enums;

/** Gemini 预设模型枚举（兼容原版配置与调用逻辑）。 */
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

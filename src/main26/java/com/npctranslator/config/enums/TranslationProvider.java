package com.npctranslator.config.enums;

/** AI 翻译服务提供商枚举。 */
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

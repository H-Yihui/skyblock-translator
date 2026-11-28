package com.npctranslator.config.enums;

/** 翻译目标语言枚举。 */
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

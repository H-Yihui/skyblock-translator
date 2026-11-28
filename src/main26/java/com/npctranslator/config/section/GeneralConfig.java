package com.npctranslator.config.section;

import com.npctranslator.config.enums.TranslationLanguage;
import com.npctranslator.config.enums.TranslationSource;

/** 常规配置：模组总开关、译文来源、目标语言与文本收集开关。 */
public class GeneralConfig {
    public boolean hasSeenWelcomeScreen = false;
    public boolean enabled = true;
    /** 中文增强版：进服时检查 GitHub 上是否有新版本。 */
    public boolean checkUpdates = true;
    /** 中文增强版：译文来源（仅校对表 / 校对表+社区语料 / 含 AI）。 */
    public TranslationSource translationSource = TranslationSource.TABLE_ONLY;
    public boolean useGameLanguage = true;
    public TranslationLanguage targetLanguage = TranslationLanguage.TURKISH;
    /** 中文增强版：把游戏内未翻译与已翻译的文本记录到 config/npcTranslator/text.tsv，用于补充术语表。 */
    public boolean collectMenuText = true;

    /** 校验并补全非法或缺失的枚举默认值。 */
    public void validate() {
        if (translationSource == null) translationSource = TranslationSource.TABLE_ONLY;
        if (targetLanguage == null) targetLanguage = TranslationLanguage.TURKISH;
    }
}

package com.npctranslator.config.enums;

/** 译文数据来源模式。 */
public enum TranslationSource {
    TABLE_ONLY("npctranslator.config.source.table"),
    TABLE_AND_CORPUS("npctranslator.config.source.table_corpus"),
    FULL("npctranslator.config.source.full");

    public final String key;

    TranslationSource(String key) {
        this.key = key;
    }
}

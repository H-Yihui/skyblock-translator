package com.npctranslator.config.enums;

/** 附魔说明与物品原名副标题的显示时机。 */
public enum EnchantHintMode {
    OFF("npctranslator.config.enchant_hint.off"),
    SHIFT("npctranslator.config.enchant_hint.shift"),
    ALWAYS("npctranslator.config.enchant_hint.always");

    public final String key;

    EnchantHintMode(String key) {
        this.key = key;
    }
}

package com.npctranslator.service.lexicon.domain;

import java.util.Map;

/**
 * 随包 {@code defaults/local_rules.json} 的结构化数据模型。
 */
public record LocalRulesData(
        String defaultCustomPrompt,
        Map<Character, Character> glyphs,
        String closing,
        String opening,
        String cjkBreakAfter,
        String softAfter,
        String softBefore,
        Map<String, String> phraseSuffixes,
        Map<String, String> phrasePrefixes,
        Map<String, String> itemCategories,
        Map<String, String> bazaarUnits,
        Map<String, String> bazaarActions
) {
}

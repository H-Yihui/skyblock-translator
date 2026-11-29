package com.npctranslator.service.lexicon.domain;

import java.util.List;

/**
 * 附魔词条实体：记录附魔的英文原名、中文译名、简短功能提示、是否终极附魔、别名列表及通用分组标记。
 */
public record EnchantEntry(
        String en,
        String zh,
        String hint,
        boolean ultimate,
        List<String> aliases,
        boolean generic
) {
    /** 兼容旧版 5 参数构造签名，默认 {@code generic = false}。 */
    public EnchantEntry(String en, String zh, String hint, boolean ultimate, List<String> aliases) {
        this(en, zh, hint, ultimate, aliases, false);
    }
}

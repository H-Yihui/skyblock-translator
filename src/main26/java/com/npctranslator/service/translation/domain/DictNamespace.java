package com.npctranslator.service.translation.domain;

import com.npctranslator.config.enums.TranslationProvider;

/**
 * 词典命名空间值对象：封装服务商与可选菜单名称的组合键及共享回退规则。
 * 示例：位于菜单内时为 {@code CUSTOM@Bazaar ➜ Mining}，共享空间为 {@code CUSTOM}。
 */
public record DictNamespace(TranslationProvider provider, String menuName) {
    /** 返回精确命名空间（含菜单后缀，如有）。 */
    public String scopedKey() {
        String base = provider.name();
        return menuName == null || menuName.isEmpty() ? base : base + "@" + menuName;
    }

    /** 返回所有菜单共享的服务商命名空间。 */
    public String sharedKey() {
        return provider.name();
    }
}

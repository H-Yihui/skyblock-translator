package com.npctranslator.config.section;

import com.npctranslator.config.enums.EnchantHintMode;

/** 物品与菜单提示框配置：自动/整页翻译、短语库、附魔说明与其他模组提示。 */
public class ItemConfig {
    public boolean autoTranslate = false;
    /** 中文增强版：打开菜单时在后台把整页物品一次翻完。 */
    public boolean autoTranslatePage = false;
    /** 曾经翻译过的物品在后续再次打开（如重开菜单）时自动显示译文。 */
    public boolean rememberTranslated = true;
    /** 启用来自 config/npcTranslator/phrasebook.json 的固定句式翻译（不请求 API）。 */
    public boolean usePhrasebook = true;
    /** 翻译其他模组附加的提示文字（最低 BIN、价格表格行等）。 */
    public boolean translateModTooltips = true;
    /** 在中文物品名下方显示英文原名与社区常用别称。 */
    public EnchantHintMode nameSubtitleMode = EnchantHintMode.ALWAYS;
    /** 在物品描述下方逐条显示附魔译名、原名与简介。 */
    public EnchantHintMode enchantHintMode = EnchantHintMode.SHIFT;

    /** 校验并补全物品展示模式枚举默认值。 */
    public void validate() {
        if (nameSubtitleMode == null) nameSubtitleMode = EnchantHintMode.ALWAYS;
        if (enchantHintMode == null) enchantHintMode = EnchantHintMode.SHIFT;
    }
}

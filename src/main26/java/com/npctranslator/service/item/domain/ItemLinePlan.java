package com.npctranslator.service.item.domain;

import com.npctranslator.service.lexicon.PhraseMatcher;
import com.npctranslator.text.TranslationUtil;

import java.util.List;

/**
 * 单个物品提示框的逐行翻译规划模型。
 */
public final class ItemLinePlan {
    public final List<String> lines;
    /** 短语库 / 附魔列表的匹配结果（被合并吸收的行标记为 {@link PhraseMatcher#MERGED}）。 */
    public final String[] fixed;
    /** 第 i 行用于查询词典的模板；不需要 AI 翻译的行对应为 null。 */
    public final TranslationUtil.Template[] templates;
    /** 第 i 行是否已被拼接进前面某一行（其文本已包含在那一行的模板中）。 */
    public final boolean[] joined;

    public ItemLinePlan(List<String> lines) {
        this.lines = lines;
        int n = lines.size();
        this.fixed = new String[n];
        this.templates = new TranslationUtil.Template[n];
        this.joined = new boolean[n];
    }
}

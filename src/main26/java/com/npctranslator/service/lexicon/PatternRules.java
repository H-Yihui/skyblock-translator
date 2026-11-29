package com.npctranslator.service.lexicon;

import com.npctranslator.text.TranslationUtil;
import com.npctranslator.config.TranslationPolicy;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 具有固定结构的行文本（否则会为每个物品生成一条词典记录），
 * 例如 Bazaar 历史记录："5m ago Instant Sell of 64x Enchanted Diamond by [MVP+] Name"。
 * 此类文本由各部分在本地拼接而成，物品名称通过术语表或短语库翻译。
 */
public final class PatternRules {
    /** Bazaar 历史记录条目，在去除颜色代码后的文本上匹配。 */
    private static final Pattern HISTORY = Pattern.compile(
            "^(\\d+)([smhd]) ago (Instant Sell|Instant Buy|Claimed Sell Offer|Claimed Buy Order|Cancelled Sell Offer|Cancelled Buy Order|Sell Offer|Buy Order) of ([\\d,]+)x\\s+(.+?)(?:\\s+by\\s+(.+))?$");

    private PatternRules() {}

    /** 返回带 § 格式码的中文行，若无规则匹配则返回 null。 */
    public static String translate(String formatted) {
        if (formatted == null || formatted.length() < 10 || !TranslationPolicy.corpusAllowed()) return null;
        String plain = TranslationUtil.stripColorCodes(formatted).replaceAll("\\s+", " ").trim();
        Matcher m = HISTORY.matcher(plain);
        if (!m.matches()) return null;
        String item = m.group(5).trim();
        String itemZh = itemName(item);
        StringBuilder out = new StringBuilder()
                .append("§8").append(m.group(1)).append(LocalRules.BAZAAR_UNITS.get(m.group(2))).append("前 ")
                .append("§6").append(LocalRules.BAZAAR_ACTIONS.get(m.group(3))).append(" ")
                .append("§a").append(m.group(4)).append("§7x ")
                .append(itemColour(formatted, item)).append(itemZh);
        if (m.group(6) != null) {
            // 保留玩家的段位颜色：截取最后一个 "by " 之后的带格式文本
            int by = formatted.lastIndexOf("by ");
            String who = by >= 0 ? formatted.substring(by + 3).trim() : m.group(6);
            out.append(" §7由 ").append(who);
        }
        return TermFixes.apply(out.toString());
    }

    private static String itemName(String item) {
        try {
            String g = Glossary.index().exact(item);
            if (g != null) return g;
            String pb = PhraseBook.translate(item);
            if (pb != null) return TranslationUtil.stripColorCodes(pb).trim();
        } catch (Throwable ignored) {
            // 数据尚未加载完成：保留英文原名
        }
        return item;
    }

    /** 原文行中物品名称起始位置处生效的颜色代码（若无则默认返回灰色 §7）。 */
    private static String itemColour(String formatted, String item) {
        String codes = PhraseMatcher.codesBefore(formatted, item);
        return codes == null || codes.isEmpty() ? "§7" : codes;
    }
}

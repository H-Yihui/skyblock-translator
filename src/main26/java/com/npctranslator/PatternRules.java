package com.npctranslator;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 具有固定结构的行文本（否则会为每个物品生成一条词典记录），
 * 例如 Bazaar 历史记录："5m ago Instant Sell of 64x Enchanted Diamond by [MVP+] Name"。
 * 此类文本由各部分在本地拼接而成，物品名称通过术语表或短语库翻译。
 */
public final class PatternRules {

    private PatternRules() {}

    private static final Map<String, String> UNIT = Map.of("s", "秒", "m", "分钟", "h", "小时", "d", "天");
    private static final Map<String, String> ACTION = Map.of(
            "Instant Sell", "即时出售",
            "Instant Buy", "即时购买",
            "Sell Offer", "出售挂单",
            "Buy Order", "收购订单",
            "Claimed Sell Offer", "领取出售挂单",
            "Claimed Buy Order", "领取收购订单",
            "Cancelled Sell Offer", "取消出售挂单",
            "Cancelled Buy Order", "取消收购订单");

    /** Bazaar 历史记录条目，在去除颜色代码后的文本上匹配。 */
    private static final Pattern HISTORY = Pattern.compile(
            "^(\\d+)([smhd]) ago (Instant Sell|Instant Buy|Claimed Sell Offer|Claimed Buy Order|Cancelled Sell Offer|Cancelled Buy Order|Sell Offer|Buy Order) of ([\\d,]+)x\\s+(.+?)(?:\\s+by\\s+(.+))?$");

    /** 返回带 § 格式码的中文行，若无规则匹配则返回 null。 */
    public static String translate(String formatted) {
        if (formatted == null || formatted.length() < 10 || !NPCTranslatorClient.corpusAllowed()) return null;
        String plain = TranslationUtil.stripColorCodes(formatted).replaceAll("\\s+", " ").trim();
        Matcher m = HISTORY.matcher(plain);
        if (!m.matches()) return null;
        String item = m.group(5).trim();
        String itemZh = itemName(item);
        StringBuilder out = new StringBuilder()
                .append("§8").append(m.group(1)).append(UNIT.get(m.group(2))).append("前 ")
                .append("§6").append(ACTION.get(m.group(3))).append(" ")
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

    /** Colour codes active where the item name starts in the original line (grey when none). */
    private static String itemColour(String formatted, String item) {
        String codes = PhraseMatcher.codesBefore(formatted, item);
        return codes == null || codes.isEmpty() ? "§7" : codes;
    }
}

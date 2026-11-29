package com.npctranslator.service.lexicon;

import java.util.regex.Pattern;

/**
 * {@link PhraseMatcher} 与 {@link ShardPhraseMatcher} 共用的正则与协议标记常量集，
 * 避免两套匹配器重复定义且让匹配器主体代码更聚焦于匹配与排版逻辑。
 */
final class PhrasePatterns {
    static final Pattern PH = Pattern.compile("%(?:(\\d+)\\$)?s");
    static final Pattern CODE = Pattern.compile("(?i)§[0-9a-fk-or]");
    static final Pattern LEADING_CODES = Pattern.compile("^((?:§[0-9a-fk-orA-FK-OR])+)");
    static final Pattern WS = Pattern.compile("[\\s  ]+");
    static final String MISS = "\u0000";

    static final Pattern EN_LABEL_ENTRY = Pattern.compile("^([A-Z][A-Za-z' \\-]{0,30}):(.*)$");
    static final Pattern ZH_LABEL_ENTRY = Pattern.compile("^((?:§.)*)([^:：]{1,20}?)\\s*[:：](.*)$");

    /** 属性行（如 "§7Speed: §f+1 §9(+1)"）：仅翻译标签，数值部分原样保留。 */
    static final Pattern STAT_LINE = Pattern.compile("^([\\s  ]*(?:§[0-9a-fk-or])*)([A-Z][A-Za-z' \\-]{0,30}?)((?:§[0-9a-fk-or])*):(.*)$");

    static final Pattern LIST_MARK = Pattern.compile("^(?:[\\s\u00a0]|§[0-9a-fk-or])*[✔✖■▶•➜✘✓](?:§[0-9a-fk-or])*[\\s\u00a0]+(?:§[0-9a-fk-or])*");
    static final Pattern WORDS = Pattern.compile("[A-Za-z][A-Za-z'\\-]*(?: [A-Za-z][A-Za-z'\\-]*)*");

    /** 可见文本之间出现两个及以上空格：服务端用于多列排版（如 "Ability: Soulcry  RIGHT CLICK"）。 */
    static final Pattern GAP = Pattern.compile("\\S((?:§[0-9a-fk-orA-FK-OR])*[ \u00A0]{2,})(?=\\S)");

    static final Pattern LABEL_INSIDE = Pattern.compile("[A-Za-z]{2,}:(\\s|$)");

    /** 空白后紧跟 "Label:"（1~4 个单词，首词大写），允许穿插颜色代码。 */
    static final Pattern FIELD_START = Pattern.compile(
            "(\\s+)((?:§.)*[A-Z][A-Za-z']*(?: (?:§.)*[A-Za-z][A-Za-z']*){0,3}:)");
    static final Pattern LABEL_VALUE = Pattern.compile("^((?:§.)*[^:]+:)(\\s*)((?:§.|[^A-Za-z])*)$");
    static final Pattern LEFT_ENGLISH = Pattern.compile("[A-Za-z]{3,}");

    static final char MARK_START = '\u0010';
    static final char MARK_END = '\u0012';
    /** 基础颜色与传入行不同时的模板结果前缀：MARK 格式码 MARK 文本。 */
    static final char BASE_MARK = '\u0011';
    /** 标记已被合并吸收到上一行中的提示框行。 */
    static final String MERGED = "\u0000merged";

    /** 以自身 "Label:" 开头的行属于新字段，绝不是上一行的延续。 */
    static final Pattern STARTS_FIELD = Pattern.compile("^[\\s  ]*(?:§[0-9a-fk-or])*[A-Z][A-Za-z' \\-]{0,30}(?:§[0-9a-fk-or])*:(?:\\s|$)");

    /** 列表条目（如 "▶ Growth VI"、"- Bazaar (I-V)"、"■ Talk to Kelly"、"✔ Tier II"）绝不是上一行的延续。 */
    static final Pattern STARTS_BULLET = Pattern.compile("^[\\s  ]*(?:§[0-9a-fk-or])*(?:[▶•‣›◆∙➜→■✔✖✘✓☐☑★❖◇◈❣☠⚠]|[-–](?:§[0-9a-fk-or])* (?:§[0-9a-fk-or])*[A-Z0-9+(\\[])");

    static final Pattern BAR_CHARS = Pattern.compile("[━▬■▌▊█░▒▓|=\\-]{5,}");

    /** "0→+5"、"§80%§8§l→§a+2%"：升级前与升级后的数值变化。 */
    static final Pattern PROGRESSION = Pattern.compile(
            "(?:(?<=§[0-9a-fk-or])|(?<![§\\d.,]))([-+]?\\d[\\d,.]*%?)((?:§[0-9a-fk-or])*)→((?:§[0-9a-fk-or])*)([-+]?\\d[\\d,.]*%?)");

    static final Pattern COLOUR = Pattern.compile("(?i)§[0-9a-fr]");
    static final String UPGRADE_START = "[+-]?\\d[\\d,.]*(?:\\s*(?:%|[A-Za-z×]{1,10}))?\\s*→\\s*[+-]?\\d";

    private PhrasePatterns() {}
}

package com.npctranslator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 固定句式短语库（纯 Java 实现，不依赖任何 Minecraft 类）。
 *
 * 每条词条包含带 printf 风格占位符（{@code %s}、{@code %1$s}）的英文模板，以及可自带 § 颜色代码的中文模板。
 * 当某行去除颜色并折叠空白后，与模板匹配且每个占位符均捕获到非空值时即视为命中。
 */
public final class ShardPhraseMatcher {
    private static final Pattern PH = Pattern.compile("%(?:(\\d+)\\$)?s");
    private static final Pattern CODE = Pattern.compile("(?i)§[0-9a-fk-or]");
    private static final Pattern LEADING_CODES = Pattern.compile("^((?:§[0-9a-fk-orA-FK-OR])+)");
    private static final Pattern WS = Pattern.compile("[\\s  ]+");

    /** Hypixel 资源包私用区属性图标 -> 语料中使用的通用符号映射。 */
    private static final Map<Character, Character> GLYPHS = new HashMap<>();

    static {
        char[][] g = {
            {'', '⚔'}, {'', '๑'}, {'', '✎'}, {'', '⚡'}, {'', '❄'},
            {'', '☠'}, {'', '❈'}, {'', '⫽'}, {'', '☂'}, {'', '❁'},
            {'', '▚'}, {'', '❤'}, {'', '❣'}, {'', '♨'}, {'', '♣'},
            {'', '☄'}, {'', '⸕'}, {'', '▚'}, {'', '✯'}, {'', '✧'},
            {'', 'ф'}, {'', 'α'}, {'', '✦'}, {'', '❂'}, {'', '♨'},
            {'', '☣'}, {'', '☘'}, {'', '☘'}, {'', '☘'}, {'', '☘'},
            {'', '⏣'},
        };
        for (char[] p : g) GLYPHS.put(p[0], p[1]);
    }

    private final Map<String, String> exact = new HashMap<>();

    /** "Speed" -> "速度"：从词条中统计提取的 "Label: value" 类属性标签映射。 */
    private final Map<String, String> labels = new HashMap<>();
    private final Map<String, Map<String, Integer>> labelVotes = new HashMap<>();
    private final Map<String, List<Template>> buckets = new HashMap<>();
    private final Map<String, String> cache = new ConcurrentHashMap<>();
    private static final String MISS = "\u0000";
    private UnaryOperator<String> valueTranslator = UnaryOperator.identity();
    private final boolean upgradeValues;
    private static final String UPGRADE_START = "[+-]?\\d[\\d,.]*(?:\\s*(?:%|[A-Za-z×]{1,10}))?\\s*→\\s*[+-]?\\d";
    private int size;

    private static final Pattern EN_LABEL_ENTRY = Pattern.compile("^([A-Z][A-Za-z' \\-]{0,30}):(.*)$");
    private static final Pattern ZH_LABEL_ENTRY = Pattern.compile("^((?:§.)*)([^:：]{1,20}?)\\s*[:：](.*)$");

    /** 属性行（如 "§7Speed: §f+1 §9(+1)"）：仅翻译标签，数值部分原样保留。 */
    private static final Pattern STAT_LINE = Pattern.compile("^([\\s  ]*(?:§[0-9a-fk-or])*)([A-Z][A-Za-z' \\-]{0,30}?)((?:§[0-9a-fk-or])*):(.*)$");

    private static final Pattern LABEL_INSIDE = Pattern.compile("[A-Za-z]{2,}:(\\s|$)");

    /** 空白后紧跟 "Label:"（1~4 个单词，首词大写），允许穿插颜色代码。 */
    private static final Pattern FIELD_START = Pattern.compile(
            "(\\s+)((?:§.)*[A-Z][A-Za-z']*(?: (?:§.)*[A-Za-z][A-Za-z']*){0,3}:)");
    private static final Pattern LABEL_VALUE = Pattern.compile("^((?:§.)*[^:]+:)(\\s*)((?:§.|[^A-Za-z])*)$");

    /** 标记已被合并吸收到上一行中的提示框行。 */
    public static final String MERGED = PhraseMatcher.MERGED;

    /** 以自身 "Label:" 开头的行属于新字段，绝不是上一行的延续。 */
    private static final Pattern STARTS_FIELD = Pattern.compile("^[\\s  ]*(?:§[0-9a-fk-or])*[A-Z][A-Za-z' \\-]{0,30}(?:§[0-9a-fk-or])*:(?:\\s|$)");

    private static final Pattern COLOUR = Pattern.compile("(?i)§[0-9a-fr]");

    public ShardPhraseMatcher(List<String[]> entries) {
        this(entries, false);
    }

    /** 针对 Bazaar 碎片效果的可选开关：+5 与 0→+5 共用同一张表格模板。 */
    public ShardPhraseMatcher(List<String[]> entries, boolean upgradeValues) {
        this.upgradeValues = upgradeValues;
        for (String[] e : entries) {
            if (e == null || e.length < 2 || e[0] == null || e[1] == null) continue;
            add(e[0], e[1]);
        }
        for (Map.Entry<String, Map<String, Integer>> v : labelVotes.entrySet()) {
            String best = null;
            int n = -1;
            for (Map.Entry<String, Integer> c : v.getValue().entrySet()) if (c.getValue() > n) { best = c.getKey(); n = c.getValue(); }
            if (best != null) labels.put(v.getKey(), best);
        }
        labelVotes.clear();
        // "Grants +%s ❤ Health." 优先于 "Grants %1$s %2$s %3$s."（稳定排序：字面数相同时较早的用户条目仍胜出）
        for (List<Template> list : buckets.values()) list.sort((x, y) -> Integer.compare(y.literal, x.literal));
    }

    /** 可选：在填回模板前先对捕获值（例如地名）进行翻译。 */
    public ShardPhraseMatcher withValueTranslator(UnaryOperator<String> fn) {
        this.valueTranslator = fn == null ? UnaryOperator.identity() : fn;
        return this;
    }

    /** 判断 {@code next} 是否延续了 {@code prev} 的句子（与合并折行的规则一致）。 */
    public static boolean continuesLine(String prev, String next) {
        return !isBlank(prev) && !isBlank(next) && sameParagraph(prev, next) && !STARTS_FIELD.matcher(next).find()
                && !PhraseMatcher.isBar(prev) && !PhraseMatcher.isBar(next) && !PhraseMatcher.STARTS_BULLET.matcher(next).find()
                && !PhraseMatcher.rowBoundary(prev, next);
    }

    public String[] translateLines(List<String> lines, int maxJoin) {
        int n = lines.size();
        String[] out = new String[n];
        int i = 0;
        while (i < n) {
            boolean done = false;
            // 第一行是物品名称：绝不将其与下方的描述行合并
            if (i > 0 && !isBlank(lines.get(i)) && !PhraseMatcher.isBar(lines.get(i))) {
                int maxJ = Math.min(n - 1, i + Math.max(0, maxJoin - 1));
                // 遇到空行（段落边界）或颜色变化时停止合并
                // （例如 "§fSnow Block" + "§8Common Commodity" 是两段独立内容）；进度条与列表项也各自独立
                for (int k = i + 1; k <= maxJ; k++) {
                    if (isBlank(lines.get(k)) || !sameParagraph(lines.get(k - 1), lines.get(k))
                            || STARTS_FIELD.matcher(lines.get(k)).find() || PhraseMatcher.isBar(lines.get(k))
                            || PhraseMatcher.STARTS_BULLET.matcher(lines.get(k)).find()
                            || PhraseMatcher.rowBoundary(lines.get(k - 1), lines.get(k))) { maxJ = k - 1; break; }
                }
                for (int j = maxJ; j > i; j--) {
                    StringBuilder joined = new StringBuilder(lines.get(i));
                    for (int k = i + 1; k <= j; k++) joined.append(' ').append(lines.get(k));
                    String hit = translateStrict(joined.toString());
                    if (hit != null) {
                        out[i] = hit;
                        for (int k = i + 1; k <= j; k++) out[k] = MERGED;
                        i = j + 1;
                        done = true;
                        break;
                    }
                }
            }
            if (!done) {
                out[i] = translate(lines.get(i));
                i++;
            }
        }
        return out;
    }

    /**
     * 翻译一行带 § 格式码的字符串。返回带 § 格式码的中文行；若无词条匹配则返回 null。
     */
    public String translate(String formatted) {
        if (formatted == null || formatted.isEmpty()) return null;
        String cached = cache.get(formatted);
        if (cached != null) return cached == MISS ? null : cached;
        String result = doTranslate(formatted);
        if (cache.size() > 8000) cache.clear();
        cache.put(formatted, result == null ? MISS : result);
        return result;
    }

    public int size() { return size; }

    /**
     * 对带 § 格式码的行进行软换行。宽度单位：CJK 字符 = 2，其余 = 1。尽量在中文标点后换行，
     * 并在下一行重复当前生效的颜色代码。
     */
    public static List<String> wrap(String formatted, int maxUnits) {
        List<String> lines = new ArrayList<>();
        if (formatted == null) return lines;
        StringBuilder cur = new StringBuilder();
        String activeCodes = "";
        int units = 0, lastBreak = -1;
        String codesAtBreak = "";
        for (int i = 0; i < formatted.length(); i++) {
            char c = formatted.charAt(i);
            if (c == '\u00A7' && i + 1 < formatted.length()) {
                char code = Character.toLowerCase(formatted.charAt(i + 1));
                if ((code >= '0' && code <= '9') || (code >= 'a' && code <= 'f') || code == 'r') activeCodes = "";
                activeCodes += "\u00A7" + formatted.charAt(i + 1);
                cur.append(c).append(formatted.charAt(i + 1));
                i++;
                continue;
            }
            cur.append(c);
            units += (c >= 0x2E80) ? 2 : 1;
            if ("，。！？；、,.!?; ".indexOf(c) >= 0) { lastBreak = cur.length(); codesAtBreak = activeCodes; }
            if (units > maxUnits) {
                int cut = lastBreak > 0 ? lastBreak : cur.length();
                String head = cur.substring(0, cut);
                String tail = cur.substring(cut);
                lines.add(head.replaceAll("\\s+$", ""));
                String carry = lastBreak > 0 ? codesAtBreak : activeCodes;
                cur = new StringBuilder(carry).append(tail.replaceAll("^\\s+", ""));
                units = visibleUnits(cur.toString());
                lastBreak = -1;
            }
        }
        if (normalize(cur.toString()).length() > 0 || lines.isEmpty()) lines.add(cur.toString());
        return lines;
    }

    /** 去除颜色代码、折叠私用区图标、合并空白并去首尾空格。 */
    public static String normalize(String s) {
        if (s == null) return "";
        String plain = CODE.matcher(s).replaceAll("");
        StringBuilder sb = new StringBuilder(plain.length());
        for (int i = 0; i < plain.length(); i++) {
            char c = plain.charAt(i);
            Character g = GLYPHS.get(c);
            sb.append(g != null ? g : c);
        }
        return WS.matcher(sb.toString()).replaceAll(" ").trim();
    }

    private static boolean isBlank(String formatted) {
        return normalize(formatted).isEmpty();
    }

    /** 同一段落的连续描述行保持相同的基础颜色（或下一行未显式指定颜色）。 */
    static boolean sameParagraph(String prev, String next) {
        String lead = leadColour(next);
        if (lead.isEmpty()) return true;
        // 尚未结束的句子即使下一行以高亮词开头，仍然延续到下一行（如 "…traps it for" + "§c5s §7and deals …"）
        String p = normalize(prev);
        if (!p.isEmpty() && !p.matches(".*[.!?。！？:：)\\]]$") && !p.matches(".*\\d$")) return true;
        if (lead.equalsIgnoreCase(leadColour(prev))) return true;
        Matcher m = COLOUR.matcher(prev);
        String last = "";
        while (m.find()) last = m.group();
        return lead.equalsIgnoreCase(last);
    }

    private static String leadColour(String s) {
        String t = s.replaceFirst("^[\\s\u00a0]+", "");
        String col = "";
        int i = 0;
        while (i + 1 < t.length() && t.charAt(i) == '§') {
            String code = t.substring(i, i + 2);
            if (COLOUR.matcher(code).matches()) col = code;
            i += 2;
        }
        return col;
    }

    /**
     * 仅做整条词条匹配（不走逐字段回退），用于合并折行后的长句查询。
     */
    private String translateStrict(String formatted) {
        String key = normalize(formatted);
        if (key.length() < 2) return null;
        if (exact.containsKey(key)) return translate(formatted);
        Matcher lead = LEADING_CODES.matcher(formatted.replaceFirst("^[\\s ]+", ""));
        String baseCodes = lead.find() ? lead.group(1) : "";
        String zh = matchTemplates(buckets.get(bucketKey(key)), key, formatted, baseCodes);
        if (zh == null) zh = matchTemplates(buckets.get("*"), key, formatted, baseCodes);
        return zh == null ? null : translate(formatted);
    }

    private String doTranslate(String formatted) {
        String key = normalize(formatted);
        if (key.length() < 2) return null;
        String stat = upgradeValues ? null : statLine(formatted);
        if (stat != null) return stat;
        Matcher lead = LEADING_CODES.matcher(formatted.replaceFirst("^[\\s ]+", ""));
        String baseCodes = lead.find() ? lead.group(1) : "";
        String zh = exact.get(key);
        if (zh == null) {
            zh = matchTemplates(buckets.get(bucketKey(key)), key, formatted, baseCodes);
            if (zh == null) zh = matchTemplates(buckets.get("*"), key, formatted, baseCodes);
        }
        if (zh == null) {
            if (upgradeValues) {
                stat = statLine(formatted);
                if (stat != null) return stat;
            }
            String split = splitFields(formatted);
            if (split != null) return split;
            // 单个已知标签的 "Label: value" 行（例如 "Mana Cost: 150"）
            String body = formatted.replaceFirst("^[\\s  ]+", "");
            return LABEL_VALUE.matcher(body).matches() ? translateField(body) : null;
        }
        zh = restoreGlyphs(formatted, zh);
        String leadingSpace = leadingWhitespace(CODE.matcher(formatted).replaceAll(""));
        if (zh.startsWith("§")) {
            return leadingSpace + zh;
        }
        return leadingSpace + baseCodes + zh;
    }

    private String statLine(String formatted) {
        Matcher m = STAT_LINE.matcher(formatted);
        if (!m.matches()) return null;
        String rest = m.group(4);
        // 标签后仅剩数值、符号与颜色代码，没有需要翻译的英文词
        if (CODE.matcher(rest).replaceAll("").matches(".*[A-Za-z]{2,}.*")) return null;
        String zh = labels.get(m.group(2).trim());
        if (zh == null) return null;
        return m.group(1) + zh + m.group(3) + ":" + rest;
    }

    /**
     * 同一行内包含多个字段（如 "Soulflow Cost: 1 Mana Cost: 90"）：逐段翻译每个 "Label: value"。
     * 除非每一段都能成功翻译，否则返回 null。
     */
    private String splitFields(String formatted) {
        Matcher m = FIELD_START.matcher(formatted);
        List<Integer> cuts = new ArrayList<>();
        int last = 0;
        while (m.find()) {
            // 仅在完整的 "Label: value" 之后切分（上一切分点之后已包含冒号和数值内容），
            // 避免将 "Soulflow Cost:" 误拆为 "Soulflow" + "Cost:"
            String prev = CODE.matcher(formatted.substring(last, m.start(1))).replaceAll("");
            int colon = prev.indexOf(':');
            if (m.start(2) > 0 && colon >= 0 && prev.substring(colon + 1).trim().length() > 0) {
                cuts.add(m.start(2));
                last = m.start(2);
            }
        }
        if (cuts.isEmpty()) return null;
        cuts.add(formatted.length());
        StringBuilder out = new StringBuilder();
        int from = 0;
        for (int cut : cuts) {
            String seg = formatted.substring(from, cut);
            from = cut;
            String body = seg.replaceAll("[\\s  ]+$", "");
            String tail = seg.substring(body.length());
            String tr = translateField(body);
            if (tr == null) return null;
            out.append(tr).append(tail);
        }
        return out.toString();
    }

    /** 单个 "Label: value" 片段：优先匹配短语库，否则匹配已知标签并拼接纯数值。 */
    private String translateField(String seg) {
        String key = normalize(seg);
        String zh = exact.get(key);
        if (zh == null) {
            zh = matchTemplates(buckets.get(bucketKey(key)), key, seg, leadCodes(seg));
            if (zh == null) zh = matchTemplates(buckets.get("*"), key, seg, leadCodes(seg));
        }
        if (zh != null) {
            zh = restoreGlyphs(seg, zh);
            return zh.startsWith("§") ? zh : leadCodes(seg) + zh;
        }
        Matcher lv = LABEL_VALUE.matcher(seg);
        if (!lv.matches()) return null;
        String label = exact.get(normalize(lv.group(1)));
        if (label == null) return null;
        String lab = label.replaceAll("[\\s  ]+$", "");
        return (lab.startsWith("§") ? lab : leadCodes(seg) + lab) + " " + lv.group(3).trim();
    }

    private String matchTemplates(List<Template> list, String key, String formatted, String baseCodes) {
        if (list == null) return null;
        for (Template t : list) {
            Matcher m = t.pattern.matcher(key);
            if (m.matches()) {
                List<String> values = new ArrayList<>();
                boolean ok = true;
                for (int i = 1; i <= m.groupCount(); i++) {
                    String v = m.group(i);
                    // 占位符只能捕获值（数字、名称、物品），绝不能吞下半个句子。
                    if (v.length() > 40 || v.split(" ").length > 6 || v.contains(", ")
                            || v.matches(".*[.!?。！？]$")
                            // 捕获值不能横跨两个句子（如 "+75 ❤ Health. Protection V Grants +20 ❤ Defense"）
                            || v.matches(".*[.!?。！？]\\s+\\S.*")
                            // "Soulflow Cost: %s" 不能吞下 "1 Mana Cost: 90"：值内绝不能再包含另一个 "Label:"
                            || LABEL_INSIDE.matcher(v).find()) { ok = false; break; }
                    String tv = valueTranslator.apply(v);
                    // 中文模板自身不带颜色时，保留原值所带的颜色。
                    if (t.zh.indexOf('§') < 0) {
                        String vc = codesBefore(formatted, v);
                        if (!vc.isEmpty() && !vc.equals(baseCodes)) {
                            tv = vc + tv + (baseCodes.isEmpty() ? "§r" : baseCodes);
                        }
                    }
                    values.add(tv);
                }
                if (ok) return fill(t.zh, values, upgradeValues);
            }
        }
        return null;
    }

    /** 获取格式化行中 {@code value} 首次出现位置之前生效的颜色/格式代码。 */
    static String codesBefore(String formatted, String value) {
        StringBuilder plain = new StringBuilder();
        List<String> codesAt = new ArrayList<>();
        String active = "";
        for (int i = 0; i < formatted.length(); i++) {
            char c = formatted.charAt(i);
            if (c == '§' && i + 1 < formatted.length()) {
                char code = Character.toLowerCase(formatted.charAt(i + 1));
                if ((code >= '0' && code <= '9') || (code >= 'a' && code <= 'f') || code == 'r') active = "";
                if (code != 'r') active += "§" + formatted.charAt(i + 1);
                i++;
                continue;
            }
            Character g = GLYPHS.get(c);
            plain.append(g != null ? g : c);
            codesAt.add(active);
        }
        int at = plain.indexOf(value);
        return at >= 0 ? codesAt.get(at) : "";
    }

    private void add(String en, String zh) {
        String key = normalize(en);
        if (key.length() < 2 || zh.isEmpty()) return;
        voteLabel(key, zh);
        Matcher m = PH.matcher(key);
        if (!m.find()) {
            exact.putIfAbsent(key, zh);
            size++;
            return;
        }
        // 构造带首尾锚定的正则：字面文本转义，每个占位符捕获非空值。
        StringBuilder re = new StringBuilder("^");
        int last = 0;
        m.reset();
        while (m.find()) {
            String prefix = key.substring(last, m.start());
            if (upgradeValues && prefix.endsWith("+")) {
                re.append(Pattern.quote(prefix.substring(0, prefix.length() - 1)));
                // 将完整的“旧值→新值”（含正负号）整体留在捕获组中。
                // 仅在出现数字升级格式时才允许空前缀分支。
                re.append("(?:(?=" + UPGRADE_START + ")|\\+)");
            } else {
                re.append(Pattern.quote(prefix));
            }
            re.append("(\\S(?:.*?\\S)?)");
            last = m.end();
        }
        re.append(Pattern.quote(key.substring(last))).append('$');
        String literal = PH.matcher(key).replaceAll(" ").trim();
        // 诸如 "%s: %s" 会吞掉一切文本；字面部分至少需要有实义单词或非 ASCII 符号（如 "⏣ %s"）。
        // 过于宽泛的模板（如 "You %s"、"Your %s"）会误伤无关句子。
        boolean symbol = literal.chars().anyMatch(ch -> ch > 0x7F);
        // "Speed: +%s"、"Fear: %s"：以自身标签开头的模板已足够具体
        boolean label = literal.matches("[A-Za-z][A-Za-z '\\-]*:[\\s+\\-%x]*");
        int letters = literal.replaceAll("[^A-Za-z]", "").length();
        if (!symbol && !label && letters < 6) return;
        Template t = new Template(Pattern.compile(re.toString()), renumber(key, zh));
        t.literal = PH.matcher(key).replaceAll("").length();
        buckets.computeIfAbsent(bucketKey(key), k -> new ArrayList<>()).add(t);
        size++;
    }

    /** 收集 "Label: value" → "标签: value" 映射，使纯数值属性行可以只翻译标签。 */
    private void voteLabel(String key, String zh) {
        Matcher e = EN_LABEL_ENTRY.matcher(key);
        if (!e.matches()) return;
        // 值部分必须是纯数值/符号而非英文单词（例如 "Damage: 5 per second" 不算纯属性行）
        if (e.group(2).replaceAll("%(?:\\d+\\$)?s", "").matches(".*[A-Za-z]{2,}.*")) return;
        Matcher z = ZH_LABEL_ENTRY.matcher(zh.trim());
        if (!z.matches()) return;
        String label = CODE.matcher(z.group(2)).replaceAll("").trim();
        if (label.isEmpty() || label.matches(".*[A-Za-z]{2,}.*")) return;
        labelVotes.computeIfAbsent(e.group(1).trim(), k -> new HashMap<>()).merge(label, 1, Integer::sum);
    }

    /**
     * 从长语料句中切分出的片段可能保留着原始占位符序号（如仅含一个值的 "for %2$s seconds."）：
     * 改为按英文片段中占位符的实际出现顺序重新编号。
     */
    private static String renumber(String en, String zh) {
        Matcher m = PH.matcher(en);
        Map<String, Integer> order = new HashMap<>();
        int seq = 0;
        boolean shifted = false;
        while (m.find()) {
            seq++;
            if (m.group(1) != null) {
                order.putIfAbsent(m.group(1), seq);
                if (Integer.parseInt(m.group(1)) != seq) shifted = true;
            }
        }
        if (!shifted || order.isEmpty()) return zh;
        Matcher z = PH.matcher(zh);
        StringBuilder sb = new StringBuilder();
        while (z.find()) {
            Integer to = z.group(1) != null ? order.get(z.group(1)) : null;
            z.appendReplacement(sb, Matcher.quoteReplacement(to != null ? "%" + to + "$s" : z.group()));
        }
        z.appendTail(sb);
        return sb.toString();
    }

    /** 若模板以字面文本开头，则按首词分桶，否则放入通用桶 "*"。 */
    private static String bucketKey(String normalizedText) {
        if (normalizedText.startsWith("%")) return "*";
        int sp = normalizedText.indexOf(' ');
        String w = sp < 0 ? normalizedText : normalizedText.substring(0, sp);
        if (PH.matcher(w).find()) return "*";
        return w.toLowerCase(Locale.ROOT);
    }

    /** 填充顺序占位符 %s 与按索引指定的占位符 %n$s。 */
    static String fill(String zh, List<String> values) {
        return fill(zh, values, false);
    }

    private static String fill(String zh, List<String> values, boolean upgrades) {
        Matcher m = PH.matcher(zh);
        StringBuilder sb = new StringBuilder();
        int seq = 0;
        int last = 0;
        while (m.find()) {
            int idx = m.group(1) != null ? Integer.parseInt(m.group(1)) - 1 : seq++;
            String v = idx >= 0 && idx < values.size() ? values.get(idx) : "";
            // "5th" + "日" -> "5日"
            int after = m.end();
            while (after < zh.length() && zh.charAt(after) == ' ') after++;
            if (after < zh.length() && (zh.charAt(after) == '日' || zh.charAt(after) == '号')) {
                v = v.replaceAll("(\\d+)(st|nd|rd|th)(?=$|§)", "$1");
            }
            sb.append(zh, last, m.start());
            if (upgrades && CODE.matcher(v).replaceAll("").matches(UPGRADE_START + ".*")) {
                Matcher plus = Pattern.compile("\\+(?=(?:§.|\\s)*$)").matcher(sb);
                if (plus.find()) sb.deleteCharAt(plus.start());
            }
            sb.append(v);
            last = m.end();
        }
        sb.append(zh, last, zh.length());
        return sb.toString();
    }

    private static String leadCodes(String formatted) {
        Matcher lead = LEADING_CODES.matcher(formatted);
        return lead.find() ? lead.group(1) : "";
    }

    /** 将语料中使用的通用符号还原为服务器原本的私用区图标。 */
    private static String restoreGlyphs(String original, String zh) {
        Map<Character, Character> back = new HashMap<>();
        for (int i = 0; i < original.length(); i++) {
            Character g = GLYPHS.get(original.charAt(i));
            if (g != null) back.putIfAbsent(g, original.charAt(i));
        }
        if (back.isEmpty()) return zh;
        StringBuilder sb = new StringBuilder(zh.length());
        for (int i = 0; i < zh.length(); i++) {
            Character r = back.get(zh.charAt(i));
            sb.append(r != null ? r : zh.charAt(i));
        }
        return sb.toString();
    }

    private static String leadingWhitespace(String s) {
        int i = 0;
        while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == ' ')) i++;
        return s.substring(0, i);
    }

    private static int visibleUnits(String formatted) {
        String plain = CODE.matcher(formatted).replaceAll("");
        int u = 0;
        for (int i = 0; i < plain.length(); i++) u += plain.charAt(i) >= 0x2E80 ? 2 : 1;
        return u;
    }

    private static final class Template {
        final Pattern pattern;
        final String zh;
        /** 模板中的字面字符数：越具体的模板越优先尝试。 */
        int literal;
        Template(Pattern pattern, String zh) { this.pattern = pattern; this.zh = zh; }
    }
}

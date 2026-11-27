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
public final class PhraseMatcher {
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
    private int size;

    private static final Pattern EN_LABEL_ENTRY = Pattern.compile("^([A-Z][A-Za-z' \\-]{0,30}):(.*)$");
    private static final Pattern ZH_LABEL_ENTRY = Pattern.compile("^((?:§.)*)([^:：]{1,20}?)\\s*[:：](.*)$");

    /** 属性行（如 "§7Speed: §f+1 §9(+1)"）：仅翻译标签，数值部分原样保留。 */
    private static final Pattern STAT_LINE = Pattern.compile("^([\\s  ]*(?:§[0-9a-fk-or])*)([A-Z][A-Za-z' \\-]{0,30}?)((?:§[0-9a-fk-or])*):(.*)$");

    private static final Pattern LIST_MARK = Pattern.compile("^(?:[\\s\u00a0]|§[0-9a-fk-or])*[✔✖■▶•➜✘✓](?:§[0-9a-fk-or])*[\\s\u00a0]+(?:§[0-9a-fk-or])*");

    private static final Pattern WORDS = Pattern.compile("[A-Za-z][A-Za-z'\\-]*(?: [A-Za-z][A-Za-z'\\-]*)*");

    /** 可见文本之间出现两个及以上空格：服务端用于多列排版（如 "Ability: Soulcry  RIGHT CLICK"）。 */
    private static final Pattern GAP = Pattern.compile("\\S((?:§[0-9a-fk-orA-FK-OR])*[ \u00A0]{2,})(?=\\S)");

    private static final Pattern LABEL_INSIDE = Pattern.compile("[A-Za-z]{2,}:(\\s|$)");

    /** 空白后紧跟 "Label:"（1~4 个单词，首词大写），允许穿插颜色代码。 */
    private static final Pattern FIELD_START = Pattern.compile(
            "(\\s+)((?:§.)*[A-Z][A-Za-z']*(?: (?:§.)*[A-Za-z][A-Za-z']*){0,3}:)");
    private static final Pattern LABEL_VALUE = Pattern.compile("^((?:§.)*[^:]+:)(\\s*)((?:§.|[^A-Za-z])*)$");

    private static final Pattern LEFT_ENGLISH = Pattern.compile("[A-Za-z]{3,}");

    private static final char MARK_START = '\u0010', MARK_END = '\u0012';

    /** 基础颜色与传入行不同时的模板结果前缀：MARK 格式码 MARK 文本。 */
    static final char BASE_MARK = '\u0011';

    /** 标记已被合并吸收到上一行中的提示框行。 */
    public static final String MERGED = "\u0000merged";

    /** 以自身 "Label:" 开头的行属于新字段，绝不是上一行的延续。 */
    private static final Pattern STARTS_FIELD = Pattern.compile("^[\\s  ]*(?:§[0-9a-fk-or])*[A-Z][A-Za-z' \\-]{0,30}(?:§[0-9a-fk-or])*:(?:\\s|$)");

    /** 列表条目（如 "▶ Growth VI"、"- Bazaar (I-V)"、"■ Talk to Kelly"、"✔ Tier II"）绝不是上一行的延续。 */
    static final Pattern STARTS_BULLET = Pattern.compile("^[\\s  ]*(?:§[0-9a-fk-or])*(?:[▶•‣›◆∙➜→■✔✖✘✓☐☑★❖◇◈❣☠⚠]|[-–](?:§[0-9a-fk-or])* (?:§[0-9a-fk-or])*[A-Z0-9+(\\[])");

    private static final Pattern BAR_CHARS = Pattern.compile("[━▬■▌▊█░▒▓|=\\-]{5,}");

    /** "0→+5"、"§80%§8§l→§a+2%"：升级前与升级后的数值变化。 */
    private static final Pattern PROGRESSION = Pattern.compile(
            "(?:(?<=§[0-9a-fk-or])|(?<![§\\d.,]))([-+]?\\d[\\d,.]*%?)((?:§[0-9a-fk-or])*)→((?:§[0-9a-fk-or])*)([-+]?\\d[\\d,.]*%?)");

    private static final Pattern COLOUR = Pattern.compile("(?i)§[0-9a-fr]");

    /** 不允许出现在行首的字符（必须跟随前文）。 */
    private static final String CLOSING = "，。！？；、：）」』】》〉…%,.!?;:)]}";

    /** 不允许出现在行尾的字符（必须跟随下文）。 */
    private static final String OPENING = "（「『【《〈([{";
    private static final String CJK_BREAK_AFTER = "，。！？；、：）」』】》…";

    /** 虚词：在其前后断行可尽量保持实词完整。 */
    private static final String SOFT_AFTER = "的和与或及并而但在把被将对给从向以于时后中上内了着过个次即可就也都";
    private static final String SOFT_BEFORE = "的和与或及并而但在把被将对给从向以于即可就也都";

    public PhraseMatcher(List<String[]> entries) {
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
    public PhraseMatcher withValueTranslator(UnaryOperator<String> fn) {
        this.valueTranslator = fn == null ? UnaryOperator.identity() : fn;
        return this;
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

    /**
     * 翻译一行带 § 格式码的字符串。返回带 § 格式码的中文行；若无词条匹配则返回 null。
     */
    public String translate(String formatted) {
        if (formatted == null || formatted.isEmpty()) return null;
        String priceLevel = OrderBookText.translate(formatted);
        if (priceLevel != null) return priceLevel;
        String cached = cache.get(formatted);
        if (cached != null) return cached == MISS ? null : cached;
        String dynamic = RuntimeText.event(formatted);
        if (dynamic == null) dynamic = ContextText.requirement(formatted);
        if (dynamic == null && (formatted.contains(" ➜ ") || formatted.matches(".*Garden ➜ Mutations.*"))) dynamic = RuntimeText.menu(formatted);
        if (dynamic == null) dynamic = TableNames.translateReforgedName(formatted);
        if (dynamic != null) { if (cache.size() > 8000) cache.clear(); cache.put(formatted, dynamic); return dynamic; }
        String result = doTranslate(formatted);
        if (cache.size() > 8000) cache.clear();
        cache.put(formatted, result == null ? MISS : result);
        return result;
    }

    /** 判断 {@code next} 是否延续了 {@code prev} 的句子（与合并折行的规则一致）。 */
    public static boolean continuesLine(String prev, String next) {
        if (OrderBookText.isBoundary(prev) || OrderBookText.isBoundary(next)) return false;
        if (isBar(prev) || isBar(next) || rowBoundary(prev, next)) return false;
        return !isBlank(prev) && !isBlank(next) && sameParagraph(prev, next) && !STARTS_FIELD.matcher(next).find()
                && !STARTS_BULLET.matcher(next).find();
    }

    /**
     * 进度条行（如 "§2§l§m          §f§l§m     §r §e1,021§6/§e3k"、"§a■■■■■§7■■■■■"）：
     * 由删除线空格或方块字符绘制，必须保持独立成行且原样保留。
     */
    public static boolean isBar(String formatted) {
        if (formatted == null) return false;
        if (formatted.contains("§m") || formatted.contains("§M")) {
            // 删除线部分为空白字符：这是分隔条，而非带删除线的文字
            Matcher m = Pattern.compile("§[mM]((?:§[0-9a-fk-orA-FK-OR])*)([^§]*)").matcher(formatted);
            while (m.find()) if (!m.group(2).isEmpty() && m.group(2).trim().isEmpty()) return true;
        }
        return BAR_CHARS.matcher(CODE.matcher(formatted).replaceAll("")).find();
    }

    /**
     * 翻译提示框各行。等级递进写法（如 "Grants 0→+5 Block Fortune."）会先折算成下一级单值行
     * （"Grants +5 Block Fortune."）进行匹配，随后再将 "0→" 补回对应数值前方。
     */
    public String[] translateLines(List<String> lines, int maxJoin) {
        List<String> collapsed = null;
        List<List<String[]>> progressions = null;
        for (int i = 0; i < lines.size(); i++) {
            Matcher m = PROGRESSION.matcher(lines.get(i));
            if (!m.find()) continue;
            if (collapsed == null) {
                collapsed = new ArrayList<>(lines);
                progressions = new ArrayList<>();
                for (int k = 0; k < lines.size(); k++) progressions.add(new ArrayList<>());
            }
            m.reset();
            StringBuilder sb = new StringBuilder();
            while (m.find()) {
                progressions.get(i).add(new String[]{m.group(1), m.group(4)});
                m.appendReplacement(sb, Matcher.quoteReplacement(m.group(3) + m.group(4)));
            }
            m.appendTail(sb);
            collapsed.set(i, sb.toString());
        }
        if (collapsed == null) return translateLines0(lines, maxJoin);
        String[] out = translateLines0(collapsed, maxJoin);
        int head = -1;
        for (int i = 0; i < out.length; i++) {
            if (out[i] != null && out[i] != MERGED) head = i;
            if (out[i] == null || progressions.get(i).isEmpty() || head < 0) continue;
            String t = out[head];
            for (String[] p : progressions.get(i)) {
                // 将 "0→" 放回其所属数值前方：定位到首个尚未带 "→" 的匹配数字
                String num = p[1].replaceAll("[^\\d.,]", "");
                Matcher v = Pattern.compile("(?:(?<=§[0-9a-fk-or])|(?<![\\d.,]))" + Pattern.quote(num) + "(?![\\d.,])").matcher(t);
                int at = -1;
                while (v.find()) {
                    int b = v.start();
                    while (b >= 2 && t.charAt(b - 2) == '§') b -= 2;   // 数值前方的颜色代码
                    if (b >= 1 && (t.charAt(b - 1) == '+' || t.charAt(b - 1) == '-')) b--;
                    if (b >= 1 && t.charAt(b - 1) == '→') continue;
                    at = b;
                    break;
                }
                if (at >= 0) t = t.substring(0, at) + p[0] + "→" + t.substring(at);
            }
            out[head] = t;
        }
        return out;
    }

    /**
     * 对带 § 格式码的行进行软换行。宽度单位：CJK = 2，其余 = 1（约每单位 4.5 像素）。
     * 供没有提示框宽度可测量的调用方保留使用；像素级换行参见 {@link #wrapPx}。
     */
    public static List<String> wrap(String formatted, int maxUnits) {
        return wrapPx(formatted, maxUnits * 9 / 2);
    }

    /**
     * 为单条已翻译提示行排版断行：{@code source} 为被替换的原提示行（单行或折行段落），
     * {@code tooltipPx} 为原提示框最宽行的像素宽度。多行段落折行后不超过原提示框宽度；
     * 单行仅在会明显撑宽提示框时才折行。
     */
    public static List<String> layout(String zh, List<String> source, int tooltipPx) {
        int src = 0;
        for (String l : source) src = Math.max(src, widthPx(l));
        int limit = source.size() > 1 ? Math.max(140, Math.max(src, Math.min(tooltipPx, 300)))
                : Math.max(160, Math.max(src, tooltipPx) * 11 / 10 + 10);
        return wrapPx(zh, limit);
    }

    /**
     * 将带 § 格式码的行按每行最多 {@code maxPx} 像素进行软换行。尽量均衡各行宽度（避免末尾孤立短行），
     * 不在英文单词或数字（"1,000"、"1.5"、"+20%"）中间断开，不在行首放置闭标点，并在下一行重复生效的颜色代码。
     */
    public static List<String> wrapPx(String formatted, int maxPx) {
        List<String> out = new ArrayList<>();
        if (formatted == null) return out;
        // 提取可见字符及每个字符前方生效的格式码
        StringBuilder vis = new StringBuilder();
        List<String> codesBefore = new ArrayList<>();   // 位于可见字符 i 之前的原始格式码文本
        List<String> active = new ArrayList<>();        // 可见字符 i 处当前生效的格式码
        List<Integer> px = new ArrayList<>();
        StringBuilder pending = new StringBuilder();
        String act = "";
        boolean bold = false;
        for (int i = 0; i < formatted.length(); i++) {
            char c = formatted.charAt(i);
            if (c == '\u00A7' && i + 1 < formatted.length()) {
                char raw = formatted.charAt(i + 1), code = Character.toLowerCase(raw);
                if ((code >= '0' && code <= '9') || (code >= 'a' && code <= 'f') || code == 'r') { act = ""; bold = false; }
                if (code == 'l') bold = true;
                act += "\u00A7" + raw;
                pending.append(c).append(raw);
                i++;
                continue;
            }
            vis.append(c);
            codesBefore.add(pending.toString());
            pending.setLength(0);
            active.add(act);
            px.add(charPx(c) + (bold ? 1 : 0));
        }
        String tail = pending.toString();
        int n = vis.length();
        int total = 0;
        for (int w : px) total += w;
        if (total <= maxPx || n == 0) { out.add(formatted); return out; }
        // 可选断点优先级：表示在可见字符 i 之前（即 i-1 与 i 之间）断行；0 表示不可断开
        int[] prio = new int[n + 1];
        for (int i = 1; i < n; i++) {
            char p = vis.charAt(i - 1), c = vis.charAt(i);
            if (CLOSING.indexOf(c) >= 0 || OPENING.indexOf(p) >= 0) continue;
            if (c == ' ' || p == ' ') {                                 // 在空格处切分（该空格随后丢弃）
                // "60,000 - 225,000"、"+5 ❤"：数值范围以及带图标的数值应保持在同一行
                String around = vis.substring(Math.max(0, i - 2), Math.min(n, i + 2));
                prio[i] = around.matches(".*\\d ?[-~] ?\\d.*") ? 0 : 2;
                continue;
            }
            if (CJK_BREAK_AFTER.indexOf(p) >= 0) { prio[i] = 3; continue; }
            if (cjk(p) && cjk(c)) { prio[i] = SOFT_AFTER.indexOf(p) >= 0 || SOFT_BEFORE.indexOf(c) >= 0 ? 2 : 1; continue; }
            if (cjk(p) != cjk(c) && (cjk(p) ? isWordStart(c) : isWordEnd(p))) prio[i] = 1; // 生命值 / +20
        }
        int[] best = null;
        int bestScore = Integer.MAX_VALUE;
        int lines0 = -1;
        int k0 = (total + maxPx - 1) / maxPx;
        for (int target = Math.max(40, total / (k0 + 2)); target <= maxPx; target += 3) {
            int[] cuts = greedy(px, prio, target, maxPx);
            int count = cuts.length + 1;
            if (lines0 < 0) lines0 = count;
            if (count > lines0) continue;
            if (count < lines0) { lines0 = count; bestScore = Integer.MAX_VALUE; }
            int score = score(px, cuts, prio);
            if (score < bestScore) { bestScore = score; best = cuts; }
        }
        if (best == null) best = greedy(px, prio, maxPx, maxPx);
        int from = 0;
        for (int k = 0; k <= best.length; k++) {
            int to = k < best.length ? best[k] : n;
            StringBuilder line = new StringBuilder();
            if (k > 0) line.append(active.get(from));
            for (int i = from; i < to; i++) {
                if (i > from || k == 0) line.append(codesBefore.get(i));
                line.append(vis.charAt(i));
            }
            if (k == best.length) line.append(tail);
            String l = line.toString();
            if (k > 0) l = l.replaceFirst("^((?:\u00A7.)*)[ \u00A0]+", "$1");
            out.add(l.replaceAll("[ \u00A0]+((?:\u00A7.)*)$", "$1"));
            from = to;
        }
        return out;
    }

    public int size() { return size; }

    /** 带 § 格式码的文本行在 GUI 像素下的可见宽度（粗体每个字符额外加 1 像素）。 */
    public static int widthPx(String formatted) {
        if (formatted == null) return 0;
        int w = 0;
        boolean bold = false;
        for (int i = 0; i < formatted.length(); i++) {
            char c = formatted.charAt(i);
            if (c == '\u00A7' && i + 1 < formatted.length()) {
                char code = Character.toLowerCase(formatted.charAt(++i));
                if (code == 'l') bold = true;
                else if ((code >= '0' && code <= '9') || (code >= 'a' && code <= 'f') || code == 'r') bold = false;
                continue;
            }
            w += charPx(c) + (bold ? 1 : 0);
        }
        return w;
    }

    private String doTranslate(String formatted) {
        String key = normalize(formatted);
        if (key.length() < 2) return null;
        String segments = translateSegments(formatted);
        return segments != null ? segments : translateWhole(formatted);
    }

    /**
     * 由宽空格分隔成多段的行（如 "§6Ability: Splash  §e§lSNEAK"、"§b+100❤ Intelligence  §b+3✯ Magic Find"）：
     * 各自独立翻译每段并保留中间空白，以维持列对齐与各段颜色。若存在含英文单词却无法翻译的片段则返回 null。
     */
    private String translateSegments(String formatted) {
        // 格式化字符串中的切分点：[gapStart, gapEnd) 区间仅包含格式码与空格
        List<int[]> gaps = new ArrayList<>();
        int i = 0, n = formatted.length();
        int lastVisible = -1;
        while (i < n) {
            char c = formatted.charAt(i);
            if (c == '§' && i + 1 < n) { i += 2; continue; }
            if (c == ' ' || c == '\u00A0') {
                int j = i, spaces = 0, firstSpace = i;
                while (j < n) {
                    char d = formatted.charAt(j);
                    if (d == '§' && j + 1 < n) { j += 2; continue; }
                    if (d == ' ' || d == '\u00A0') { spaces++; j++; continue; }
                    break;
                }
                if (spaces >= 2 && lastVisible >= 0 && j < n) {
                    // 紧邻下一片段前方的格式码归下一片段所有
                    int end = j;
                    while (end - 2 >= firstSpace && formatted.charAt(end - 2) == '§') end -= 2;
                    int trimEnd = end;
                    while (trimEnd > firstSpace && (formatted.charAt(trimEnd - 1) == ' ' || formatted.charAt(trimEnd - 1) == '\u00A0')) trimEnd--;
                    gaps.add(new int[]{firstSpace, end});
                }
                i = j;
                continue;
            }
            lastVisible = i;
            i++;
        }
        if (gaps.isEmpty()) return null;
        StringBuilder out = new StringBuilder();
        int from = 0;
        String active = "";
        int parts = 0;
        for (int k = 0; k <= gaps.size(); k++) {
            int to = k < gaps.size() ? gaps.get(k)[0] : n;
            String part = formatted.substring(from, to);
            String withCodes = (k == 0 ? "" : active) + part;
            String plain = CODE.matcher(part).replaceAll("").trim();
            String tr;
            if (!plain.matches(".*[A-Za-z]{2,}.*")) tr = part;                // 纯数字、图标或 "(0/1k)"
            else {
                tr = translate(withCodes.trim().isEmpty() ? part : withCodes);
                if (tr == null) return k == gaps.size() && k > 0 ? lastPartOnly(formatted, gaps.get(k - 1), null) : lastPartFallback(formatted, gaps);
                parts++;
            }
            out.append(tr);
            active = activeCodes(formatted.substring(0, to), active);
            if (k < gaps.size()) {
                String gap = formatted.substring(gaps.get(k)[0], gaps.get(k)[1]);
                out.append(gap);
                active = activeCodes(gap, active);
                from = gaps.get(k)[1];
            }
        }
        return parts > 0 ? out.toString() : null;
    }

    /**
     * 某片段无法单独翻译，但整行在词库中有对应译文（如 "Ability: Deploy  §e§lRIGHT CLICK" → "技能: 部署 右键"）：
     * 采用整行译文；若其末尾恰好以最后一段的译文结尾，则将该段放回原始宽空格之后并保留其原有颜色
     * （"技能: 部署  §e§l右键"）。
     */
    private String lastPartFallback(String formatted, List<int[]> gaps) {
        return lastPartOnly(formatted, gaps.get(gaps.size() - 1), null);
    }

    private String lastPartOnly(String formatted, int[] gap, String unused) {
        String whole = translateWhole(formatted);
        if (whole == null) return null;
        String lastPart = formatted.substring(gap[1]);
        String lastPlain = CODE.matcher(lastPart).replaceAll("").trim();
        if (!lastPlain.matches(".*[A-Za-z]{2,}.*")) return whole;
        String lastZh = translate(activeCodes(formatted.substring(0, gap[1]), "") + lastPart);
        if (lastZh == null) return whole;
        String lastZhPlain = CODE.matcher(lastZh).replaceAll("").trim();
        String wholePlain = CODE.matcher(whole).replaceAll("");
        if (lastZhPlain.isEmpty() || !wholePlain.replaceAll("\\s+$", "").endsWith(" " + lastZhPlain)) return whole;
        // 在末尾一段译文之前截断整行译文（保留格式码），再拼回原始间距与末尾片段
        int keep = wholePlain.replaceAll("\\s+$", "").length() - lastZhPlain.length() - 1;
        StringBuilder head = new StringBuilder();
        int seen = 0;
        for (int i = 0; i < whole.length() && seen < keep; i++) {
            char c = whole.charAt(i);
            if (c == '§' && i + 1 < whole.length()) { head.append(c).append(whole.charAt(++i)); continue; }
            head.append(c);
            seen++;
        }
        return head + formatted.substring(gap[0], gap[1]).replaceAll("§.", "") + lastZh;
    }

    private String translateWhole(String formatted) {
        String key = normalize(formatted);
        if (key.length() < 2) return null;
        String stat = statLine(formatted);
        if (stat != null) return stat;
        String baseCodes = textCodes(formatted);
        String zh = exact.get(key);
        if (zh == null) {
            zh = bestTemplate(key, formatted, baseCodes);
        }
        if (zh == null) {
            // 列表项（如 "§a✔ §fTalk to Hattie in the Backwater Bayou."、"§7■ Compete in a Trial of Fire."）：
            // 仅翻译符号后面的正文，前置标记符号原样保留
            Matcher item = LIST_MARK.matcher(formatted);
            if (item.find() && item.end() < formatted.length()) {
                String rest = translateWhole(formatted.substring(item.end()));
                if (rest != null) return formatted.substring(0, item.end()) + rest.replaceFirst("^[\\s\u00a0]+", "");
            }
            String sole = soleTerm(formatted);
            if (sole != null) return sole;
            String split = splitFields(formatted);
            if (split != null) return split;
            // 单个已知标签的 "Label: value" 行（例如 "Mana Cost: 150"）
            String body = formatted.replaceFirst("^[\\s  ]+", "");
            return LABEL_VALUE.matcher(body).matches() ? translateField(body) : null;
        }
        if (zh.length() > 0 && zh.charAt(0) == BASE_MARK) {
            int end = zh.indexOf(BASE_MARK, 1);
            baseCodes = zh.substring(1, end);
            zh = zh.substring(end + 1);
        }
        zh = restoreGlyphs(formatted, zh);
        String leadingSpace = leadingWhitespace(CODE.matcher(formatted).replaceAll(""));
        if (zh.startsWith("§")) {
            return leadingSpace + zh;
        }
        return recolour(formatted, leadingSpace + baseCodes + zh, baseCodes);
    }

    private String statLine(String formatted) {
        Matcher m = STAT_LINE.matcher(formatted);
        if (!m.matches()) return null;
        String rest = m.group(4);
        // 倒计时后缀属于需要翻译的时间单位，而非不可变的属性符号。
        String field = m.group(2).trim();
        if (field.equals("Starts In") || field.equals("Ends In") || field.equals("Time Left")) {
            String countdown = HudText.translate(formatted, "TAB");
            if (countdown != null) return countdown;
        }
        // 标签后仅剩数值、符号与颜色代码，没有需要翻译的英文词
        if (CODE.matcher(rest).replaceAll("").matches(".*[A-Za-z]{2,}.*")) return null;
        String zh = labels.get(m.group(2).trim());
        if (zh == null) return null;
        return m.group(1) + zh + m.group(3) + ":" + rest;
    }

    /** 该行本身正文的颜色：取首个包含字母片段的格式码（若无字母则取首个可见字符的格式码）。 */
    static String textCodes(String formatted) {
        String act = "", first = null;
        for (int i = 0; i < formatted.length(); i++) {
            char c = formatted.charAt(i);
            if (c == '§' && i + 1 < formatted.length()) {
                char code = Character.toLowerCase(formatted.charAt(i + 1));
                if ((code >= '0' && code <= '9') || (code >= 'a' && code <= 'f') || code == 'r') act = "";
                if (code != 'r') act += "§" + formatted.charAt(i + 1);
                i++;
                continue;
            }
            if (c == ' ' || c == ' ') continue;
            if (first == null) first = act;
            if (Character.isLetter(c)) return act;
        }
        return first == null ? "" : first;
    }

    /**
     * 仅包含数字、图标与单个名称的行（如 "§8+§c4❤ Health"、"§f⚡ Speed §f400"、"+200,000 Coins"）：
     * 仅就地翻译其中的名称部分，其余内容（含颜色代码）原样保留。
     */
    private String soleTerm(String formatted) {
        StringBuilder plain = new StringBuilder();
        List<Integer> at = new ArrayList<>();
        for (int i = 0; i < formatted.length(); i++) {
            char c = formatted.charAt(i);
            if (c == '§' && i + 1 < formatted.length()) { i++; continue; }
            plain.append(c);
            at.add(i);
        }
        Matcher w = WORDS.matcher(plain);
        int ps = -1, pe = -1;
        while (w.find()) {
            // 数字后的单位字母（如 "1.5k"、"3x"、"20s"）属于数字的一部分
            if (w.start() > 0 && Character.isDigit(plain.charAt(w.start() - 1)) && w.group().length() <= 2) continue;
            if (ps >= 0) return null;
            ps = w.start();
            pe = w.end();
        }
        if (ps < 0 || pe - ps < 3) return null;
        String rest = plain.substring(0, ps) + plain.substring(pe);
        if (rest.matches(".*[A-Za-z]{3,}.*")) return null;
        if (!rest.matches(".*[\\d\\p{So}\\uE000-\\uF8FF].*")) return null;   // 名称旁须存在数字或图标
        String phrase = plain.substring(ps, pe);
        String zh = valueTranslator.apply(phrase);
        if (zh == null || zh.equals(phrase) || zh.matches(".*[A-Za-z]{3,}.*")) return null;
        int fs = at.get(ps), fe = at.get(pe - 1) + 1;
        // 名称内部穿插的格式码移至名称最前方
        StringBuilder codesInside = new StringBuilder();
        Matcher cm = CODE.matcher(formatted.substring(fs, fe));
        while (cm.find()) codesInside.append(cm.group());
        return formatted.substring(0, fs) + codesInside + zh + formatted.substring(fe);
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
            zh = bestTemplate(key, seg, leadCodes(seg));
        }
        if (zh != null) {
            String lead = leadCodes(seg);
            if (zh.length() > 0 && zh.charAt(0) == BASE_MARK) {
                int end = zh.indexOf(BASE_MARK, 1);
                lead = zh.substring(1, end);
                zh = zh.substring(end + 1);
            }
            zh = restoreGlyphs(seg, zh);
            return zh.startsWith("§") ? zh : lead + zh;
        }
        Matcher lv = LABEL_VALUE.matcher(seg);
        if (!lv.matches()) return null;
        String label = exact.get(normalize(lv.group(1)));
        if (label == null) return null;
        String lab = label.replaceAll("[\\s  ]+$", "");
        return (lab.startsWith("§") ? lab : leadCodes(seg) + lab) + " " + lv.group(3).trim();
    }

    /**
     * 所有捕获值都能干净翻译的模板优先于会在值中残留英文的模板
     * （例如 "Growth %1$s" 会译成 "成长 Exp Discount (-25%)"，而 "%1$s Exp Discount (-%2$s%)" 会译成 "成长 经验折扣 (-25%)"）。
     */
    private String bestTemplate(String key, String formatted, String baseCodes) {
        List<Template> own = buckets.get(bucketKey(key)), any = buckets.get("*");
        String zh = matchTemplates(own, key, formatted, baseCodes, true);
        if (zh == null) zh = matchTemplates(any, key, formatted, baseCodes, true);
        if (zh == null) zh = matchTemplates(own, key, formatted, baseCodes, false);
        if (zh == null) zh = matchTemplates(any, key, formatted, baseCodes, false);
        return zh;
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

    /**
     * 补回译文中丢失的原句高亮颜色：对于原句中带有非基础色的片段，若其译文（或数字、图标、"???" 本身）
     * 出现在译文结果中且仍处于基础色下，则恢复其原有颜色
     * （例如 "§6??? §3Sea Creature" -> "§6??? §3海怪"，"§a✌ §7Guests" -> "§a✌ §7访客"）。
     */
    private String recolour(String original, String result, String base) {
        List<String> oc = new ArrayList<>();
        String op = charsWithCodes(original, oc);
        List<String> runCodes = new ArrayList<>(), runText = new ArrayList<>();
        for (int i = 0; i < op.length(); ) {
            int j = i;
            while (j < op.length() && oc.get(j).equals(oc.get(i))) j++;
            runCodes.add(oc.get(i));
            runText.add(op.substring(i, j));
            i = j;
        }
        boolean any = false;
        for (int k = 0; k < runCodes.size(); k++) if (!runCodes.get(k).equals(base) && !runText.get(k).trim().isEmpty()) { any = true; break; }
        if (!any) return result;
        List<String> codes = new ArrayList<>();
        String plain = charsWithCodes(result, codes);
        int from = 0;
        boolean changed = false;
        for (int k = 0; k < runCodes.size(); k++) {
            String rc = runCodes.get(k);
            if (rc.equals(base)) continue;
            String t = runText.get(k).trim();
            if (t.matches(".*[A-Za-z].*")) t = t.replaceAll("^[.,!?:;(]+|[.,!?:;)]+$", "").trim();
            if (t.isEmpty()) continue;
            String z = t;
            boolean sign = false;
            if (t.matches(".*[A-Za-z].*")) {
                String tr = valueTranslator.apply(t);
                if (tr != null && !tr.equals(t)) z = tr;
            } else if (t.chars().allMatch(ch -> ch < 0x80 && !Character.isLetterOrDigit(ch))) {
                // 项目符号、括号与符号（"- "、"("、")"、"*"、"+"）：按顺序匹配下一个，不回头重复搜索
                if (t.length() == 1 && ".,!?:;".indexOf(t.charAt(0)) >= 0) continue;   // 句末标点随句式翻译，不单独保留颜色
                sign = true;
            }
            int at = -1;
            if (sign) {
                boolean firstRun = runText.subList(0, k).stream().allMatch(r -> r.trim().isEmpty());
                if ((z.equals("+") || z.equals("-")) && !(firstRun && plain.startsWith(z, leadingSpaces(plain)))) {
                    // 正负号紧跟数字，需定位到数字前的对应符号
                    for (int j = Math.max(0, from); j + 1 < plain.length(); j++)
                        if (plain.startsWith(z, j) && Character.isDigit(plain.charAt(j + z.length()))) { at = j; break; }
                } else at = plain.indexOf(z, from);
            } else {
                at = plain.indexOf(z, from);
                if (at < 0) at = plain.indexOf(z);
            }
            if (at < 0) continue;
            boolean free = true;
            for (int j = at; j < at + z.length(); j++) if (!codes.get(j).equals(base) && !codes.get(j).equals(rc)) { free = false; break; }
            if (!free) continue;
            for (int j = at; j < at + z.length(); j++) codes.set(j, rc);
            from = at + z.length();
            changed = true;
        }
        if (!changed) return result;
        StringBuilder out = new StringBuilder();
        String shown = null;
        for (int j = 0; j < plain.length(); j++) {
            String c = codes.get(j);
            if (!c.equals(shown)) {
                if (!c.isEmpty()) out.append(c);
                else if (shown != null) out.append("§r");
                shown = c;
            }
            out.append(plain.charAt(j));
        }
        return out.toString();
    }

    private static int leadingSpaces(String s) {
        int i = 0;
        while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\u00A0')) i++;
        return i;
    }

    /** 从 {@code start} 状态出发，计算经过 {@code text} 后最终生效的颜色/格式代码。 */
    private static String activeCodes(String text, String start) {
        String act = start;
        for (int i = 0; i + 1 < text.length(); i++) {
            if (text.charAt(i) != '§') continue;
            char code = Character.toLowerCase(text.charAt(i + 1));
            if ((code >= '0' && code <= '9') || (code >= 'a' && code <= 'f') || code == 'r') act = "";
            if (code != 'r') act += "§" + text.charAt(i + 1);
            i++;
        }
        return act;
    }

    private String[] translateLines0(List<String> lines, int maxJoin) {
        int n = lines.size();
        String[] out = new String[n];
        int i = 0;
        while (i < n) {
            String priceLevel = OrderBookText.translate(lines.get(i));
            if (priceLevel != null) { out[i++] = priceLevel; continue; }
            boolean done = false;
            // 第一行是物品名称：绝不将其与下方的描述行合并
            if (i > 0 && !isBlank(lines.get(i)) && !isBar(lines.get(i))) {
                int maxJ = Math.min(n - 1, i + Math.max(0, maxJoin - 1));
                // 遇到空行（段落边界）或颜色变化时停止合并
                // （例如 "§fSnow Block" + "§8Common Commodity" 是两段独立内容）；进度条与列表项始终单独成行
                for (int k = i + 1; k <= maxJ; k++) {
                    if (OrderBookText.isBoundary(lines.get(k)) || isBlank(lines.get(k)) || !sameParagraph(lines.get(k - 1), lines.get(k))
                            || STARTS_FIELD.matcher(lines.get(k)).find() || STARTS_BULLET.matcher(lines.get(k)).find()
                            || isBar(lines.get(k)) || rowBoundary(lines.get(k - 1), lines.get(k))) { maxJ = k - 1; break; }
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
     * 列表中的独立行之间不应合并：包括缩进不同的行、以数值或图标开头的缩进行
     * （如 "  +200,000 Coins"、" ⚡ Speed 400"），以及紧跟在以数字结尾行之后的行。
     */
    static boolean rowBoundary(String prev, String next) {
        int a = indent(prev), b = indent(next);
        String np = CODE.matcher(next).replaceAll("").trim(), pp = CODE.matcher(prev).replaceAll("").trim();
        if (np.isEmpty() || pp.isEmpty()) return a != b;
        char f = np.charAt(0), p0 = pp.charAt(0);
        boolean nextValue = f == '+' || f == '-' || Character.isDigit(f);
        boolean prevValue = p0 == '+' || p0 == '-' || Character.isDigit(p0);
        // 连续两行数值条目（如 "10% Statspocalypse" + "3% Renowned Bonus"）分属两行
        if (b > 0 && nextValue && prevValue && a == b) return true;
        // 无缩进的奖励行（"§8+§c1 Health" / "§8+§31,000,000 §7Combat Experience"）各自独立成行，
        // 除非上一行明显尚未结束（如 "+5 Strength and"）
        if (nextValue && prevValue && a == b && (f == '+' || f == '-') && !pp.matches(".*(?:\\b[a-z][a-z']*|,)$")) return true;
        // 尚未完结的句子可继续延伸到更深缩进的下一行
        // （如 "Potions that you brew have a" + "25➜26% longer duration."、"✔ Talk to Ryan to upgrade your" + "Talisman."）
        if (pp.matches(".*(?:\\b[a-z][a-z']*|,)$") && b >= a) return false;
        // 悬挂缩进：列表项折行后的剩余部分比前置标记多出更深缩进
        // （如 " ✔ Give the Carpenter a stack of White" + "    Wool."）
        if (b >= a + 2 && !nextValue && !pp.matches(".*[.!?:：)\\]]$") && (Character.isLetter(f) || f == '(')) return false;
        if (a != b) return true;
        if (b == 0) return false;
        if (nextValue || (!Character.isLetter(f) && f != '(' && f != '"' && f != '\'')) return true;
        // 以数字结尾的行（如 "Speed 400"）在此结束，除非下一行以小写字母继续
        return pp.matches(".*(?:\\d[kKM]?|%)$") && !Character.isLowerCase(f);
    }

    /** 统计一行开头的可见空格数。 */
    static int indent(String formatted) {
        int n = 0;
        for (int i = 0; i < formatted.length(); i++) {
            char c = formatted.charAt(i);
            if (c == '§' && i + 1 < formatted.length()) { i++; continue; }
            if (c == ' ' || c == ' ') { n++; continue; }
            break;
        }
        return n;
    }

    private static boolean isBlank(String formatted) {
        return normalize(formatted).isEmpty();
    }

    /** 同一段落的连续描述行保持相同的基础颜色（或下一行未显式指定颜色）。 */
    static boolean sameParagraph(String prev, String next) {
        String lead = leadColour(next);
        if (lead.isEmpty()) return true;
        String prevLead = leadColour(prev);
        boolean prevBody = prevLead.isEmpty() || prevLead.equalsIgnoreCase("§7");
        // 彩色标题（如 "§9Growth V"、"§6Full Set Bonus: …"、"§9Renowned Bonus"）后紧跟灰色描述：属于新段落
        String p = normalize(prev);
        if (!prevBody && lead.equalsIgnoreCase("§7")) {
            // ……除非该行仅以高亮词开头，随后转为灰色正文且尚未结束
            // （如 "§aALL §7SkyBlock statistics, or just" + "§7the ones you have."）
            Matcher lc = COLOUR.matcher(prev);
            String lastCol = "";
            while (lc.find()) lastCol = lc.group();
            if (p.isEmpty() || p.matches(".*[.!?。！？:：)\\]]$")) return false;
            if (lastCol.equalsIgnoreCase("§7")) return true;
            // 在最后一个灰色单词之前被折行的名称（如 "§9Enchanted Brown Mushroom Block" + "§7Recipe"）
            return normalize(next).matches("[A-Z][a-z]+");
        }
        // 尚未结束的灰色句子即使下一行以高亮词开头，仍然延续到下一行（如 "…traps it for" + "§c5s §7and deals …"）
        if (prevBody && !p.isEmpty() && !p.matches(".*[.!?。！？:：)\\]]$") && !p.matches(".*\\d$")) return true;
        // ……或者仅开头高亮、随后转为灰色正文的未完句子
        // （如 "§6Reindrake §7by §a10%§7 while fishing on" + "§cJerry's Workshop§7."）
        Matcher lc2 = COLOUR.matcher(prev);
        String lastGrey = "";
        while (lc2.find()) lastGrey = lc2.group();
        if (lastGrey.equalsIgnoreCase("§7") && !p.isEmpty() && !p.matches(".*[.!?。！？:：)\\]]$") && !p.matches(".*\\d$")
                && p.matches(".*\\b[a-z][a-z']*$")) return true;
        if (lead.equalsIgnoreCase(prevLead)) return true;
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
        String dynamic=RuntimeText.event(formatted);
        if(dynamic!=null)return dynamic;
        String key = normalize(formatted);
        if (key.length() < 2) return null;
        if (exact.containsKey(key)) return translate(formatted);
        Matcher lead = LEADING_CODES.matcher(formatted.replaceFirst("^[\\s ]+", ""));
        String baseCodes = lead.find() ? lead.group(1) : "";
        String zh = matchTemplates(buckets.get(bucketKey(key)), key, formatted, baseCodes);
        if (zh == null) zh = matchTemplates(buckets.get("*"), key, formatted, baseCodes);
        if (zh == null) {
            // 折行的列表项（如 "§a✔ §fGive the Carpenter a stack of White" + "§fWool."）：仅翻译标记后的文本
            Matcher item = LIST_MARK.matcher(formatted);
            if (item.find() && item.end() < formatted.length()) {
                String rest = translateStrict(formatted.substring(item.end()));
                if (rest != null) return formatted.substring(0, item.end()) + rest.replaceFirst("^[\\s\u00a0]+", "");
            }
        }
        return zh == null ? null : translate(formatted);
    }

    private String matchTemplates(List<Template> list, String key, String formatted, String baseCodes) {
        return matchTemplates(list, key, formatted, baseCodes, false);
    }

    private String matchTemplates(List<Template> list, String key, String formatted, String baseCodes, boolean requireClean) {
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
                    // 紧接在单位字母（"%1$ss"、"%1$sm"、"%1$sx"）前的占位符必须是数字，不能是英文单词
                    // （防止 "Jacob's Farming Contest %1$ss" 误捕获 "brackets include 10% more player" + "s"）
                    int after = m.end(i);
                    if (after < key.length() && "smhdxk".indexOf(key.charAt(after)) >= 0
                            && (after + 1 == key.length() || !Character.isLetter(key.charAt(after + 1)))
                            && v.matches(".*[A-Za-z]{2,}.*")) { ok = false; break; }
                    String tv = valueTranslator.apply(v);
                    if (requireClean && !clean(tv)) { ok = false; break; }
                    // 中文模板自身不带颜色时，保留原值所带的颜色（在此打标，填充后再统一上色，
                    // 使颜色同时覆盖正负号、图标与属性名）
                    if (t.zh.indexOf('§') < 0) tv = MARK_START + String.valueOf((char) ('0' + i)) + tv + MARK_END;
                    values.add(tv);
                }
                if (!ok) continue;
                if (t.zh.indexOf('§') >= 0) return fill(t.zh, values);
                // 行本身的基础颜色取自模板字面词的颜色，而非行首某个捕获值的颜色
                // （如 "§6Enchanted Clock §7Recipe"：整体为灰色，物品名为金色）
                String lit = literalCodes(formatted, m);
                String base = lit != null ? lit : baseCodes;
                String out = colourValues(fill(t.zh, values), formatted, m, base);
                return base.equals(baseCodes) ? out : BASE_MARK + base + BASE_MARK + out;
            }
        }
        return null;
    }

    private static boolean clean(String translatedValue) {
        String p = CODE.matcher(translatedValue).replaceAll("").replaceAll("\\b(?:XP|EXP|SkyBlock|MVP|VIP|NPC|DPS|EHP|RNG|BIN)\\b", "");
        return !LEFT_ENGLISH.matcher(p).find();
    }

    /** 填充顺序占位符 %s 与按索引指定的占位符 %n$s。 */
    static String fill(String zh, List<String> values) {
        Matcher m = PH.matcher(zh);
        StringBuilder sb = new StringBuilder();
        int seq = 0, last = 0;
        while (m.find()) {
            int idx = m.group(1) != null ? Integer.parseInt(m.group(1)) - 1 : seq++;
            String v = idx >= 0 && idx < values.size() ? values.get(idx) : "";
            // "5th" + "日" -> "5日"
            int after = m.end();
            while (after < zh.length() && zh.charAt(after) == ' ') after++;
            if (after < zh.length() && (zh.charAt(after) == '日' || zh.charAt(after) == '号')) {
                v = v.replaceAll("(\\d+)(st|nd|rd|th)(?=$|§|\u0012)", "$1");
            }
            // 占位符前的字面文本（中文值之后若有多余空格会被删去）
            sb.append(zh, last, m.start());
            // 中文与占位符值之间的空格规范：例如 "获得 5 次"、"与凯莉交谈"、"Partshade 的宠物"
            char vFirst = firstVisible(v, true), vLast = firstVisible(v, false);
            char before = lastVisible(sb, sb.length());
            if (before != 0 && vFirst != 0) {
                if (han(before) && latinStart(vFirst)) sb.append(' ');
                else if (han(vFirst) && sb.length() > 0 && sb.charAt(sb.length() - 1) == ' '
                        && han(lastVisible(sb, sb.length() - 1))) sb.setLength(sb.length() - 1);
            }
            sb.append(v);
            last = m.end();
            char nextChar = last < zh.length() ? firstVisible(zh.substring(last), true) : 0;
            if (vLast != 0 && nextChar != 0) {
                if (latinEnd(vLast) && han(nextChar) && zh.charAt(last) != ' ') sb.append(' ');
                else if (han(vLast) && zh.charAt(last) == ' ' && last + 1 < zh.length() && han(zh.charAt(last + 1))) last++;
            }
        }
        sb.append(zh.substring(last));
        return sb.toString();
    }

    /** 取已填充值的首个（或最后一个）可见字符，跳过颜色代码与颜色标记。 */
    private static char firstVisible(String v, boolean first) {
        if (first) {
            for (int i = 0; i < v.length(); i++) {
                char c = v.charAt(i);
                if (c == '§') { i++; continue; }
                if (c == MARK_START) { i++; continue; }
                if (c == MARK_END) continue;
                return c;
            }
        } else {
            for (int i = v.length() - 1; i >= 0; i--) {
                char c = v.charAt(i);
                if (c == MARK_END || c == MARK_START) continue;
                if (i > 0 && v.charAt(i - 1) == '§') { i--; continue; }
                if (i > 0 && v.charAt(i - 1) == MARK_START) { i--; continue; }
                return c;
            }
        }
        return 0;
    }

    private static char lastVisible(CharSequence sb, int end) {
        for (int i = end - 1; i >= 0; i--) {
            char c = sb.charAt(i);
            if (c == MARK_END || c == MARK_START) continue;
            if (i > 0 && sb.charAt(i - 1) == '§') { i--; continue; }
            if (i > 0 && sb.charAt(i - 1) == MARK_START) { i--; continue; }
            return c;
        }
        return 0;
    }

    /** 判断是否为汉字字符（不含标点与图标）。 */
    private static boolean han(char c) { return (c >= 0x4E00 && c <= 0x9FFF) || (c >= 0x3400 && c <= 0x4DBF); }

    private static boolean latinStart(char c) { return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '+' || c == '#'; }

    private static boolean latinEnd(char c) { return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '%'; }

    /** 原文中首个不属于任何捕获值的字母所使用的格式码，不存在则返回 null。 */
    private static String literalCodes(String formatted, Matcher m) {
        List<String> codes = new ArrayList<>();
        String plain = charsWithCodes(formatted, codes);
        StringBuilder folded = new StringBuilder();
        for (int i = 0; i < plain.length(); i++) { Character g = GLYPHS.get(plain.charAt(i)); folded.append(g != null ? g : plain.charAt(i)); }
        boolean[] value = new boolean[plain.length()];
        int from = 0;
        for (int g = 1; g <= m.groupCount(); g++) {
            String v = m.group(g);
            int at = folded.indexOf(v, from);
            if (at < 0) continue;
            for (int j = at; j < at + v.length(); j++) value[j] = true;
            from = at + v.length();
        }
        for (int i = 0; i < plain.length(); i++) if (!value[i] && Character.isLetter(plain.charAt(i))) return codes.get(i);
        return null;
    }

    /** 提取 § 格式化字符串中的纯字符及每个字符对应的生效格式码。 */
    private static String charsWithCodes(String formatted, List<String> codes) {
        StringBuilder chars = new StringBuilder();
        String act = "";
        for (int i = 0; i < formatted.length(); i++) {
            char c = formatted.charAt(i);
            if (c == '§' && i + 1 < formatted.length()) {
                char code = Character.toLowerCase(formatted.charAt(i + 1));
                if ((code >= '0' && code <= '9') || (code >= 'a' && code <= 'f') || code == 'r') act = "";
                if (code != 'r') act += "§" + formatted.charAt(i + 1);
                i++;
                continue;
            }
            chars.append(c);
            codes.add(act);
        }
        return chars.toString();
    }

    /**
     * 为每个填回的值恢复它在原句中的颜色。当原句把整个属性都上了色（如 "§c+8❁ Strength"）时，
     * 译文中的颜色也会覆盖正负号、图标与属性名（"§c+8❁ 力量§7"），而不仅仅是数字本身。
     */
    private String colourValues(String filled, String formatted, Matcher m, String baseCodes) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        String back = baseCodes.isEmpty() ? "§r" : baseCodes;
        while (i < filled.length()) {
            int ms = filled.indexOf(MARK_START, i);
            if (ms < 0) { out.append(filled.substring(i)); break; }
            int me = filled.indexOf(MARK_END, ms);
            if (me < 0) { out.append(filled.substring(i).replace(String.valueOf(MARK_START), "")); break; }
            int group = filled.charAt(ms + 1) - '0';
            String value = filled.substring(ms + 2, me);
            String[] run = group <= m.groupCount() ? colourRun(formatted, m.group(group)) : null;
            String before = filled.substring(i, ms);
            String codes = run == null ? "" : run[0];
            if (codes.isEmpty() || codes.equals(baseCodes)) {
                out.append(before).append(value);
                i = me + 1;
                continue;
            }
            // 紧贴在值前方的正负号（"+"、"-"）
            String sign = run[1];
            int cut = before.length();
            if (!sign.isEmpty() && before.endsWith(sign)) cut -= sign.length();
            out.append(before, 0, cut).append(codes).append(before.substring(cut)).append(value);
            // 紧跟在值后方的图标与属性名
            String rest = filled.substring(me + 1);
            int take = suffixLength(rest, run[2]);
            // 还原为原句在该值之后使用的颜色，或行自身的基础颜色
            out.append(rest, 0, take).append(back);
            i = me + 1 + take;
        }
        return out.toString();
    }

    /** 返回包含 {@code value} 的着色片段信息：{格式码, 值前符号, 值后文本}。 */
    private static String[] colourRun(String formatted, String value) {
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
        // 以归一化键中出现的值为准（空白已折叠）
        String text = plain.toString();
        int at = text.indexOf(value);
        if (at < 0) return null;
        String codes = codesAt.get(at);
        int a = at, b = at + value.length();
        while (a > 0 && codesAt.get(a - 1).equals(codes)) a--;
        while (b < text.length() && codesAt.get(b).equals(codes)) b++;
        // 若颜色从值内部才开始变化（如 "+§c8"），则仅保留原句着色的范围
        for (int k = at; k < at + value.length() && k < codesAt.size(); k++) if (!codesAt.get(k).equals(codes)) return new String[]{codes, "", "", ""};
        String sign = text.substring(a, at).trim();
        if (!sign.matches("[+\\-x#]?")) sign = "";
        String after = b < codesAt.size() ? codesAt.get(b) : "";
        return new String[]{codes, sign, text.substring(at + value.length(), b).replaceAll("\\s+", " "), after};
    }

    /** 计算紧跟在某个值之后的译文片段 {@code rest} 中，有多少字符对应原句中着色的后缀 {@code suffix}。 */
    private int suffixLength(String rest, String suffix) {
        if (suffix == null || suffix.isEmpty() || suffix.trim().isEmpty()) return 0;
        Matcher sm = Pattern.compile("^(\\s*[^A-Za-z\\s]*)\\s*(.*?)[.,!?:;]?\\s*$").matcher(suffix);
        if (!sm.matches()) return 0;
        String sym = sm.group(1).trim(), words = sm.group(2).trim();
        // 仅允许百分号、倍率符号或属性图标跟随值一起着色，括号与普通标点不纳入
        if (!sym.matches("[%x]?[^\\sA-Za-z0-9()\\[\\]{}<>（）「」『』【】，。！？：；、,.!?:;\\p{IsHan}]*")) return 0;
        int pos = 0;
        if (!sym.isEmpty()) {
            if (!fold(rest).startsWith(fold(sym))) return 0;
            pos += sym.length();
        }
        if (words.isEmpty()) return pos;
        String wordsZh = valueTranslator.apply(words);
        if (wordsZh == null || wordsZh.equals(words)) wordsZh = words;
        int p2 = pos;
        while (p2 < rest.length() && rest.charAt(p2) == ' ') p2++;
        if (rest.startsWith(wordsZh, p2)) return p2 + wordsZh.length();
        return pos;
    }

    private static String fold(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) { Character g = GLYPHS.get(s.charAt(i)); sb.append(g != null ? g : s.charAt(i)); }
        return sb.toString();
    }

    /** 默认 Minecraft 字体中字符在 GUI 像素下的近似步进宽度（含 1 像素字距）。 */
    static int charPx(char c) {
        if (c >= 0x2E80 || (c >= 0xE000 && c <= 0xF8FF)) return 9;   // CJK、全角标点与服务器私用区图标
        switch (c) {
            case 'i': case '!': case '.': case ',': case ':': case ';': case '|': case '\'': return 2;
            case 'l': case '`': return 3;
            case 'I': case 't': case '[': case ']': case ' ': case '(': case ')': case '"': case '*': return 4;
            case 'f': case 'k': case '<': case '>': case '{': case '}': return 5;
            case '@': case '~': return 7;
            default: return c < 0x80 ? 6 : 8;
        }
    }

    private static boolean cjk(char c) { return c >= 0x2E80 && c != '\u3000'; }

    private static boolean isWordStart(char c) { return Character.isLetterOrDigit(c) || c == '+' || c == '-' || c == '#' || c == '/'; }

    private static boolean isWordEnd(char c) { return Character.isLetterOrDigit(c) || c == '%' || c == ')' ; }

    /** 当行宽即将超过 {@code target} 时，贪心选择最佳断点。 */
    private static int[] greedy(List<Integer> px, int[] prio, int target, int maxPx) {
        List<Integer> cuts = new ArrayList<>();
        int n = px.size(), start = 0, w = 0;
        for (int i = 0; i < n; i++) {
            if (w + px.get(i) > target && i > start) {
                int cut = -1, cutPrio = 0, run = 0;
                // 优先在行末 40% 范围内找最佳断点；找不到则放宽到前 1/3 之后的任意位置
                for (int pass = 0; pass < 2 && cut < 0; pass++) {
                    run = 0;
                    for (int j = start + 1; j <= i; j++) {
                        run += px.get(j - 1);
                        boolean far = pass == 0 ? run * 5 >= target * 3 : run * 3 >= target;
                        if (prio[j] > 0 && far && prio[j] >= cutPrio) { cut = j; cutPrio = prio[j]; }
                    }
                }
                if (cut < 0 && w + px.get(i) <= maxPx) { w += px.get(i); continue; }   // 暂未找到合适断点且尚未超出上限
                if (cut < 0) cut = i;                                                       // 强制硬断行
                cuts.add(cut);
                w = 0;
                for (int j = cut; j <= i; j++) w += px.get(j);
                start = cut;
                continue;
            }
            w += px.get(i);
        }
        int[] r = new int[cuts.size()];
        for (int k = 0; k < r.length; k++) r[k] = cuts.get(k);
        return r;
    }

    /** 分数越低越好：行宽更均衡、优先在标点处断行、避免末尾出现过短残行。 */
    private static int score(List<Integer> px, int[] cuts, int[] prio) {
        int n = px.size(), from = 0, max = 0, min = Integer.MAX_VALUE, s = 0;
        for (int k = 0; k <= cuts.length; k++) {
            int to = k < cuts.length ? cuts[k] : n, w = 0;
            for (int i = from; i < to; i++) w += px.get(i);
            max = Math.max(max, w);
            min = Math.min(min, w);
            if (k < cuts.length) s += prio[cuts[k]] >= 3 ? 0 : prio[cuts[k]] == 2 ? 10 : 30;
            if (k == cuts.length && w * 3 < max) s += 120;   // 惩罚过短的末行
            from = to;
        }
        return s + (max - min);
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
            re.append(Pattern.quote(key.substring(last, m.start())));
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

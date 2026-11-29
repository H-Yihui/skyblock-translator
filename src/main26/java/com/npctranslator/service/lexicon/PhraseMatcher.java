package com.npctranslator.service.lexicon;

import java.util.ArrayList;
import java.util.Arrays;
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
    /** 标记已被合并吸收到上一行中的提示框行。 */
    public static final String MERGED = PhrasePatterns.MERGED;

    private static final byte[] ASCII_PX = buildAsciiPxTable();

    private final Map<String, String> exact = new HashMap<>();
    /** "Speed" -> "速度"：从词条中统计提取的 "Label: value" 类属性标签映射。 */
    private final Map<String, String> labels = new HashMap<>();
    private final Map<String, Map<String, Integer>> labelVotes = new HashMap<>();
    private final Map<String, List<Template>> buckets = new HashMap<>();
    private final Map<String, String> cache = new ConcurrentHashMap<>();
    private UnaryOperator<String> valueTranslator = UnaryOperator.identity();
    private int size;

    public PhraseMatcher(List<String[]> entries) {
        for (String[] e : entries) {
            if (e == null || e.length < 2 || e[0] == null || e[1] == null) continue;
            add(e[0], e[1]);
        }
        for (Map.Entry<String, Map<String, Integer>> v : labelVotes.entrySet()) {
            String best = null;
            int n = -1;
            for (Map.Entry<String, Integer> c : v.getValue().entrySet()) {
                if (c.getValue() > n) {
                    best = c.getKey();
                    n = c.getValue();
                }
            }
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
        String plain = PhrasePatterns.CODE.matcher(s).replaceAll("");
        StringBuilder sb = new StringBuilder(plain.length());
        for (int i = 0; i < plain.length(); i++) {
            char c = plain.charAt(i);
            Character g = LocalRules.GLYPHS.get(c);
            sb.append(g != null ? g : c);
        }
        return PhrasePatterns.WS.matcher(sb.toString()).replaceAll(" ").trim();
    }

    /**
     * 翻译一行带 § 格式码的字符串。返回带 § 格式码的中文行；若无词条匹配则返回 null。
     */
    public String translate(String formatted) {
        if (formatted == null || formatted.isEmpty()) return null;
        String priceLevel = OrderBookText.translate(formatted);
        if (priceLevel != null) return priceLevel;
        String cached = cache.get(formatted);
        if (cached != null) return cached == PhrasePatterns.MISS ? null : cached;
        String dynamic = RuntimeText.event(formatted);
        if (dynamic == null) dynamic = ContextText.requirement(formatted);
        if (dynamic == null && (formatted.contains(" ➜ ") || formatted.matches(".*Garden ➜ Mutations.*"))) {
            dynamic = RuntimeText.menu(formatted);
        }
        if (dynamic == null) dynamic = TableNames.translateReforgedName(formatted);
        if (dynamic != null) {
            if (cache.size() > 8000) cache.clear();
            cache.put(formatted, dynamic);
            return dynamic;
        }
        String result = doTranslate(formatted);
        if (cache.size() > 8000) cache.clear();
        cache.put(formatted, result == null ? PhrasePatterns.MISS : result);
        return result;
    }

    /** 判断 {@code next} 是否延续了 {@code prev} 的句子（与合并折行的规则一致）。 */
    public static boolean continuesLine(String prev, String next) {
        if (OrderBookText.isBoundary(prev) || OrderBookText.isBoundary(next)) return false;
        if (isBar(prev) || isBar(next) || rowBoundary(prev, next)) return false;
        return !isBlank(prev) && !isBlank(next) && sameParagraph(prev, next)
                && !PhrasePatterns.STARTS_FIELD.matcher(next).find()
                && !PhrasePatterns.STARTS_BULLET.matcher(next).find();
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
        return PhrasePatterns.BAR_CHARS.matcher(PhrasePatterns.CODE.matcher(formatted).replaceAll("")).find();
    }

    /**
     * 翻译提示框各行。等级递进写法（如 "Grants 0→+5 Block Fortune."）会先折算成下一级单值行
     * （"Grants +5 Block Fortune."）进行匹配，随后再将 "0→" 补回对应数值前方。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>折叠等级递进前缀</b>：收集每行中的 {@code 旧值→新值} 并暂替换为新值。</li>
     *   <li><b>执行多行合并翻译</b>：无递进写法时直接翻译；有递进写法时对折叠副本翻译。</li>
     *   <li><b>还原递进前缀</b>：将保存的 {@code 旧值→} 插回对应译文数值之前。</li>
     * </ol>
     */
    public String[] translateLines(List<String> lines, int maxJoin) {
        // 1. 折叠等级递进前缀
        List<List<String[]>> progressions = new ArrayList<>();
        List<String> collapsed = collapseProgressions(lines, progressions);

        // 2. 执行多行合并翻译
        if (collapsed == null) return translateLines0(lines, maxJoin);
        String[] out = translateLines0(collapsed, maxJoin);

        // 3. 还原递进前缀
        restoreProgressions(out, progressions);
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
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>提取可见字符与像素宽度</b>：剥离并记录每个字符前的格式码、激活态和像素宽。</li>
     *   <li><b>计算合法断点优先级</b>：排除标点禁断位与数字范围，标注标点/空格/中英边界权重。</li>
     *   <li><b>搜索均衡切分点</b>：枚举目标行宽寻找最少行数且方差最小的断行方案。</li>
     *   <li><b>重建断行文本</b>：按切分点重放格式码并清理跨行边缘空白。</li>
     * </ol>
     */
    public static List<String> wrapPx(String formatted, int maxPx) {
        List<String> out = new ArrayList<>();
        if (formatted == null) return out;

        // 1. 提取可见字符与像素宽度
        WrapTokens tok = tokenizeForWrap(formatted);
        if (tok.totalPx() <= maxPx || tok.vis().isEmpty()) {
            out.add(formatted);
            return out;
        }

        // 2. 计算合法断点优先级
        int[] prio = computeBreakPriorities(tok.vis());

        // 3. 搜索均衡切分点
        int[] best = findBestCuts(tok.px(), prio, tok.totalPx(), maxPx);

        // 4. 重建断行文本
        return rebuildWrappedLines(tok, best);
    }

    public int size() {
        return size;
    }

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

    private static List<String> collapseProgressions(List<String> lines, List<List<String[]>> progressions) {
        List<String> collapsed = null;
        for (int i = 0; i < lines.size(); i++) {
            Matcher m = PhrasePatterns.PROGRESSION.matcher(lines.get(i));
            if (!m.find()) continue;
            if (collapsed == null) {
                collapsed = new ArrayList<>(lines);
                for (int k = 0; k < lines.size(); k++) progressions.add(new ArrayList<>());
            }
            collapsed.set(i, collapseLineProgressions(m, progressions.get(i)));
        }
        return collapsed;
    }

    private static String collapseLineProgressions(Matcher m, List<String[]> list) {
        m.reset();
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            list.add(new String[] { m.group(1), m.group(4) });
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(3) + m.group(4)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static void restoreProgressions(String[] out, List<List<String[]>> progressions) {
        int head = -1;
        for (int i = 0; i < out.length; i++) {
            if (out[i] != null && out[i] != MERGED) head = i;
            if (out[i] == null || progressions.get(i).isEmpty() || head < 0) continue;
            String t = out[head];
            for (String[] p : progressions.get(i)) {
                String num = p[1].replaceAll("[^\\d.,]", "");
                int at = findProgressionInsertPos(t, num);
                if (at >= 0) t = t.substring(0, at) + p[0] + "→" + t.substring(at);
            }
            out[head] = t;
        }
    }

    /** 将 "0→" 放回其所属数值前方：定位到首个尚未带 "→" 的匹配数字。 */
    private static int findProgressionInsertPos(String t, String num) {
        Matcher v = Pattern.compile("(?:(?<=§[0-9a-fk-or])|(?<![\\d.,]))" + Pattern.quote(num) + "(?![\\d.,])").matcher(t);
        while (v.find()) {
            int b = v.start();
            while (b >= 2 && t.charAt(b - 2) == '§') b -= 2; // 数值前方的颜色代码
            if (b >= 1 && (t.charAt(b - 1) == '+' || t.charAt(b - 1) == '-')) b--;
            if (b >= 1 && t.charAt(b - 1) == '→') continue;
            return b;
        }
        return -1;
    }

    private static WrapTokens tokenizeForWrap(String formatted) {
        StringBuilder vis = new StringBuilder();
        List<String> codesBefore = new ArrayList<>();
        List<String> active = new ArrayList<>();
        List<Integer> px = new ArrayList<>();
        StringBuilder pending = new StringBuilder();
        String act = "";
        boolean bold = false;
        int total = 0;
        for (int i = 0; i < formatted.length(); i++) {
            char c = formatted.charAt(i);
            if (c == '\u00A7' && i + 1 < formatted.length()) {
                char raw = formatted.charAt(++i);
                char code = Character.toLowerCase(raw);
                if (isColorOrResetCode(code)) {
                    act = "";
                    bold = false;
                }
                if (code == 'l') bold = true;
                act += "\u00A7" + raw;
                pending.append('\u00A7').append(raw);
                continue;
            }
            vis.append(c);
            codesBefore.add(pending.toString());
            pending.setLength(0);
            active.add(act);
            int w = charPx(c) + (bold ? 1 : 0);
            px.add(w);
            total += w;
        }
        return new WrapTokens(vis.toString(), codesBefore, active, px, pending.toString(), total);
    }

    private static boolean isColorOrResetCode(char code) {
        return (code >= '0' && code <= '9') || (code >= 'a' && code <= 'f') || code == 'r';
    }

    /** 可选断点优先级：表示在可见字符 i 之前（即 i-1 与 i 之间）断行；0 表示不可断开。 */
    private static int[] computeBreakPriorities(String vis) {
        int n = vis.length();
        int[] prio = new int[n + 1];
        for (int i = 1; i < n; i++) {
            prio[i] = charBreakPriority(vis, i);
        }
        return prio;
    }

    private static int charBreakPriority(String vis, int i) {
        char p = vis.charAt(i - 1);
        char c = vis.charAt(i);
        if (LocalRules.CLOSING.indexOf(c) >= 0 || LocalRules.OPENING.indexOf(p) >= 0) return 0;
        if (c == ' ' || p == ' ') {
            // "60,000 - 225,000"、"+5 ❤"：数值范围以及带图标的数值应保持在同一行
            String around = vis.substring(Math.max(0, i - 2), Math.min(vis.length(), i + 2));
            return around.matches(".*\\d ?[-~] ?\\d.*") ? 0 : 2;
        }
        if (LocalRules.CJK_BREAK_AFTER.indexOf(p) >= 0) return 3;
        if (cjk(p) && cjk(c)) {
            return (LocalRules.SOFT_AFTER.indexOf(p) >= 0 || LocalRules.SOFT_BEFORE.indexOf(c) >= 0) ? 2 : 1;
        }
        if (cjk(p) != cjk(c) && (cjk(p) ? isWordStart(c) : isWordEnd(p))) return 1; // 生命值 / +20
        return 0;
    }

    private static int[] findBestCuts(List<Integer> px, int[] prio, int total, int maxPx) {
        int[] best = null;
        int bestScore = Integer.MAX_VALUE;
        int lines0 = -1;
        int k0 = (total + maxPx - 1) / maxPx;
        for (int target = Math.max(40, total / (k0 + 2)); target <= maxPx; target += 3) {
            int[] cuts = greedy(px, prio, target, maxPx);
            int count = cuts.length + 1;
            if (lines0 < 0) lines0 = count;
            if (count > lines0) continue;
            if (count < lines0) {
                lines0 = count;
                bestScore = Integer.MAX_VALUE;
            }
            int score = score(px, cuts, prio);
            if (score < bestScore) {
                bestScore = score;
                best = cuts;
            }
        }
        return best != null ? best : greedy(px, prio, maxPx, maxPx);
    }

    private static List<String> rebuildWrappedLines(WrapTokens tok, int[] best) {
        List<String> out = new ArrayList<>(best.length + 1);
        int n = tok.vis().length();
        int from = 0;
        for (int k = 0; k <= best.length; k++) {
            int to = k < best.length ? best[k] : n;
            StringBuilder line = new StringBuilder();
            if (k > 0) line.append(tok.active().get(from));
            for (int i = from; i < to; i++) {
                if (i > from || k == 0) line.append(tok.codesBefore().get(i));
                line.append(tok.vis().charAt(i));
            }
            if (k == best.length) line.append(tok.tail());
            String l = line.toString();
            if (k > 0) l = l.replaceFirst("^((?:\u00A7.)*)[ \u00A0]+", "$1");
            out.add(l.replaceAll("[ \u00A0]+((?:\u00A7.)*)$", "$1"));
            from = to;
        }
        return out;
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
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>定位宽空格切分点</b>：扫描 >= 2 个可见空格且不跨越段落首尾的间隔区间。</li>
     *   <li><b>逐段独立翻译与回退</b>：保留各段当前生效颜色代码翻译；若某段无法单独翻译，尝试整行译文与末尾段拼接回退。</li>
     * </ol>
     */
    private String translateSegments(String formatted) {
        // 1. 定位宽空格切分点：[gapStart, gapEnd) 区间仅包含格式码与空格
        List<int[]> gaps = findSegmentGaps(formatted);
        if (gaps.isEmpty()) return null;

        // 2. 逐段独立翻译与回退
        StringBuilder out = new StringBuilder();
        int from = 0;
        String active = "";
        int parts = 0;
        for (int k = 0; k <= gaps.size(); k++) {
            int to = k < gaps.size() ? gaps.get(k)[0] : formatted.length();
            String part = formatted.substring(from, to);
            String tr = translateSingleSegmentPart(part, active, k == 0);
            if (tr == null) {
                return (k == gaps.size() && k > 0)
                        ? lastPartOnly(formatted, gaps.get(k - 1), null)
                        : lastPartFallback(formatted, gaps);
            }
            if (!tr.equals(part)) parts++;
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

    private static List<int[]> findSegmentGaps(String formatted) {
        List<int[]> gaps = new ArrayList<>();
        int i = 0;
        int n = formatted.length();
        int lastVisible = -1;
        while (i < n) {
            char c = formatted.charAt(i);
            if (c == '§' && i + 1 < n) {
                i += 2;
                continue;
            }
            if (c == ' ' || c == '\u00A0') {
                int end = measureWideSpaceGap(formatted, i, lastVisible, gaps);
                i = end;
                continue;
            }
            lastVisible = i;
            i++;
        }
        return gaps;
    }

    private static int measureWideSpaceGap(String formatted, int firstSpace, int lastVisible, List<int[]> gaps) {
        int j = firstSpace;
        int n = formatted.length();
        int spaces = 0;
        while (j < n) {
            char d = formatted.charAt(j);
            if (d == '§' && j + 1 < n) {
                j += 2;
                continue;
            }
            if (d == ' ' || d == '\u00A0') {
                spaces++;
                j++;
                continue;
            }
            break;
        }
        if (spaces >= 2 && lastVisible >= 0 && j < n) {
            // 紧邻下一片段前方的格式码归下一片段所有
            int end = j;
            while (end - 2 >= firstSpace && formatted.charAt(end - 2) == '§') end -= 2;
            gaps.add(new int[] { firstSpace, end });
        }
        return j;
    }

    private String translateSingleSegmentPart(String part, String active, boolean isFirst) {
        String plain = PhrasePatterns.CODE.matcher(part).replaceAll("").trim();
        if (!plain.matches(".*[A-Za-z]{2,}.*")) return part; // 纯数字、图标或 "(0/1k)"
        String withCodes = (isFirst ? "" : active) + part;
        return translate(withCodes.trim().isEmpty() ? part : withCodes);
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
        String lastPlain = PhrasePatterns.CODE.matcher(lastPart).replaceAll("").trim();
        if (!lastPlain.matches(".*[A-Za-z]{2,}.*")) return whole;
        String lastZh = translate(activeCodes(formatted.substring(0, gap[1]), "") + lastPart);
        if (lastZh == null) return whole;
        String lastZhPlain = PhrasePatterns.CODE.matcher(lastZh).replaceAll("").trim();
        String wholePlain = PhrasePatterns.CODE.matcher(whole).replaceAll("");
        if (lastZhPlain.isEmpty() || !wholePlain.replaceAll("\\s+$", "").endsWith(" " + lastZhPlain)) return whole;
        // 在末尾一段译文之前截断整行译文（保留格式码），再拼回原始间距与末尾片段
        int keep = wholePlain.replaceAll("\\s+$", "").length() - lastZhPlain.length() - 1;
        StringBuilder head = new StringBuilder();
        int seen = 0;
        for (int i = 0; i < whole.length() && seen < keep; i++) {
            char c = whole.charAt(i);
            if (c == '§' && i + 1 < whole.length()) {
                head.append(c).append(whole.charAt(++i));
                continue;
            }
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
        if (zh == null) zh = bestTemplate(key, formatted, baseCodes);
        if (zh == null) return translateWholeFallback(formatted);
        if (zh.length() > 0 && zh.charAt(0) == PhrasePatterns.BASE_MARK) {
            int end = zh.indexOf(PhrasePatterns.BASE_MARK, 1);
            baseCodes = zh.substring(1, end);
            zh = zh.substring(end + 1);
        }
        zh = restoreGlyphs(formatted, zh);
        String leadingSpace = leadingWhitespace(PhrasePatterns.CODE.matcher(formatted).replaceAll(""));
        if (zh.startsWith("§")) return leadingSpace + zh;
        return recolour(formatted, leadingSpace + baseCodes + zh, baseCodes);
    }

    private String translateWholeFallback(String formatted) {
        // 列表项（如 "§a✔ §fTalk to Hattie in the Backwater Bayou."、"§7■ Compete in a Trial of Fire."）：
        // 仅翻译符号后面的正文，前置标记符号原样保留
        Matcher item = PhrasePatterns.LIST_MARK.matcher(formatted);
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
        return PhrasePatterns.LABEL_VALUE.matcher(body).matches() ? translateField(body) : null;
    }

    private String statLine(String formatted) {
        Matcher m = PhrasePatterns.STAT_LINE.matcher(formatted);
        if (!m.matches()) return null;
        String rest = m.group(4);
        // 倒计时后缀属于需要翻译的时间单位，而非不可变的属性符号。
        String field = m.group(2).trim();
        if (field.equals("Starts In") || field.equals("Ends In") || field.equals("Time Left")) {
            String countdown = HudText.translate(formatted, "TAB");
            if (countdown != null) return countdown;
        }
        // 标签后仅剩数值、符号与颜色代码，没有需要翻译的英文词
        if (PhrasePatterns.CODE.matcher(rest).replaceAll("").matches(".*[A-Za-z]{2,}.*")) return null;
        String zh = labels.get(m.group(2).trim());
        if (zh == null) return null;
        return m.group(1) + zh + m.group(3) + ":" + rest;
    }

    /** 该行本身正文的颜色：取首个包含字母片段的格式码（若无字母则取首个可见字符的格式码）。 */
    static String textCodes(String formatted) {
        String act = "";
        String first = null;
        for (int i = 0; i < formatted.length(); i++) {
            char c = formatted.charAt(i);
            if (c == '§' && i + 1 < formatted.length()) {
                char code = Character.toLowerCase(formatted.charAt(++i));
                if (isColorOrResetCode(code)) act = "";
                if (code != 'r') act += "§" + formatted.charAt(i);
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
        List<Integer> at = new ArrayList<>();
        String plain = stripCodesWithPositions(formatted, at);
        int[] bounds = findSoleWordBounds(plain);
        if (bounds == null) return null;

        int ps = bounds[0];
        int pe = bounds[1];
        String rest = plain.substring(0, ps) + plain.substring(pe);
        if (rest.matches(".*[A-Za-z]{3,}.*") || !rest.matches(".*[\\d\\p{So}\\uE000-\\uF8FF].*")) {
            return null;
        }
        String phrase = plain.substring(ps, pe);
        String zh = valueTranslator.apply(phrase);
        if (zh == null || zh.equals(phrase) || zh.matches(".*[A-Za-z]{3,}.*")) return null;
        int fs = at.get(ps);
        int fe = at.get(pe - 1) + 1;
        // 名称内部穿插的格式码移至名称最前方
        StringBuilder codesInside = new StringBuilder();
        Matcher cm = PhrasePatterns.CODE.matcher(formatted.substring(fs, fe));
        while (cm.find()) codesInside.append(cm.group());
        return formatted.substring(0, fs) + codesInside + zh + formatted.substring(fe);
    }

    private static String stripCodesWithPositions(String formatted, List<Integer> at) {
        StringBuilder plain = new StringBuilder();
        for (int i = 0; i < formatted.length(); i++) {
            char c = formatted.charAt(i);
            if (c == '§' && i + 1 < formatted.length()) {
                i++;
                continue;
            }
            plain.append(c);
            at.add(i);
        }
        return plain.toString();
    }

    private static int[] findSoleWordBounds(String plain) {
        Matcher w = PhrasePatterns.WORDS.matcher(plain);
        int ps = -1;
        int pe = -1;
        while (w.find()) {
            // 数字后的单位字母（如 "1.5k"、"3x"、"20s"）属于数字的一部分
            if (w.start() > 0 && Character.isDigit(plain.charAt(w.start() - 1)) && w.group().length() <= 2) continue;
            if (ps >= 0) return null;
            ps = w.start();
            pe = w.end();
        }
        return (ps >= 0 && pe - ps >= 3) ? new int[] { ps, pe } : null;
    }

    /**
     * 同一行内包含多个字段（如 "Soulflow Cost: 1 Mana Cost: 90"）：逐段翻译每个 "Label: value"。
     * 除非每一段都能成功翻译，否则返回 null。
     */
    private String splitFields(String formatted) {
        Matcher m = PhrasePatterns.FIELD_START.matcher(formatted);
        List<Integer> cuts = new ArrayList<>();
        int last = 0;
        while (m.find()) {
            // 仅在完整的 "Label: value" 之后切分（上一切分点之后已包含冒号和数值内容），
            // 避免将 "Soulflow Cost:" 误拆为 "Soulflow" + "Cost:"
            String prev = PhrasePatterns.CODE.matcher(formatted.substring(last, m.start(1))).replaceAll("");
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
        if (zh == null) zh = bestTemplate(key, seg, leadCodes(seg));
        if (zh != null) {
            String lead = leadCodes(seg);
            if (zh.length() > 0 && zh.charAt(0) == PhrasePatterns.BASE_MARK) {
                int end = zh.indexOf(PhrasePatterns.BASE_MARK, 1);
                lead = zh.substring(1, end);
                zh = zh.substring(end + 1);
            }
            zh = restoreGlyphs(seg, zh);
            return zh.startsWith("§") ? zh : lead + zh;
        }
        Matcher lv = PhrasePatterns.LABEL_VALUE.matcher(seg);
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
        List<Template> own = buckets.get(bucketKey(key));
        List<Template> any = buckets.get("*");
        String zh = matchTemplates(own, key, formatted, baseCodes, true);
        if (zh == null) zh = matchTemplates(any, key, formatted, baseCodes, true);
        if (zh == null) zh = matchTemplates(own, key, formatted, baseCodes, false);
        if (zh == null) zh = matchTemplates(any, key, formatted, baseCodes, false);
        return zh;
    }

    private static String leadCodes(String formatted) {
        Matcher lead = PhrasePatterns.LEADING_CODES.matcher(formatted);
        return lead.find() ? lead.group(1) : "";
    }

    /** 将语料中使用的通用符号还原为服务器原本的私用区图标。 */
    private static String restoreGlyphs(String original, String zh) {
        Map<Character, Character> back = new HashMap<>();
        for (int i = 0; i < original.length(); i++) {
            Character g = LocalRules.GLYPHS.get(original.charAt(i));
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
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>拆分原文连续色段并检测高亮</b>：按格式码切分原文，不存在非基础高亮色时直接返回。</li>
     *   <li><b>逐段定位并回填高亮色码</b>：翻译或直取符号文本，在译文字符数组对应未着色区间回填色码。</li>
     *   <li><b>重建 {@code §} 格式化字符串</b>：若无改动返回原译文，否则合并相邻相同色码重放输出。</li>
     * </ol>
     */
    private String recolour(String original, String result, String base) {
        // 1. 拆分原文连续色段并检测高亮
        List<String> runCodes = new ArrayList<>();
        List<String> runText = new ArrayList<>();
        splitColorRuns(original, runCodes, runText);
        if (!hasNonBaseHighlight(runCodes, runText, base)) return result;

        // 2. 逐段定位并回填高亮色码
        List<String> codes = new ArrayList<>();
        String plain = charsWithCodes(result, codes);
        int from = 0;
        boolean changed = false;
        for (int k = 0; k < runCodes.size(); k++) {
            String rc = runCodes.get(k);
            if (rc.equals(base)) continue;
            int nextFrom = recolourSingleRun(runText, k, rc, base, plain, codes, from);
            if (nextFrom >= 0) {
                from = nextFrom;
                changed = true;
            }
        }

        // 3. 重建 § 格式化字符串
        return changed ? serializeColoredChars(plain, codes) : result;
    }

    private static void splitColorRuns(String original, List<String> runCodes, List<String> runText) {
        List<String> oc = new ArrayList<>();
        String op = charsWithCodes(original, oc);
        for (int i = 0; i < op.length(); ) {
            int j = i;
            while (j < op.length() && oc.get(j).equals(oc.get(i))) j++;
            runCodes.add(oc.get(i));
            runText.add(op.substring(i, j));
            i = j;
        }
    }

    private static boolean hasNonBaseHighlight(List<String> runCodes, List<String> runText, String base) {
        for (int k = 0; k < runCodes.size(); k++) {
            if (!runCodes.get(k).equals(base) && !runText.get(k).trim().isEmpty()) return true;
        }
        return false;
    }

    private int recolourSingleRun(List<String> runText, int k, String rc, String base,
                                  String plain, List<String> codes, int from) {
        String t = runText.get(k).trim();
        if (t.matches(".*[A-Za-z].*")) t = t.replaceAll("^[.,!?:;(]+|[.,!?:;)]+$", "").trim();
        if (t.isEmpty()) return -1;

        boolean sign = isPunctuationSignRun(t);
        if (sign && t.length() == 1 && ".,!?:;".indexOf(t.charAt(0)) >= 0) return -1;
        String z = resolveRunText(t, sign);
        int at = locateRecolourTarget(runText, k, plain, z, sign, from);
        if (at < 0 || !canOverwriteColor(codes, at, z.length(), base, rc)) return -1;
        for (int j = at; j < at + z.length(); j++) codes.set(j, rc);
        return at + z.length();
    }

    private static boolean isPunctuationSignRun(String t) {
        return !t.matches(".*[A-Za-z].*") && t.chars().allMatch(ch -> ch < 0x80 && !Character.isLetterOrDigit(ch));
    }

    private String resolveRunText(String t, boolean sign) {
        if (!sign && t.matches(".*[A-Za-z].*")) {
            String tr = valueTranslator.apply(t);
            if (tr != null && !tr.equals(t)) return tr;
        }
        return t;
    }

    private static int locateRecolourTarget(List<String> runText, int k, String plain, String z, boolean sign, int from) {
        if (sign) {
            boolean firstRun = runText.subList(0, k).stream().allMatch(r -> r.trim().isEmpty());
            if ((z.equals("+") || z.equals("-")) && !(firstRun && plain.startsWith(z, leadingSpaces(plain)))) {
                for (int j = Math.max(0, from); j + 1 < plain.length(); j++) {
                    if (plain.startsWith(z, j) && Character.isDigit(plain.charAt(j + z.length()))) return j;
                }
                return -1;
            }
            return plain.indexOf(z, from);
        }
        int at = plain.indexOf(z, from);
        return at < 0 ? plain.indexOf(z) : at;
    }

    private static boolean canOverwriteColor(List<String> codes, int at, int len, String base, String rc) {
        for (int j = at; j < at + len; j++) {
            if (!codes.get(j).equals(base) && !codes.get(j).equals(rc)) return false;
        }
        return true;
    }

    private static String serializeColoredChars(String plain, List<String> codes) {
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
            if (isColorOrResetCode(code)) act = "";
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
            if (priceLevel != null) {
                out[i++] = priceLevel;
                continue;
            }
            int next = tryStrictJoinedTranslate(lines, out, i, maxJoin);
            if (next > i) {
                i = next;
                continue;
            }
            out[i] = translate(lines.get(i));
            i++;
        }
        return out;
    }

    private int tryStrictJoinedTranslate(List<String> lines, String[] out, int i, int maxJoin) {
        // 第一行是物品名称：绝不将其与下方的描述行合并
        if (i <= 0 || isBlank(lines.get(i)) || isBar(lines.get(i))) return i;
        int maxJ = findParagraphJoinEnd(lines, i, maxJoin);
        for (int j = maxJ; j > i; j--) {
            StringBuilder joined = new StringBuilder(lines.get(i));
            for (int k = i + 1; k <= j; k++) joined.append(' ').append(lines.get(k));
            String hit = translateStrict(joined.toString());
            if (hit != null) {
                out[i] = hit;
                for (int k = i + 1; k <= j; k++) out[k] = MERGED;
                return j + 1;
            }
        }
        return i;
    }

    private static int findParagraphJoinEnd(List<String> lines, int i, int maxJoin) {
        int maxJ = Math.min(lines.size() - 1, i + Math.max(0, maxJoin - 1));
        // 遇到空行（段落边界）或颜色变化时停止合并
        // （例如 "§fSnow Block" + "§8Common Commodity" 是两段独立内容）；进度条与列表项始终单独成行
        for (int k = i + 1; k <= maxJ; k++) {
            String line = lines.get(k);
            if (OrderBookText.isBoundary(line) || isBlank(line) || !sameParagraph(lines.get(k - 1), line)
                    || PhrasePatterns.STARTS_FIELD.matcher(line).find()
                    || PhrasePatterns.STARTS_BULLET.matcher(line).find()
                    || isBar(line) || rowBoundary(lines.get(k - 1), line)) {
                return k - 1;
            }
        }
        return maxJ;
    }

    /**
     * 列表中的独立行之间不应合并：包括缩进不同的行、以数值或图标开头的缩进行
     * （如 "  +200,000 Coins"、" ⚡ Speed 400"），以及紧跟在以数字结尾行之后的行。
     */
    static boolean rowBoundary(String prev, String next) {
        int a = indent(prev);
        int b = indent(next);
        String np = PhrasePatterns.CODE.matcher(next).replaceAll("").trim();
        String pp = PhrasePatterns.CODE.matcher(prev).replaceAll("").trim();
        if (np.isEmpty() || pp.isEmpty()) return a != b;
        char f = np.charAt(0);
        if (isNumericListBoundary(pp, f, np.charAt(0), a, b)) return true;
        if (isHangingIndentContinuation(pp, f, a, b)) return false;
        if (a != b) return true;
        if (b == 0) return false;
        if (startsWithValueChar(f) || (!Character.isLetter(f) && f != '(' && f != '"' && f != '\'')) return true;
        // 以数字结尾的行（如 "Speed 400"）在此结束，除非下一行以小写字母继续
        return pp.matches(".*(?:\\d[kKM]?|%)$") && !Character.isLowerCase(f);
    }

    private static boolean isNumericListBoundary(String pp, char f, char nextFirst, int a, int b) {
        boolean nextValue = startsWithValueChar(nextFirst);
        boolean prevValue = startsWithValueChar(pp.charAt(0));
        if (b > 0 && nextValue && prevValue && a == b) return true;
        // 无缩进的奖励行（"§8+§c1 Health"）各自独立成行，除非上一行明显尚未结束（如 "+5 Strength and"）
        return nextValue && prevValue && a == b && (f == '+' || f == '-')
                && !pp.matches(".*(?:\\b[a-z][a-z']*|,)$");
    }

    private static boolean isHangingIndentContinuation(String pp, char f, int a, int b) {
        // 尚未完结的句子可继续延伸到更深缩进的下一行
        if (pp.matches(".*(?:\\b[a-z][a-z']*|,)$") && b >= a) return true;
        // 悬挂缩进：列表项折行后的剩余部分比前置标记多出更深缩进
        return b >= a + 2 && !startsWithValueChar(f) && !pp.matches(".*[.!?:：)\\]]$")
                && (Character.isLetter(f) || f == '(');
    }

    private static boolean startsWithValueChar(char c) {
        return c == '+' || c == '-' || Character.isDigit(c);
    }

    /** 统计一行开头的可见空格数。 */
    static int indent(String formatted) {
        int n = 0;
        for (int i = 0; i < formatted.length(); i++) {
            char c = formatted.charAt(i);
            if (c == '§' && i + 1 < formatted.length()) {
                i++;
                continue;
            }
            if (c == ' ' || c == ' ') {
                n++;
                continue;
            }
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
        String p = normalize(prev);
        if (!prevBody && lead.equalsIgnoreCase("§7")) {
            return continuesFromColouredHeader(prev, next, p);
        }
        // 尚未结束的灰色句子或仅开头高亮的未完句子仍延续到下一行
        String lastCol = lastColourIn(prev);
        if (isUnfinishedSentence(p) && (prevBody || (lastCol.equalsIgnoreCase("§7") && p.matches(".*\\b[a-z][a-z']*$")))) {
            return true;
        }
        return lead.equalsIgnoreCase(prevLead) || lead.equalsIgnoreCase(lastCol);
    }

    private static boolean continuesFromColouredHeader(String prev, String next, String p) {
        if (p.isEmpty() || p.matches(".*[.!?。！？:：)\\]]$")) return false;
        if (lastColourIn(prev).equalsIgnoreCase("§7")) return true;
        // 在最后一个灰色单词之前被折行的名称（如 "§9Enchanted Brown Mushroom Block" + "§7Recipe"）
        return normalize(next).matches("[A-Z][a-z]+");
    }

    private static boolean isUnfinishedSentence(String p) {
        return !p.isEmpty() && !p.matches(".*[.!?。！？:：)\\]]$") && !p.matches(".*\\d$");
    }

    private static String lastColourIn(String prev) {
        Matcher m = PhrasePatterns.COLOUR.matcher(prev);
        String last = "";
        while (m.find()) last = m.group();
        return last;
    }

    private static String leadColour(String s) {
        String t = s.replaceFirst("^[\\s\u00a0]+", "");
        String col = "";
        int i = 0;
        while (i + 1 < t.length() && t.charAt(i) == '§') {
            String code = t.substring(i, i + 2);
            if (PhrasePatterns.COLOUR.matcher(code).matches()) col = code;
            i += 2;
        }
        return col;
    }

    /**
     * 仅做整条词条匹配（不走逐字段回退），用于合并折行后的长句查询。
     */
    private String translateStrict(String formatted) {
        String dynamic = RuntimeText.event(formatted);
        if (dynamic != null) return dynamic;
        String key = normalize(formatted);
        if (key.length() < 2) return null;
        if (exact.containsKey(key)) return translate(formatted);
        Matcher lead = PhrasePatterns.LEADING_CODES.matcher(formatted.replaceFirst("^[\\s ]+", ""));
        String baseCodes = lead.find() ? lead.group(1) : "";
        String zh = matchTemplates(buckets.get(bucketKey(key)), key, formatted, baseCodes);
        if (zh == null) zh = matchTemplates(buckets.get("*"), key, formatted, baseCodes);
        if (zh == null) {
            // 折行的列表项（如 "§a✔ §fGive the Carpenter a stack of White" + "§fWool."）：仅翻译标记后的文本
            Matcher item = PhrasePatterns.LIST_MARK.matcher(formatted);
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
            if (!m.matches()) continue;
            List<String> values = collectCapturedValues(t, m, key, requireClean);
            if (values == null) continue;
            if (t.zh.indexOf('§') >= 0) return fill(t.zh, values);
            // 行本身的基础颜色取自模板字面词的颜色，而非行首某个捕获值的颜色
            String lit = literalCodes(formatted, m);
            String base = lit != null ? lit : baseCodes;
            String out = colourValues(fill(t.zh, values), formatted, m, base);
            return base.equals(baseCodes) ? out : PhrasePatterns.BASE_MARK + base + PhrasePatterns.BASE_MARK + out;
        }
        return null;
    }

    private List<String> collectCapturedValues(Template t, Matcher m, String key, boolean requireClean) {
        List<String> values = new ArrayList<>();
        for (int i = 1; i <= m.groupCount(); i++) {
            String v = m.group(i);
            if (!isValidCapturedValue(v) || isInvalidUnitPrefixCapture(key, m.end(i), v)) return null;
            String tv = valueTranslator.apply(v);
            if (requireClean && !clean(tv)) return null;
            // 中文模板自身不带颜色时，保留原值所带的颜色（在此打标，填充后再统一上色）
            if (t.zh.indexOf('§') < 0) {
                tv = PhrasePatterns.MARK_START + String.valueOf((char) ('0' + i)) + tv + PhrasePatterns.MARK_END;
            }
            values.add(tv);
        }
        return values;
    }

    private static boolean isValidCapturedValue(String v) {
        // 占位符只能捕获值（数字、名称、物品），绝不能吞下半个句子、跨句或嵌套另一个 "Label:"。
        return v.length() <= 40 && v.split(" ").length <= 6 && !v.contains(", ")
                && !v.matches(".*[.!?。！？]$")
                && !v.matches(".*[.!?。！？]\\s+\\S.*")
                && !PhrasePatterns.LABEL_INSIDE.matcher(v).find();
    }

    private static boolean isInvalidUnitPrefixCapture(String key, int after, String v) {
        // 紧接在单位字母（"%1$ss"、"%1$sm"、"%1$sx"）前的占位符必须是数字，不能是英文单词
        return after < key.length() && "smhdxk".indexOf(key.charAt(after)) >= 0
                && (after + 1 == key.length() || !Character.isLetter(key.charAt(after + 1)))
                && v.matches(".*[A-Za-z]{2,}.*");
    }

    private static boolean clean(String translatedValue) {
        String p = PhrasePatterns.CODE.matcher(translatedValue).replaceAll("")
                .replaceAll("\\b(?:XP|EXP|SkyBlock|MVP|VIP|NPC|DPS|EHP|RNG|BIN)\\b", "");
        return !PhrasePatterns.LEFT_ENGLISH.matcher(p).find();
    }

    /** 填充顺序占位符 %s 与按索引指定的占位符 %n$s。 */
    static String fill(String zh, List<String> values) {
        Matcher m = PhrasePatterns.PH.matcher(zh);
        StringBuilder sb = new StringBuilder();
        int seq = 0;
        int last = 0;
        while (m.find()) {
            int idx = m.group(1) != null ? Integer.parseInt(m.group(1)) - 1 : seq++;
            String v = idx >= 0 && idx < values.size() ? values.get(idx) : "";
            v = stripOrdinalBeforeDay(zh, m.end(), v);
            sb.append(zh, last, m.start());
            appendValueWithSpacing(sb, v);
            last = skipTrailingChineseSpace(zh, m.end(), v);
        }
        sb.append(zh.substring(last));
        return sb.toString();
    }

    private static String stripOrdinalBeforeDay(String zh, int afterStart, String v) {
        int after = afterStart;
        while (after < zh.length() && zh.charAt(after) == ' ') after++;
        if (after < zh.length() && (zh.charAt(after) == '日' || zh.charAt(after) == '号')) {
            return v.replaceAll("(\\d+)(st|nd|rd|th)(?=$|§|\u0012)", "$1");
        }
        return v;
    }

    private static void appendValueWithSpacing(StringBuilder sb, String v) {
        char vFirst = firstVisible(v, true);
        char before = lastVisible(sb, sb.length());
        if (before != 0 && vFirst != 0) {
            if (han(before) && latinStart(vFirst)) sb.append(' ');
            else if (han(vFirst) && sb.length() > 0 && sb.charAt(sb.length() - 1) == ' '
                    && han(lastVisible(sb, sb.length() - 1))) {
                sb.setLength(sb.length() - 1);
            }
        }
        sb.append(v);
    }

    private static int skipTrailingChineseSpace(String zh, int last, String v) {
        char vLast = firstVisible(v, false);
        char nextChar = last < zh.length() ? firstVisible(zh.substring(last), true) : 0;
        if (vLast == 0 || nextChar == 0) return last;
        if (latinEnd(vLast) && han(nextChar) && zh.charAt(last) != ' ') {
            // 空格由下方调用方拼接到 sb，不修改 zh 索引
            return last;
        }
        if (han(vLast) && zh.charAt(last) == ' ' && last + 1 < zh.length() && han(zh.charAt(last + 1))) {
            return last + 1;
        }
        return last;
    }

    /** 取已填充值的首个（或最后一个）可见字符，跳过颜色代码与颜色标记。 */
    private static char firstVisible(String v, boolean first) {
        return first ? firstVisibleForward(v) : lastVisible(v, v.length());
    }

    private static char firstVisibleForward(String v) {
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '§' || c == PhrasePatterns.MARK_START) {
                i++;
                continue;
            }
            if (c == PhrasePatterns.MARK_END) continue;
            return c;
        }
        return 0;
    }

    private static char lastVisible(CharSequence sb, int end) {
        for (int i = end - 1; i >= 0; i--) {
            char c = sb.charAt(i);
            if (c == PhrasePatterns.MARK_END || c == PhrasePatterns.MARK_START) continue;
            if (i > 0 && (sb.charAt(i - 1) == '§' || sb.charAt(i - 1) == PhrasePatterns.MARK_START)) {
                i--;
                continue;
            }
            return c;
        }
        return 0;
    }

    /** 判断是否为汉字字符（不含标点与图标）。 */
    private static boolean han(char c) {
        return (c >= 0x4E00 && c <= 0x9FFF) || (c >= 0x3400 && c <= 0x4DBF);
    }

    private static boolean latinStart(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '+' || c == '#';
    }

    private static boolean latinEnd(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '%';
    }

    /** 原文中首个不属于任何捕获值的字母所使用的格式码，不存在则返回 null。 */
    private static String literalCodes(String formatted, Matcher m) {
        List<String> codes = new ArrayList<>();
        String plain = charsWithCodes(formatted, codes);
        String folded = fold(plain);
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
                char code = Character.toLowerCase(formatted.charAt(++i));
                if (isColorOrResetCode(code)) act = "";
                if (code != 'r') act += "§" + formatted.charAt(i);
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
            int ms = filled.indexOf(PhrasePatterns.MARK_START, i);
            if (ms < 0) {
                out.append(filled.substring(i));
                break;
            }
            int me = filled.indexOf(PhrasePatterns.MARK_END, ms);
            if (me < 0) {
                out.append(filled.substring(i).replace(String.valueOf(PhrasePatterns.MARK_START), ""));
                break;
            }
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
            out.append(rest, 0, take).append(back);
            i = me + 1 + take;
        }
        return out.toString();
    }

    /** 返回包含 {@code value} 的着色片段信息：{格式码, 值前符号, 值后文本}。 */
    private static String[] colourRun(String formatted, String value) {
        List<String> codesAt = new ArrayList<>();
        String text = foldWithActiveCodes(formatted, codesAt);
        int at = text.indexOf(value);
        if (at < 0) return null;
        String codes = codesAt.get(at);
        int a = at;
        int b = at + value.length();
        while (a > 0 && codesAt.get(a - 1).equals(codes)) a--;
        while (b < text.length() && codesAt.get(b).equals(codes)) b++;
        // 若颜色从值内部才开始变化（如 "+§c8"），则仅保留原句着色的范围
        if (!hasUniformColorRange(codesAt, at, at + value.length(), codes)) {
            return new String[] { codes, "", "", "" };
        }
        String sign = text.substring(a, at).trim();
        if (!sign.matches("[+\\-x#]?")) sign = "";
        String after = b < codesAt.size() ? codesAt.get(b) : "";
        return new String[] { codes, sign, text.substring(at + value.length(), b).replaceAll("\\s+", " "), after };
    }

    private static String foldWithActiveCodes(String formatted, List<String> codesAt) {
        StringBuilder plain = new StringBuilder();
        String active = "";
        for (int i = 0; i < formatted.length(); i++) {
            char c = formatted.charAt(i);
            if (c == '§' && i + 1 < formatted.length()) {
                char code = Character.toLowerCase(formatted.charAt(++i));
                if (isColorOrResetCode(code)) active = "";
                if (code != 'r') active += "§" + formatted.charAt(i);
                continue;
            }
            Character g = LocalRules.GLYPHS.get(c);
            plain.append(g != null ? g : c);
            codesAt.add(active);
        }
        return plain.toString();
    }

    private static boolean hasUniformColorRange(List<String> codesAt, int start, int end, String codes) {
        for (int k = start; k < end && k < codesAt.size(); k++) {
            if (!codesAt.get(k).equals(codes)) return false;
        }
        return true;
    }

    /** 计算紧跟在某个值之后的译文片段 {@code rest} 中，有多少字符对应原句中着色的后缀 {@code suffix}。 */
    private int suffixLength(String rest, String suffix) {
        if (suffix == null || suffix.isEmpty() || suffix.trim().isEmpty()) return 0;
        Matcher sm = Pattern.compile("^(\\s*[^A-Za-z\\s]*)\\s*(.*?)[.,!?:;]?\\s*$").matcher(suffix);
        if (!sm.matches()) return 0;
        String sym = sm.group(1).trim();
        String words = sm.group(2).trim();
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
        for (int i = 0; i < s.length(); i++) {
            Character g = LocalRules.GLYPHS.get(s.charAt(i));
            sb.append(g != null ? g : s.charAt(i));
        }
        return sb.toString();
    }

    /** 默认 Minecraft 字体中字符在 GUI 像素下的近似步进宽度（含 1 像素字距）。 */
    static int charPx(char c) {
        if (c >= 0x2E80 || (c >= 0xE000 && c <= 0xF8FF)) return 9; // CJK、全角标点与服务器私用区图标
        return c < 0x80 ? ASCII_PX[c] : 8;
    }

    private static byte[] buildAsciiPxTable() {
        byte[] table = new byte[128];
        Arrays.fill(table, (byte) 6);
        for (char c : "i!.,:;|'".toCharArray()) table[c] = 2;
        for (char c : "l`".toCharArray()) table[c] = 3;
        for (char c : "It[] ()\"*".toCharArray()) table[c] = 4;
        for (char c : "fk<>{}".toCharArray()) table[c] = 5;
        for (char c : "@~".toCharArray()) table[c] = 7;
        return table;
    }

    private static boolean cjk(char c) {
        return c >= 0x2E80 && c != '\u3000';
    }

    private static boolean isWordStart(char c) {
        return Character.isLetterOrDigit(c) || c == '+' || c == '-' || c == '#' || c == '/';
    }

    private static boolean isWordEnd(char c) {
        return Character.isLetterOrDigit(c) || c == '%' || c == ')';
    }

    /** 当行宽即将超过 {@code target} 时，贪心选择最佳断点。 */
    private static int[] greedy(List<Integer> px, int[] prio, int target, int maxPx) {
        List<Integer> cuts = new ArrayList<>();
        int n = px.size();
        int start = 0;
        int w = 0;
        for (int i = 0; i < n; i++) {
            int charW = px.get(i);
            if (w + charW <= target || i <= start) {
                w += charW;
                continue;
            }
            int cut = findGreedyCut(px, prio, start, i, target);
            if (cut < 0 && w + charW <= maxPx) {
                w += charW;
                continue;
            }
            if (cut < 0) cut = i; // 强制硬断行
            cuts.add(cut);
            w = 0;
            for (int j = cut; j <= i; j++) w += px.get(j);
            start = cut;
        }
        int[] r = new int[cuts.size()];
        for (int k = 0; k < r.length; k++) r[k] = cuts.get(k);
        return r;
    }

    private static int findGreedyCut(List<Integer> px, int[] prio, int start, int i, int target) {
        int cut = -1;
        int cutPrio = 0;
        // 优先在行末 40% 范围内找最佳断点；找不到则放宽到前 1/3 之后的任意位置
        for (int pass = 0; pass < 2 && cut < 0; pass++) {
            int run = 0;
            for (int j = start + 1; j <= i; j++) {
                run += px.get(j - 1);
                boolean far = pass == 0 ? run * 5 >= target * 3 : run * 3 >= target;
                if (prio[j] > 0 && far && prio[j] >= cutPrio) {
                    cut = j;
                    cutPrio = prio[j];
                }
            }
        }
        return cut;
    }

    /** 分数越低越好：行宽更均衡、优先在标点处断行、避免末尾出现过短残行。 */
    private static int score(List<Integer> px, int[] cuts, int[] prio) {
        int n = px.size();
        int from = 0;
        int max = 0;
        int min = Integer.MAX_VALUE;
        int s = 0;
        for (int k = 0; k <= cuts.length; k++) {
            int to = k < cuts.length ? cuts[k] : n;
            int w = 0;
            for (int i = from; i < to; i++) w += px.get(i);
            max = Math.max(max, w);
            min = Math.min(min, w);
            if (k < cuts.length) s += prio[cuts[k]] >= 3 ? 0 : prio[cuts[k]] == 2 ? 10 : 30;
            if (k == cuts.length && w * 3 < max) s += 120; // 惩罚过短的末行
            from = to;
        }
        return s + (max - min);
    }

    /** 获取格式化行中 {@code value} 首次出现位置之前生效的颜色/格式代码。 */
    static String codesBefore(String formatted, String value) {
        List<String> codesAt = new ArrayList<>();
        String plain = foldWithActiveCodes(formatted, codesAt);
        int at = plain.indexOf(value);
        return at >= 0 ? codesAt.get(at) : "";
    }

    private void add(String en, String zh) {
        String key = normalize(en);
        if (key.length() < 2 || zh.isEmpty()) return;
        voteLabel(key, zh);
        Matcher m = PhrasePatterns.PH.matcher(key);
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
        String literal = PhrasePatterns.PH.matcher(key).replaceAll(" ").trim();
        // 诸如 "%s: %s" 会吞掉一切文本；字面部分至少需要有实义单词或非 ASCII 符号（如 "⏣ %s"）。
        boolean symbol = literal.chars().anyMatch(ch -> ch > 0x7F);
        boolean label = literal.matches("[A-Za-z][A-Za-z '\\-]*:[\\s+\\-%x]*");
        int letters = literal.replaceAll("[^A-Za-z]", "").length();
        if (!symbol && !label && letters < 6) return;
        Template t = new Template(Pattern.compile(re.toString()), renumber(key, zh));
        t.literal = PhrasePatterns.PH.matcher(key).replaceAll("").length();
        buckets.computeIfAbsent(bucketKey(key), k -> new ArrayList<>()).add(t);
        size++;
    }

    /** 收集 "Label: value" → "标签: value" 映射，使纯数值属性行可以只翻译标签。 */
    private void voteLabel(String key, String zh) {
        Matcher e = PhrasePatterns.EN_LABEL_ENTRY.matcher(key);
        if (!e.matches()) return;
        // 值部分必须是纯数值/符号而非英文单词（例如 "Damage: 5 per second" 不算纯属性行）
        if (e.group(2).replaceAll("%(?:\\d+\\$)?s", "").matches(".*[A-Za-z]{2,}.*")) return;
        Matcher z = PhrasePatterns.ZH_LABEL_ENTRY.matcher(zh.trim());
        if (!z.matches()) return;
        String label = PhrasePatterns.CODE.matcher(z.group(2)).replaceAll("").trim();
        if (label.isEmpty() || label.matches(".*[A-Za-z]{2,}.*")) return;
        labelVotes.computeIfAbsent(e.group(1).trim(), k -> new HashMap<>()).merge(label, 1, Integer::sum);
    }

    /**
     * 从长语料句中切分出的片段可能保留着原始占位符序号（如仅含一个值的 "for %2$s seconds."）：
     * 改为按英文片段中占位符的实际出现顺序重新编号。
     */
    private static String renumber(String en, String zh) {
        Matcher m = PhrasePatterns.PH.matcher(en);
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
        Matcher z = PhrasePatterns.PH.matcher(zh);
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
        if (PhrasePatterns.PH.matcher(w).find()) return "*";
        return w.toLowerCase(Locale.ROOT);
    }

    private static int visibleUnits(String formatted) {
        String plain = PhrasePatterns.CODE.matcher(formatted).replaceAll("");
        int u = 0;
        for (int i = 0; i < plain.length(); i++) u += plain.charAt(i) >= 0x2E80 ? 2 : 1;
        return u;
    }

    /** 软换行预处理阶段提取出的可见字符序列、格式码及像素宽度。 */
    private record WrapTokens(String vis, List<String> codesBefore, List<String> active,
                              List<Integer> px, String tail, int totalPx) {}

    private static final class Template {
        final Pattern pattern;
        final String zh;
        /** 模板中的字面字符数：越具体的模板越优先尝试。 */
        int literal;

        Template(Pattern pattern, String zh) {
            this.pattern = pattern;
            this.zh = zh;
        }
    }
}

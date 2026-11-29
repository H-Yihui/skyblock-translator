package com.npctranslator.service.lexicon;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.npctranslator.log.ModLog;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 匹配已知的日历、活动格式和完整菜单片段，数字取自当前显示文本。未命中时返回 null。 */
public final class RuntimeText {
    private static final Map<String, String> MENU = new LinkedHashMap<>();
    private static final Map<String, String> EVENTS = new LinkedHashMap<>();
    private static final Map<String, String> PHRASES = new HashMap<>();
    private static final Map<String, String> CROPS = new HashMap<>();
    private static final Map<String, String> ENCHANTS = new HashMap<>();
    private static final Set<String> PRODUCTS = new HashSet<>();
    private static final Map<String, String> CONTEXT = new HashMap<>();
    private static final Pattern DURATION = Pattern.compile("(?:\\d+[dhms](?: |$|!|\\)))+");
    private static final Set<String> TRUNCATED_CATEGORIES = Set.of(
            "Normal Enchantments", "Ultimate Enchantments", "Mountain Rabbits",
            "Country Rabbits", "City Rabbits", "Beach Rabbits", "Forest Rabbits", "Water Rabbits");
    private static final Map<String, String> SEASONS_CN = Map.of(
            "Spring", "春季", "Summer", "夏季", "Autumn", "秋季", "Winter", "冬季");
    private static final List<String> MONTHS_EN = List.of(
            "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec");
    private static final Map<String, String> WEEKDAYS_CN = Map.of(
            "Mon", "周一", "Tue", "周二", "Wed", "周三", "Thu", "周四",
            "Fri", "周五", "Sat", "周六", "Sun", "周日");

    static {
        try (InputStream in = RuntimeText.class.getResourceAsStream(
                "/assets/hypixel-npc-and-items-translate/defaults/runtime_text.json")) {
            if (in != null) {
                JsonObject r = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                        .getAsJsonObject();
                read(r, "menu", MENU);
                read(r, "events", EVENTS);
                read(r, "phrases", PHRASES);
                read(r, "crops", CROPS);
                read(r, "enchantments", ENCHANTS);
                for (JsonElement x : r.getAsJsonArray("products")) {
                    PRODUCTS.add(x.getAsString());
                }
                ModLog.DATA.info("运行时文本规则加载完成：菜单 {} 条，活动 {} 条，短语 {} 条，产物 {} 条",
                        MENU.size(), EVENTS.size(), PHRASES.size(), PRODUCTS.size());
            }
        } catch (Exception e) {
            ModLog.DATA.warn("读取运行时文本规则失败：{}", e.getMessage());
        }
    }

    private RuntimeText() {}

    /**
     * 翻译菜单标题（支持带 {@code " ➜ "} 多级路径、页码前缀及服务端截断长标题候选匹配）。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>直译与单段兜底</b>：优先匹配精确上下文表、突变页头及无路径分隔符的单级菜单名。</li>
     *   <li><b>多级路径逐段翻译</b>：按 {@code " ➜ "} 拆分各段，分别处理引号图标、返回目标、截断附魔与商品前缀。</li>
     *   <li><b>拼接与格式保留</b>：仅当至少一段发生翻译变更时替换原格式化区间，否则返回 null。</li>
     * </ol>
     */
    public static String menu(String raw) {
        View v = new View(raw);
        String t = v.text.trim();

        // 1. 直译与单段兜底：命中上下文表、特定突变页或单段菜单直接返回
        String direct = tryDirectMenu(v, t);
        if (direct != null || !t.contains(" ➜ ")) {
            return direct;
        }

        // 2. 多级路径逐段翻译：逐段剥离引号和图标并匹配对应中文名称
        String[] parts = t.split(" ➜ ", -1);
        String[] translated = new String[parts.length];
        String root = parts[0].replaceFirst("^\\(\\d+/\\d+\\) ", "");
        boolean changed = false;
        for (int i = 0; i < parts.length; i++) {
            translated[i] = translateMenuSegment(parts[i], i, parts.length, t, root);
            changed |= !parts[i].equals(translated[i]);
        }

        // 3. 拼接与格式保留：无实际变更返回 null
        return changed
                ? v.replace(v.text.indexOf(t), v.text.indexOf(t) + t.length(), String.join(" ➜ ", translated))
                : null;
    }

    /**
     * 翻译日期、SkyBlock 活动标签、农作物比赛与倒计时文本。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>静态短语与日历句式</b>：匹配已知固定短语、第 N 天及季节年份格式。</li>
     *   <li><b>活动标签与作物列表</b>：匹配完整活动标题、届数、倒计时前缀及作物名称。</li>
     *   <li><b>倒计时与元数据兜底</b>：处理纯倒计时字段、可兑换宠物、市长选举通知及英文时间戳。</li>
     * </ol>
     */
    public static String event(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        View v = new View(raw);
        String t = v.text.trim();

        // 1. 静态短语与日历句式
        String calendar = translateCalendarLine(raw, v, t);
        if (calendar != null) return calendar;

        // 2. 活动标签与作物列表
        String activity = translateEventAndCrops(raw, t);
        if (activity != null) return activity;

        // 3. 倒计时与元数据兜底
        return translateCountdownOrMeta(raw, v, t);
    }

    private static String tryDirectMenu(View v, String t) {
        if (CONTEXT.containsKey(t)) {
            return v.replace(v.text.indexOf(t), v.text.indexOf(t) + t.length(), CONTEXT.get(t));
        }
        Matcher page = Pattern.compile("^\\((\\d+)/(\\d+)\\) Garden ➜ Mutations$").matcher(t);
        if (page.matches()) {
            return v.replace(v.text.indexOf(t), v.text.indexOf(t) + t.length(),
                    "(" + page.group(1) + "/" + page.group(2) + ") 花园 ➜ 突变植物");
        }
        if (!t.contains(" ➜ ")) {
            String z = known(t);
            return z == null ? null : v.replace(v.text.indexOf(t), v.text.indexOf(t) + t.length(), z);
        }
        return null;
    }

    private static String translateMenuSegment(String part, int index, int totalParts, String fullText, String root) {
        MenuToken tok = stripMenuQuotesAndIcon(part);
        String s = tok.core();
        String z = known(s);
        if (z == null && index == 0 && s.startsWith("To ")) {
            z = translateBackTarget(s.substring(3));
        }
        boolean truncatedTail = z == null && index == totalParts - 1 && fullText.length() >= 29;
        if (truncatedTail && s.length() >= 5) {
            z = resolveTruncatedMenuCandidate(s, root);
        }
        if (z == null && truncatedTail) {
            String quoted = resolveQuotedProductCandidate(part);
            if (quoted != null) return quoted;
        }
        if (z == null) return part;
        String out = (tok.quote() ? "\"" : "") + tok.icon() + z + (tok.close() ? "\"" : "");
        return part.equals(out) ? part : out;
    }

    private static MenuToken stripMenuQuotesAndIcon(String part) {
        String s = part;
        boolean quote = s.startsWith("\"");
        if (quote) s = s.substring(1);
        boolean close = s.endsWith("\"");
        if (close) s = s.substring(0, s.length() - 1);
        String icon = "";
        Matcher iconMatch = Pattern.compile("^([^A-Za-z]+)(.+)$").matcher(s);
        if (iconMatch.matches()) {
            icon = iconMatch.group(1);
            s = iconMatch.group(2);
        }
        return new MenuToken(quote, close, icon, s);
    }

    /** “To Stats ➜ Health”中的返回按钮会注明要返回的菜单。 */
    private static String translateBackTarget(String target) {
        String back = known(target);
        if (back == null) back = TableNames.exact(target);
        return back != null ? "返回" + back : null;
    }

    /** 原版菜单标题截断附魔或商品名称时，从完整菜单映射中查找唯一候选或公共中文前缀。 */
    private static String resolveTruncatedMenuCandidate(String s, String root) {
        if (ENCHANTS.containsKey(root) && root.startsWith(s)) {
            return ENCHANTS.get(root);
        }
        Set<String> candidates = new LinkedHashSet<>();
        for (Map.Entry<String, String> e : MENU.entrySet()) {
            if (isAllowedMenuCandidate(e, s, root)) {
                candidates.add(e.getValue());
            }
        }
        if (candidates.size() == 1) return candidates.iterator().next();
        if (candidates.size() > 1) {
            String common = longestCommonPrefix(candidates);
            if (common.matches("[\\p{IsHan}]{2,}")) return common + "…";
        }
        return null;
    }

    private static boolean isAllowedMenuCandidate(Map.Entry<String, String> e, String prefix, String root) {
        String k = e.getKey();
        if (!k.startsWith(prefix) || k.equals(prefix)) return false;
        if (root.contains("Griffin Upgrade") && !k.contains("Griffin Upgrade")) return false;
        boolean category = TRUNCATED_CATEGORIES.contains(k);
        if (root.contains("Enchantments") && !ENCHANTS.containsKey(k) && !category) return false;
        if (!root.contains("Enchantments") && !PRODUCTS.contains(k) && !category) return false;
        return !e.getValue().replaceAll("\\b[IVXLCDM]+\\b", "").matches(".*[A-Za-z]{2,}.*");
    }

    private static String longestCommonPrefix(Set<String> candidates) {
        String common = candidates.iterator().next();
        for (String c : candidates) {
            int n = 0;
            while (n < common.length() && n < c.length() && common.charAt(n) == c.charAt(n)) n++;
            common = common.substring(0, n);
        }
        return common;
    }

    /** 商品名可能自带引号，而不是被一对引号包裹。 */
    private static String resolveQuotedProductCandidate(String part) {
        Set<String> q = new LinkedHashSet<>();
        for (String product : PRODUCTS) {
            if (product.startsWith(part) && MENU.containsKey(product)) {
                q.add(MENU.get(product));
            }
        }
        return q.size() == 1 ? q.iterator().next() : null;
    }

    private static String translateCalendarLine(String raw, View v, String t) {
        String direct = PHRASES.get(t);
        if (direct != null) {
            return v.replace(v.text.indexOf(t), v.text.indexOf(t) + t.length(), direct);
        }
        Matcher day = Pattern.compile("^Day (\\d+)$").matcher(t);
        if (day.matches()) {
            return replace(raw, "^Day ", m -> "第 ") + " 天";
        }
        Matcher month = Pattern.compile("^(Early |Late )?(Spring|Summer|Autumn|Winter), Year (\\d+)$").matcher(t);
        if (month.matches()) {
            String prefix = month.group(1) == null ? "" : (month.group(1).equals("Early ") ? "初" : "晚");
            String text = prefix + SEASONS_CN.get(month.group(2)) + "，第 " + month.group(3) + " 年";
            return v.replace(v.text.indexOf(t), v.text.indexOf(t) + t.length(), text);
        }
        return null;
    }

    private static String translateEventAndCrops(String raw, String t) {
        String out = raw;
        boolean supported = t.matches("^○ .+");
        // 只匹配完整活动标签，届数、时长和作物列表可选；不任意替换单词。
        for (Map.Entry<String, String> e : EVENTS.entrySet()) {
            String name = e.getKey();
            String core = "(?:\\d+(?:st|nd|rd|th)? )?" + Pattern.quote(name);
            String guard = "^(?:(?:All day: |12:00 am-11:59 pm: |Event: |Next Event: |Current Event: ))?"
                    + core + "(?: \\(.*\\))?(?: ○ .*)?$";
            if (!t.matches(guard)) continue;
            out = replace(out, "(?<![A-Za-z])(?:(\\d+)(?:st|nd|rd|th)? )?" + Pattern.quote(name) + "(?![A-Za-z])",
                    m -> (m.group(1) == null ? "" : "第 " + m.group(1) + " 届 ") + e.getValue());
            out = replace(out, "^(?:All day:|12:00 am-11:59 pm:)", m -> "全天：");
            out = replace(out, "^(?:Event:|Next Event:|Current Event:)",
                    m -> m.group().startsWith("Next") ? "下个活动：" : "活动：");
            supported = true;
            break;
        }
        if (!supported) return null;
        for (Map.Entry<String, String> e : CROPS.entrySet()) {
            out = replace(out, "(?<=○ )" + Pattern.quote(e.getKey()) + "(?=$| ○ | \\()", m -> e.getValue());
        }
        out = units(out);
        return out.equals(raw) ? null : out;
    }

    private static String translateCountdownOrMeta(String raw, View v, String t) {
        String out = raw;
        if (t.startsWith("Starts in: ") || t.startsWith("Event lasts for ") || t.startsWith("Next set of perks in ")) {
            // 仅处理已知的时间字段，不把普通文本中的字母当作时间单位。
            if (!DURATION.matcher(t).find()) return null;
            out = replace(out, "Starts in:", m -> "距开始：");
            out = replace(out, "Event lasts for", m -> "活动持续");
            out = replace(out, "Next set of perks in", m -> "下一组天赋切换倒计时：");
            out = units(out);
        }
        Matcher pet = Pattern.compile("^Pet available: (.+)$").matcher(t);
        if (pet.matches()) {
            String name = TableNames.exact(pet.group(1));
            if (name != null) {
                return v.replace(v.text.indexOf(t), v.text.indexOf(t) + t.length(), "可兑换宠物：" + name);
            }
        }
        if (t.matches("^The mayor has been elected for year \\d+ by the whole SkyBlock community\\.$")) {
            return replace(raw, "^The mayor has been elected for year (\\d+) by the whole SkyBlock community\\.$",
                    m -> "这位市长由全体空岛玩家选出，将在第 " + m.group(1) + " 年履职。");
        }
        out = replace(out,
                "(Mon|Tue|Wed|Thu|Fri|Sat|Sun) (Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec) (\\d{1,2}) (\\d{4}) (\\d{2}:\\d{2}:\\d{2})$",
                m -> m.group(4) + "年" + (MONTHS_EN.indexOf(m.group(2)) + 1) + "月" + m.group(3) + "日 "
                        + WEEKDAYS_CN.get(m.group(1)) + " " + m.group(5));
        return out.equals(raw) ? null : out;
    }

    private static String known(String s) {
        String z = MENU.get(s);
        if (z != null) {
            return z;
        }
        Matcher page = Pattern.compile("^(\\(\\d+/\\d+\\) )(.+)$").matcher(s);
        if (page.matches()) {
            z = known(page.group(2));
            return z == null ? null : page.group(1) + z;
        }
        Matcher slot = Pattern.compile("^(.+) \\((?:Slot #(\\d+)|(\\d+/\\d+))\\)$").matcher(s);
        if (slot.matches()) {
            z = MENU.get(slot.group(1));
            return z == null ? null
                    : z + " (" + (slot.group(2) != null ? "槽位 #" + slot.group(2) : slot.group(3)) + ")";
        }
        Matcher minion = Pattern.compile("^(.+) Minion ([IVXLCDM]+)$").matcher(s);
        if (minion.matches()) {
            z = TableNames.exact(minion.group(1));
            return z == null ? null : z + "小人 " + minion.group(2);
        }
        Matcher m = Pattern.compile("^(.+?) ([IVXLCDM]+)$").matcher(s);
        if (m.matches() && ENCHANTS.containsKey(m.group(1))) {
            return ENCHANTS.get(m.group(1)) + " " + m.group(2);
        }
        return null;
    }

    private static String units(String raw) {
        return replace(raw, "(?<=\\d)([dhms])(?=\\b)",
                m -> Map.of("d", "天", "h", "小时", "m", "分钟", "s", "秒").get(m.group(1)));
    }

    private static String replace(String raw, String re, Function<Matcher, String> f) {
        View v = new View(raw);
        Matcher m = Pattern.compile(re).matcher(v.text);
        List<int[]> spans = new ArrayList<>();
        List<String> values = new ArrayList<>();
        while (m.find()) {
            String s = f.apply(m);
            if (s != null) {
                spans.add(new int[] { m.start(), m.end() });
                values.add(s);
            }
        }
        for (int i = spans.size() - 1; i >= 0; i--) {
            int[] p = spans.get(i);
            raw = new View(raw).replace(p[0], p[1], values.get(i));
        }
        return raw;
    }

    private static void read(JsonObject r, String k, Map<String, String> m) {
        for (Map.Entry<String, JsonElement> e : r.getAsJsonObject(k).entrySet()) {
            m.put(e.getKey(), e.getValue().getAsString());
        }
        if (k.equals("menu") && r.has("context")) {
            for (Map.Entry<String, JsonElement> e : r.getAsJsonObject("context").entrySet()) {
                CONTEXT.put(e.getKey(), e.getValue().getAsString());
            }
        }
    }

    static String enchantment(String name) {
        return ENCHANTS.get(name);
    }

    /** 菜单单段引号与前置图标剥离结果。 */
    private record MenuToken(boolean quote, boolean close, String icon, String core) {}

    // 用去除格式码的文本匹配，再将匹配范围映射回原文，保留替换范围外的格式。
    private static final class View {
        final String raw;
        final String text;
        final int[] p;

        View(String raw) {
            this.raw = raw;
            StringBuilder b = new StringBuilder();
            int[] a = new int[raw.length() + 1];
            int n = 0;
            for (int i = 0; i < raw.length(); i++) {
                if (raw.charAt(i) == '§' && i + 1 < raw.length()) {
                    i++;
                    continue;
                }
                a[n++] = i;
                b.append(raw.charAt(i));
            }
            a[n] = raw.length();
            p = Arrays.copyOf(a, n + 1);
            text = b.toString();
        }

        String replace(int a, int b, String zh) {
            return raw.substring(0, p[a]) + zh + raw.substring(b > a ? p[b - 1] + 1 : p[b]);
        }
    }
}

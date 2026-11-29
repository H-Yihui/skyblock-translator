package com.npctranslator.text;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 Java 文本与模板辅助工具（不依赖任何 Minecraft 类），支持独立单元测试。
 * <ul>
 *   <li>数字归一化："§7Strength: §c+45" → 模板 "§7Strength: §c+{0}"，数字列表 ["45"]。</li>
 *   <li>用于 Prompt 注入的术语表前缀索引匹配。</li>
 *   <li>Prompt 构造、{@code <think>} 思考标签剥离、Base URL 规范化、批量响应解析。</li>
 * </ul>
 */
public final class TranslationUtil {
    // 紧跟在 '§' 后的数字是颜色代码（如 §6），不是数值；示例：1,234,567.89 | 12.5 | 300
    private static final Pattern NUMBER = Pattern.compile(
            "(?<!§)(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\d+)\\}");
    private static final Pattern THINK = Pattern.compile("(?is)<think>.*?</think>");
    private static final Pattern COLOR_CODE = Pattern.compile("(?i)§[0-9a-fk-or]");

    private static final Pattern ENGLISH_WORD = Pattern.compile("[A-Za-z][A-Za-z']+");
    private static final Pattern ROMAN = Pattern.compile("[IVXLCDM]+");
    private static final Pattern RESOURCE_ID = Pattern.compile("^[a-z0-9_.-]+:[a-z0-9_/.-]+$");

    private TranslationUtil() {}

    /** 将文本中的数值归一化为 {0}、{1}... 占位符以便模板复用与缓存。 */
    public static Template normalize(String line) {
        if (line == null || line.isEmpty()) return Template.raw(line == null ? "" : line);
        // 已包含 {n} 占位符的文本会产生歧义，直接原样保留。
        if (PLACEHOLDER.matcher(line).find()) return Template.raw(line);

        Matcher m = NUMBER.matcher(line);
        StringBuilder sb = new StringBuilder();
        List<String> nums = new ArrayList<>();
        int last = 0;
        while (m.find()) {
            sb.append(line, last, m.start());
            sb.append('{').append(nums.size()).append('}');
            nums.add(m.group());
            last = m.end();
        }
        if (nums.isEmpty()) return Template.raw(line);
        sb.append(line.substring(last));
        return new Template(sb.toString(), nums);
    }

    /** 将真实数值还原回已翻译的模板中。 */
    public static String restore(String translatedTemplate, List<String> numbers) {
        if (translatedTemplate == null) return null;
        if (numbers == null || numbers.isEmpty()) return translatedTemplate;
        Matcher m = PLACEHOLDER.matcher(translatedTemplate);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            int idx = Integer.parseInt(m.group(1));
            String rep = idx >= 0 && idx < numbers.size() ? numbers.get(idx) : m.group();
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 当译文与模板包含完全一致的占位符集合时返回 true。 */
    public static boolean placeholdersMatch(String template, String translated) {
        if (translated == null) return false;
        return placeholderSet(template).equals(placeholderSet(translated));
    }

    /**
     * 判断文本行是否仍包含需要交由 AI 翻译的英文内容。罗马数字、物品 ID（如 "minecraft:iron_sword"）
     * 以及仅含少量全大写缩写（如 "按住 SHIFT"、"NPC"）的已翻译中文行会被跳过。
     */
    public static boolean needsTranslation(String text) {
        String s = stripColorCodes(text).trim();
        if (s.isEmpty() || RESOURCE_ID.matcher(s).matches()) return false;
        boolean cjk = s.codePoints().anyMatch(c -> c >= 0x4E00 && c <= 0x9FFF);
        Matcher m = ENGLISH_WORD.matcher(s);
        boolean any = false;
        while (m.find()) {
            String w = m.group();
            if (ROMAN.matcher(w).matches()) continue;
            if (!cjk) return true;
            if (w.length() >= 3 && !w.equals(w.toUpperCase())) return true; // 中文行中仍残留真实英文单词
            any = true;
        }
        return !cjk && any;
    }

    /** 移除所有 § 格式与颜色代码。 */
    public static String stripColorCodes(String s) {
        return s == null ? "" : COLOR_CODE.matcher(s).replaceAll("");
    }

    /** 移除部分推理模型（如 DeepSeek-R1、Qwen3 等）在正式回答前输出的思考块。 */
    public static String stripThink(String s) {
        if (s == null) return null;
        String out = THINK.matcher(s).replaceAll("");
        // 未闭合的 <think> 说明模型在思考中途被截断；若存在 </think> 则丢弃其之前的所有内容。
        int close = out.toLowerCase().lastIndexOf("</think>");
        if (close >= 0) out = out.substring(close + "</think>".length());
        return out.trim();
    }

    /** 兼容 "https://api.x.com"、".../v1"、".../v1/" 或完整的 ".../chat/completions" URL。 */
    public static String chatCompletionsUrl(String base) {
        String b = base == null ? "" : base.trim();
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        if (b.endsWith("/chat/completions")) return b;
        return b + "/chat/completions";
    }

    /**
     * 找出文本中命中的术语表词条（不区分大小写，且不匹配更长单词内部的子串）。
     * 便捷包装方法；面对大型术语表时建议构建一次 {@link GlossaryIndex} 并复用。
     */
    public static Map<String, String> findGlossaryHits(Map<String, String> glossary, String text, int max) {
        return new GlossaryIndex(glossary).hits(text, max);
    }

    /** 构造用于提示框批译或单条聊天翻译的 System Prompt。 */
    public static String buildSystemPrompt(boolean isTooltip, String langName, String customPrompt,
                                           Map<String, String> glossaryHits) {
        StringBuilder sb = new StringBuilder();
        if (isTooltip) {
            sb.append("Translate Minecraft UI text lines (item tooltips, item names, scoreboard sidebar) to ").append(langName).append(".\n")
              .append("RULES:\n")
              .append("1. Keep every Minecraft § colour/format code (e.g. §6, §l) exactly where it is.\n")
              .append("2. Each input line starts with 'ID|'. Return each translated line with the EXACT SAME 'ID|' prefix, one line per input line, same count, same order.\n")
              .append("3. Tokens like {0}, {1} stand for numbers. Keep them unchanged and in the correct position.\n")
              .append("4. Output ONLY the translated lines. No explanations, no code fences.\n")
              .append("5. Translate item, material and gemstone names too, following the glossary (e.g. Topaz Gemstone => 黄玉). ")
              .append("Never return a line unchanged unless it is only a player name, a number or a code.\n");
        } else {
            sb.append("Translate Minecraft NPC chat to ").append(langName).append(".\n")
              .append("RULES:\n")
              .append("1. Keep ALL Minecraft § colour/format codes (like §e, §f, §l, §o) exactly where they are.\n")
              .append("2. Do NOT translate speaker names, player names or prefixes such as [NPC]. Only translate the message content.\n")
              .append("3. Tokens like {0}, {1} stand for numbers. Keep them unchanged.\n")
              .append("4. Output ONLY the final translated line with § codes preserved.\n")
              .append("5. If the message or any part of it is already in ").append(langName)
              .append(", keep that part completely untouched without paraphrasing, rewriting, or changing punctuation. Only translate foreign-language parts.\n");
        }
        if (customPrompt != null && !customPrompt.trim().isEmpty()) {
            sb.append("\nCONTEXT:\n").append(customPrompt.trim()).append('\n');
        }
        if (glossaryHits != null && !glossaryHits.isEmpty()) {
            sb.append("\nGLOSSARY (always use these exact translations for these terms):\n");
            for (Map.Entry<String, String> e : glossaryHits.entrySet()) {
                sb.append(e.getKey()).append(" => ").append(e.getValue()).append('\n');
            }
        }
        return sb.toString();
    }

    /** 构造聊天输入框中翻英的 System Prompt。 */
    public static String buildChatInputSystemPrompt(String langName, String customPrompt) {
        StringBuilder sb = new StringBuilder()
                .append("Translate the user's outgoing Minecraft chat message to ").append(langName).append(".\n")
                .append("RULES:\n")
                .append("1. Output ONLY the translated message. No explanations, labels, quotes or code fences.\n")
                .append("2. Preserve player names, Minecraft and SkyBlock proper nouns, URLs, numbers, emoji and punctuation.\n")
                .append("3. Keep the original tone and meaning. Do not add information or Minecraft formatting codes.\n");
        if (customPrompt != null && !customPrompt.trim().isEmpty()) {
            sb.append("\nCONTEXT:\n").append(customPrompt.trim()).append('\n');
        }
        return sb.toString();
    }

    /** 解析批量响应："0|foo\n1|bar" -> {0: foo, 1: bar}。容忍编号前存在空格或项目符号。 */
    public static Map<Integer, String> parseBatch(String translated, int count) {
        Map<Integer, String> out = new LinkedHashMap<>();
        if (translated == null) return out;
        for (String raw : translated.split("\\r?\\n")) {
            String tLine = raw.trim();
            if (tLine.startsWith("```")) continue;
            int pipeIdx = tLine.indexOf('|');
            if (pipeIdx <= 0) continue;
            String idPart = tLine.substring(0, pipeIdx).replaceAll("[^0-9]", "");
            if (idPart.isEmpty() || idPart.length() > 4) continue;
            int id = Integer.parseInt(idPart);
            if (id < 0 || id >= count || out.containsKey(id)) continue;
            String text = tLine.substring(pipeIdx + 1).trim();
            if (!text.isEmpty()) out.put(id, text);
        }
        return out;
    }

    /** 将多行文本拼装为带行号前缀的批译输入格式。 */
    public static String buildBatch(List<String> lines) {
        StringBuilder batch = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            batch.append(i).append('|').append(lines.get(i)).append('\n');
        }
        return batch.toString();
    }

    private static Set<String> placeholderSet(String s) {
        Set<String> out = new HashSet<>();
        if (s == null) return out;
        Matcher m = PLACEHOLDER.matcher(s);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    /** 将数字替换为 {0}、{1}... 占位符后的文本模板。 */
    public static final class Template {
        public final String text;
        public final List<String> numbers;

        public Template(String text, List<String> numbers) {
            this.text = text;
            this.numbers = numbers;
        }

        /** 构造不包含动态数字的原始模板。 */
        public static Template raw(String text) {
            return new Template(text, Collections.emptyList());
        }

        /** 是否提取到了数值占位符。 */
        public boolean hasNumbers() {
            return !numbers.isEmpty();
        }
    }

    /**
     * 预排序、预转小写的术语索引，用于快速检索（支持数千词条，无需正则）。
     * 长词条优先命中；仅当较短词条出现在所有已命中长词条覆盖范围之外时才会被报告
     * （例如命中 "Crit Damage" 时会屏蔽其内部的 "Damage"）。
     */
    public static final class GlossaryIndex {
        private final String[] keys;
        private final String[] lower;
        private final String[] values;
        private final Map<String, String> exact;

        public GlossaryIndex(Map<String, String> glossary) {
            List<Map.Entry<String, String>> entries = new ArrayList<>();
            Map<String, String> ex = new HashMap<>();
            if (glossary != null) {
                for (Map.Entry<String, String> e : glossary.entrySet()) {
                    String k = e.getKey();
                    if (k == null || e.getValue() == null || k.startsWith("_")) continue;
                    String t = k.trim();
                    if (t.length() < 2) continue;
                    entries.add(new AbstractMap.SimpleEntry<>(t, e.getValue()));
                    ex.put(t, e.getValue());
                }
            }
            entries.sort((a, b) -> b.getKey().length() - a.getKey().length());
            keys = new String[entries.size()];
            lower = new String[entries.size()];
            values = new String[entries.size()];
            for (int i = 0; i < entries.size(); i++) {
                keys[i] = entries.get(i).getKey();
                lower[i] = keys[i].toLowerCase(Locale.ROOT);
                values[i] = entries.get(i).getValue();
            }
            exact = ex;
        }

        /** 精确且区分大小写的查询（用于完整物品名或捕获的变量值）。 */
        public String exact(String term) {
            return term == null ? null : exact.get(term.trim());
        }

        /** 扫描正文并返回最多 max 个不重叠命中的术语映射。 */
        public Map<String, String> hits(String text, int max) {
            Map<String, String> hits = new LinkedHashMap<>();
            if (text == null || keys.length == 0) return hits;
            String plain = stripColorCodes(text).toLowerCase(Locale.ROOT);
            List<int[]> spans = new ArrayList<>();
            for (int i = 0; i < keys.length && hits.size() < max; i++) {
                String k = lower[i];
                int from = 0;
                while (true) {
                    int at = plain.indexOf(k, from);
                    if (at < 0) break;
                    int end = at + k.length();
                    boolean leftOk = at == 0 || !isAsciiLetter(plain.charAt(at - 1)) || !isAsciiLetter(k.charAt(0));
                    boolean rightOk = end >= plain.length() || !isAsciiLetter(plain.charAt(end)) || !isAsciiLetter(k.charAt(k.length() - 1));
                    if (leftOk && rightOk && !covered(spans, at, end)) {
                        hits.put(keys[i], values[i]);
                        spans.add(new int[]{at, end});
                        break;
                    }
                    from = at + 1;
                }
            }
            return hits;
        }

        /** 索引中的有效术语总数。 */
        public int size() { return keys.length; }

        private static boolean isAsciiLetter(char c) {
            return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
        }

        private static boolean covered(List<int[]> spans, int start, int end) {
            for (int[] s : spans) {
                if (start >= s[0] && end <= s[1]) return true;
            }
            return false;
        }
    }
}

package com.npctranslator;

import com.npctranslator.text.ComponentFormatting;
import com.npctranslator.config.ModConfig;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 中文增强版：物品描述的翻译计划。
 * <ul>
 *   <li>短语库 / 附魔列表先翻；</li>
 *   <li>Hypixel 把一句话折成好几行的，先拼回一整句再交给 AI（"View your Skill progression and" + "rewards."）；</li>
 *   <li>整页翻译时，多个物品的缺失句子合并去重后分批并发请求。</li>
 * </ul>
 */
public final class ItemLines {

    private ItemLines() {}


    /** 单个提示框的翻译计划。 */
    public static final class Plan {
        public final List<String> lines;
        /** 短语库 / 附魔列表的匹配结果（被合并吸收的行标记为 {@link PhraseMatcher#MERGED}）。 */
        public final String[] fixed;
        /** 第 i 行用于查询词典的模板；不需要 AI 翻译的行对应为 null。 */
        public final TranslationUtil.Template[] templates;
        /** 第 i 行是否已被拼接进前面某一行（其文本已包含在那一行的模板中）。 */
        public final boolean[] joined;

        Plan(List<String> lines) {
            this.lines = lines;
            int n = lines.size();
            fixed = new String[n];
            templates = new TranslationUtil.Template[n];
            joined = new boolean[n];
        }
    }

    /** 单个提示框的组装结果：完整译文提示框及每行替换映射表。 */
    public record Result(List<Component> tooltip, Map<String, List<Component>> lineMap, boolean changed) {}

    private static final Pattern SENTENCE_END = Pattern.compile(".*[.!?:。！？：]$");
    private static final Pattern LABEL_LINE = Pattern.compile("^[A-Z][A-Za-z' ]{0,25}:(\\s|$).*");
    private static final Pattern BULLET_START = Pattern.compile("^[•◆▸►»›*✦✧▪■□●○◇◈❖➤➜→\\-+].*");
    private static final Pattern COLOR = Pattern.compile("§[0-9a-fA-Fr]");

    public static Plan plan(List<String> lines, boolean usePhrasebook) {
        Plan p = new Plan(lines);
        ModConfig c = ModConfig.INSTANCE;
        int n = lines.size();
        String[] filter = usePhrasebook ? FilterMenuText.overrides(lines) : null;
        if (usePhrasebook) {
            // 启动初期短语库可能仍在后台加载：此处不在渲染线程，稍作等待
            for (int w = 0; w < 80 && !PhraseBook.isReady(); w++) {
                try { Thread.sleep(100); } catch (InterruptedException e) { break; }
            }
            String[] pb = FilterMenuText.translateLines(lines, filter);
            System.arraycopy(pb, 0, p.fixed, 0, n);
            // 仅限碎片界面的规范段落匹配会覆盖局部通用匹配；其余提示框保持原有路径。
            String[] shards = ShardTooltipTranslator.translateLines(lines);
            for (int k = 0; k < n; k++) if (shards[k] != null) p.fixed[k] = shards[k];
        }
        if (usePhrasebook) {
            String rabbitName = FactionRabbitNames.tooltipName(lines);
            if (rabbitName != null) p.fixed[0] = rabbitName;
        }
        boolean[] ai = new boolean[n];
        for (int i = 0; i < n; i++) {
            String parsed = lines.get(i);
            String rule = filter != null && filter[i] != null ? filter[i] : (parsed.isEmpty() ? null : PatternRules.translate(parsed));
            if (rule != null && p.fixed[i] != PhraseMatcher.MERGED) p.fixed[i] = rule;
            // 经过校验的纯附魔行优先于通用词条和意外的重铸拆分。
            // 单独出现的词汇（如 Power、Sunset、Absorb）仍需结合上下文判断。
            String enchant = parsed.isEmpty() ? null : EnchantHints.translateList(parsed);
            if (enchant != null && p.fixed[i] != PhraseMatcher.MERGED) p.fixed[i] = enchant;
            if (p.fixed[i] == null && !parsed.isEmpty() && i == 0) p.fixed[i] = TableNames.translateName(parsed);
            if (p.fixed[i] == null && !parsed.isEmpty()) p.fixed[i] = glossaryName(parsed);
            // 仅包含名称（可能带项目符号或阶级）的行，例如 "▶ Enchanted Ink Sac"、"Missile IV"
            if (p.fixed[i] == null && !parsed.isEmpty()) p.fixed[i] = bulletName(parsed);
            if (p.fixed[i] == null && !parsed.isEmpty()) p.fixed[i] = looseName(parsed);
            ai[i] = !parsed.isEmpty() && p.fixed[i] == null && TranslationUtil.needsTranslation(parsed);
        }
        // 折行长句：将延续前一句的连续 AI 行拼接在一起。
        int i = 0;
        while (i < n) {
            if (!ai[i]) { i++; continue; }
            int j = i;
            int len = plain(lines.get(i)).length();
            // 仅在允许 AI 翻译时拼接折行；否则每行独立查询本地词典
            while (NPCTranslatorClient.aiAllowed() && j + 1 < n && j - i < 5 && ai[j + 1] && continues(lines.get(j), lines.get(j + 1)) && len < 300) {
                j++;
                len += plain(lines.get(j)).length();
            }
            String text;
            if (j > i) {
                StringBuilder sb = new StringBuilder(lines.get(i));
                for (int k = i + 1; k <= j; k++) {
                    sb.append(' ').append(lines.get(k).replaceFirst("^[\\s  ]+", ""));
                    p.joined[k] = true;
                }
                text = sb.toString();
            } else {
                text = lines.get(i);
            }
            p.templates[i] = c.normalizeNumbers ? TranslationUtil.normalize(text) : TranslationUtil.Template.raw(text);
            i = j + 1;
        }
        return p;
    }

    private static final java.util.regex.Pattern BULLET =
            java.util.regex.Pattern.compile("^((?:§[0-9a-fk-or])*\\s*(?:§[0-9a-fk-or])*(?:[▶•‣›◆➜→∙●■◇◈★✦✧✔✖\\-]\\s*(?:§[0-9a-fk-or])*)?)(.+)$");

    /** "▶ Enchanted Ink Sac" / "Missile IV"：术语表中的名称，保留前置符号。 */
    /** "§6Mossy Box §8(Mining)"：名称后括号内带有分类标签。 */
    private static final java.util.regex.Pattern CATEGORY = java.util.regex.Pattern.compile(
            "^(.*?\\S)(\\s*(?:§[0-9a-fk-or])*\\s*\\((?:§[0-9a-fk-or])*)([A-Za-z]+)((?:§[0-9a-fk-or])*\\))\\s*$");
    private static final java.util.Map<String, String> CATEGORIES = java.util.Map.ofEntries(
            java.util.Map.entry("Global", "全局"), java.util.Map.entry("Combat", "战斗"), java.util.Map.entry("Mining", "挖矿"),
            java.util.Map.entry("Foraging", "伐木"), java.util.Map.entry("Farming", "农业"), java.util.Map.entry("Fishing", "钓鱼"),
            java.util.Map.entry("Hunting", "狩猎"), java.util.Map.entry("Enchanting", "附魔"), java.util.Map.entry("Alchemy", "炼药"),
            java.util.Map.entry("Taming", "驯养"), java.util.Map.entry("Carpentry", "木工"), java.util.Map.entry("Runecrafting", "符文"),
            java.util.Map.entry("Social", "社交"), java.util.Map.entry("Dungeoneering", "地牢"), java.util.Map.entry("Forest", "森林"),
            java.util.Map.entry("Water", "水域"));

    private static final java.util.regex.Pattern TO_NAME =
            java.util.regex.Pattern.compile("^((?:§[0-9a-fk-or])*)To ((?:§[0-9a-fk-or])*)(.+)$");
    private static final java.util.regex.Pattern LEVEL_NAME =
            java.util.regex.Pattern.compile("^((?:§[0-9a-fk-or])*)\\[Lv(\\d+)\\] ?(.+)$");

    static String bulletName(String formatted) {
        String plain = TranslationUtil.stripColorCodes(formatted).trim();
        if (plain.length() < 3 || plain.length() > 60) return null;
        java.util.regex.Matcher c = CATEGORY.matcher(formatted);
        if (c.matches() && CATEGORIES.containsKey(c.group(3))) {
            String name = bulletName(c.group(1));
            if (name != null) return name + c.group(2) + CATEGORIES.get(c.group(3)) + c.group(4);
        }
        if (plain.length() > 48) return null;
        // "To Coal"（Bazaar / 收集页的返回按钮）以及 "[Lv70] Rock"（生物名称标签）
        java.util.regex.Matcher to = TO_NAME.matcher(formatted);
        if (to.matches()) {
            String zh = TableNames.translateName(to.group(3));
            if (zh != null) return to.group(1) + "返回" + to.group(2) + zh.replaceFirst("^(?:§[0-9a-fk-or])*", "");
        }
        java.util.regex.Matcher lv = LEVEL_NAME.matcher(formatted);
        if (lv.matches()) {
            String zh = TableNames.translateName(lv.group(3));
            if (zh != null) return lv.group(1) + "[等级 " + lv.group(2) + "] " + zh;
        }
        // 括号内带颜色代码的相同格式："§8[§7Lv1§8] §fCow"
        if (plain.matches("\\[Lv\\d+\\] .+")) {
            int close = formatted.indexOf("] ");
            String zh = close < 0 ? null : TableNames.translateName(formatted.substring(close + 2));
            if (zh != null) return formatted.substring(0, close + 2).replaceFirst("Lv", "等级 ") + zh;
        }
        java.util.regex.Matcher m = BULLET.matcher(formatted);
        if (!m.matches()) return null;
        String zh = TableNames.translateName(m.group(2));
        return zh == null ? null : m.group(1) + zh;
    }

    private static final java.util.regex.Pattern LOOSE = java.util.regex.Pattern.compile(
            "^([^A-Za-z]*?)([A-Za-z][A-Za-z0-9'’.&\\- ]*?[A-Za-z.])((?:\\s+x[\\d,]+(?:-[\\d,]+)?|\\s*\\(\\d[\\d.,]*%\\)|\\s*[✪➊➋➌➍➎]+)*[^A-Za-z]*)$");

    /**
     * 前后带有数字、图标或数量的物品名称（例如 "+27.5  Soft Shadow Assassin Cloak ✪✪✪✪✪"、
     * "■  Rough Ruby Gemstone (40%)"、"Enchanted Ice x1,024"、"20 North Stars"、"Moth Pest"）：
     * 仅就地翻译其中的名称部分，其余前后缀（含颜色代码）原样保留。
     */
    static String looseName(String formatted) {
        StringBuilder plain = new StringBuilder();
        java.util.List<Integer> at = new java.util.ArrayList<>();
        for (int i = 0; i < formatted.length(); i++) {
            char c = formatted.charAt(i);
            if (c == '§' && i + 1 < formatted.length()) { i++; continue; }
            plain.append(c);
            at.add(i);
        }
        String p = plain.toString();
        if (p.trim().length() < 3 || p.trim().length() > 60) return null;
        java.util.regex.Matcher m = LOOSE.matcher(p);
        if (!m.matches()) return null;
        String core = m.group(2).trim();
        // 句末单词（如 "    Fisherman's Hut."）不算独立名称
        if (core.endsWith(".") && !core.matches(".*\\b(?:Mk|Jr|Sr|St)\\.$") || m.group(3).replaceAll("x[\\d,]+(?:-[\\d,]+)?|\\(\\d[\\d.,]*%\\)|\\d[\\d,.]*", "").matches(".*[.!?,:;].*")) return null;
        if (core.length() < 3 || core.split(" ").length > 6) return null;
        int cs = m.start(2) + (m.group(2).length() - m.group(2).replaceFirst("^\\s+", "").length());
        int ce = cs + core.length();
        int fs = at.get(cs), fe = at.get(ce - 1) + 1;
        String inner = formatted.substring(fs, fe);
        if (inner.contains("§")) {
            // 包含不同颜色分段的名称（如 "§fEnchanted Bone Meal §7Trade"）：按各颜色片段分别翻译
            StringBuilder out = new StringBuilder();
            java.util.regex.Matcher cm = java.util.regex.Pattern.compile("((?:§[0-9a-fk-or])*)([^§]*)").matcher(inner);
            boolean ok = true;
            while (cm.find()) {
                if (cm.group().isEmpty()) continue;
                String w = cm.group(2);
                String z = w.trim().isEmpty() ? "" : nameOf(w.trim());
                if (z == null) { ok = false; break; }
                out.append(cm.group(1)).append(z);
            }
            if (ok) return formatted.substring(0, fs) + out + formatted.substring(fe);
        }
        String zh = nameOf(core);
        if (zh == null) return null;
        StringBuilder codesInside = new StringBuilder();
        java.util.regex.Matcher cm = java.util.regex.Pattern.compile("§[0-9a-fk-or]").matcher(inner);
        while (cm.find()) codesInside.append(cm.group());
        return formatted.substring(0, fs) + codesInside + zh + formatted.substring(fe);
    }

    /** 裸名称翻译：依次查询物品表、术语表（支持 "X Crop"、"Y Pest" 等），最后尝试单数形式。 */
    static String nameOf(String core) {
        String z = TableNames.translateName(core);
        if (z != null) z = z.replaceFirst("^(?:§[0-9a-fk-or])*", "").trim();
        if (z == null || z.isEmpty()) {
            String v = PhraseBook.translateValue(core);
            z = v.equals(core) ? null : v;
        }
        if (z == null) z = PhraseBook.suffixWord(core);
        if (z == null && core.length() > 4 && core.endsWith("s") && !core.endsWith("ss")) {
            String one = TableNames.translateName(core.endsWith("ies") ? core.substring(0, core.length() - 3) + "y" : core.substring(0, core.length() - 1));
            if (one != null) z = one.replaceFirst("^(?:§[0-9a-fk-or])*", "").trim();
        }
        if (z == null || z.isEmpty() || z.matches(".*[A-Za-z]{3,}.*")) return null;
        return z;
    }

    /** 整行恰好为单个术语表词条（物品或材料名称）时返回其固定译文。 */
    static String glossaryName(String formatted) {
        String plain = TranslationUtil.stripColorCodes(formatted).trim();
        if (plain.length() < 3 || plain.length() > 48) return null;
        String zh = Glossary.index().exact(plain);
        if (zh == null || zh.equals(plain) || zh.isEmpty()) return null;
        java.util.regex.Matcher lead = java.util.regex.Pattern.compile("^((?:§[0-9a-fk-or])*)").matcher(formatted.trim());
        return (lead.find() ? lead.group(1) : "") + zh;
    }

    private static String plain(String formatted) {
        return TranslationUtil.stripColorCodes(formatted).trim();
    }

    /** 判断 {@code next} 是否为 {@code prev} 中折行句子的延续。 */
    static boolean continues(String prev, String next) {
        if (OrderBookText.isBoundary(prev) || OrderBookText.isBoundary(next)) return false;
        if (PhraseMatcher.isBar(prev) || PhraseMatcher.isBar(next)) return false;
        String a = plain(prev), b = plain(next);
        if (a.length() < 18 || b.isEmpty()) return false;
        if (SENTENCE_END.matcher(a).matches()) return false;
        if (LABEL_LINE.matcher(a).matches() || LABEL_LINE.matcher(b).matches()) return false;
        if (BULLET_START.matcher(b).matches()) return false;
        // 前一行须看似未结束（以小写字母或逗号结尾），或下一行以小写字母开头
        char last = a.charAt(a.length() - 1);
        char first = b.charAt(0);
        boolean unfinished = Character.isLowerCase(last) || last == ',' || last == '，' || Character.isLowerCase(first);
        if (!unfinished) return false;
        // 衔接处颜色一致（同一段描述通常维持相同基础颜色）……
        String lead = leadColor(next);
        if (lead.isEmpty() || lead.equalsIgnoreCase(lastColor(prev)) || lead.equalsIgnoreCase(leadColor(prev))) return true;
        // ……或以高亮数字/词语延续上一句（如 "breaks after" + "§a2,000§7 uses."）
        boolean prevOpen = Character.isLowerCase(last) || last == ',';
        return prevOpen && (Character.isLowerCase(first) || Character.isDigit(first));
    }

    private static String leadColor(String s) {
        String t = s.replaceFirst("^[\\s  ]+", "");
        String col = "";
        int i = 0;
        while (i + 1 < t.length() && t.charAt(i) == '§') {
            String code = t.substring(i, i + 2);
            if (COLOR.matcher(code).matches()) col = code;
            i += 2;
        }
        return col;
    }

    private static String lastColor(String s) {
        java.util.regex.Matcher m = COLOR.matcher(s);
        String col = "";
        while (m.find()) col = m.group();
        return col;
    }

    /** 本次会话中 AI 原样返回的模板集合：重启前不再重复请求。 */
    private static final java.util.Set<String> UNCHANGED = ConcurrentHashMap.newKeySet();

    /** 收集计划中在当前菜单或全局词典里尚无译文的模板。 */
    public static void collectMissing(Plan p, ModConfig.TranslationProvider provider, String menu, Collection<String> into) {
        for (TranslationUtil.Template t : p.templates) {
            if (t == null || UNCHANGED.contains(t.text)) continue;
            String tr = NPCTranslatorClient.dictGet(t.text, provider, menu);
            if (tr == null || tr.isEmpty()) into.add(t.text);
        }
    }

    /** 忽略颜色代码与空白后文本完全相同，说明 AI 未翻译该行。 */
    private static boolean unchanged(String template, String translated) {
        String a = TranslationUtil.stripColorCodes(template).replaceAll("\\s+", " ").trim();
        String b = TranslationUtil.stripColorCodes(translated).replaceAll("\\s+", " ").trim();
        return a.equalsIgnoreCase(b) && TranslationUtil.needsTranslation(template);
    }

    /**
     * 将缺失模板分批提交请求；网络并发完全由共享引擎控制。
     * 结果写入词典。若所有批次均未成功且存在错误，则抛出异常。
     */
    public static int translateMissing(Collection<String> missing, ModConfig.TranslationProvider provider,
                                       int batchSize, String menu) throws Exception {
        return translateMissing(missing, provider, batchSize, null, menu);
    }

    /** 每次请求完成后（含失败请求）报告已处理的行数。 */
    public static int translateMissing(Collection<String> missing, ModConfig.TranslationProvider provider,
                                       int batchSize, java.util.function.IntConsumer progress,
                                       String menu) throws Exception {
        List<String> all = new ArrayList<>(new LinkedHashSet<>(missing));
        if (all.isEmpty() || !NPCTranslatorClient.aiAllowed()) return 0;
        String langCode = NPCTranslatorClient.getEffectiveLanguageCode();
        String targetLang = NPCTranslatorClient.targetLanguageName(langCode);
        String ns = NPCTranslatorClient.dictNs(provider, menu);
        java.util.concurrent.atomic.AtomicReference<Exception> firstError = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicInteger ok = new java.util.concurrent.atomic.AtomicInteger();
        List<CompletableFuture<Void>> tasks = new ArrayList<>();
        for (int i = 0; i < all.size(); i += batchSize) {
            final List<String> chunk = all.subList(i, Math.min(all.size(), i + batchSize));
            CompletableFuture<Map<Integer, String>> request;
            NPCTranslatorClient.MENU_CONTEXT.set(menu);
            try {
                request = NPCTranslatorClient.translateBatchAsync(chunk, langCode, targetLang, provider);
            } finally {
                NPCTranslatorClient.MENU_CONTEXT.remove();
            }
            tasks.add(request.handle((res, failure) -> {
                try {
                    if (failure != null) {
                        Throwable cause = failure instanceof java.util.concurrent.CompletionException
                                && failure.getCause() != null ? failure.getCause() : failure;
                        firstError.compareAndSet(null, cause instanceof Exception e ? e : new IllegalStateException(cause));
                        return null;
                    }
                    int got = 0;
                    for (Map.Entry<Integer, String> e : res.entrySet()) {
                        String template = chunk.get(e.getKey());
                        if (!TranslationUtil.placeholdersMatch(template, e.getValue())) continue;
                        if (unchanged(template, e.getValue())) {
                            UNCHANGED.add(template);
                            HudTranslator.debugLog("AI left the line untranslated: " + template);
                            continue;
                        }
                        TranslationDictionary.put(template, e.getValue(), ns);
                        got++;
                    }
                    ok.addAndGet(got);
                } catch (Exception e) {
                    firstError.compareAndSet(null, e);
                } finally {
                    if (progress != null) progress.accept(chunk.size());
                }
                return null;
            }));
        }
        CompletableFuture.allOf(tasks.toArray(new CompletableFuture[0])).join();
        if (ok.get() > 0) TranslationDictionary.save();
        if (ok.get() == 0 && firstError.get() != null) throw firstError.get();
        return ok.get();
    }

    /** 根据翻译计划与词典结果组装最终提示框。 */
    public static Result assemble(Plan p, ModConfig.TranslationProvider provider, String[] rawOverride, String menu) {
        int n = p.lines.size();
        List<Component> translated = new ArrayList<>();
        Map<String, List<Component>> lineMap = new ConcurrentHashMap<>();
        boolean changed = false;
        String where = menu != null ? menu : "物品";
        int tooltipPx = 0;
        for (String l : p.lines) tooltipPx = Math.max(tooltipPx, PhraseMatcher.widthPx(l));
        for (int i = 0; i < n; i++) {
            String original = p.lines.get(i);
            if (p.fixed[i] != PhraseMatcher.MERGED && !p.joined[i]) {
                boolean has = p.fixed[i] != null;
                if (!has && p.templates[i] != null) {
                    String tr = rawOverride != null && rawOverride[i] != null ? rawOverride[i]
                            : NPCTranslatorClient.dictGet(p.templates[i].text, provider, menu);
                    has = tr != null && !tr.isEmpty();
                }
                Coverage.record(original, has, i == 0 ? "物品名称" : where);
            }
            if (p.fixed[i] == PhraseMatcher.MERGED || p.joined[i]) {
                lineMap.putIfAbsent(original, List.of());
                changed = true;
                continue;
            }
            if (p.fixed[i] != null) {
                List<String> source = new ArrayList<>();
                source.add(original);
                for (int k = i + 1; k < n && p.fixed[k] == PhraseMatcher.MERGED; k++) source.add(p.lines.get(k));
                List<Component> wrapped = new ArrayList<>();
                for (String w : PhraseMatcher.layout(p.fixed[i], source, tooltipPx)) wrapped.add(ComponentFormatting.parseColorCodes(w));
                translated.addAll(wrapped);
                lineMap.put(original, wrapped);
                changed = true;
                continue;
            }
            if (original.isEmpty()) {
                translated.add(Component.empty());
                continue;
            }
            String out = rawOverride != null ? TermFixes.apply(rawOverride[i]) : null;
            TranslationUtil.Template t = p.templates[i];
            if (out == null && t != null) {
                String tr = NPCTranslatorClient.dictGet(t.text, provider, menu);
                if (tr != null && !tr.isEmpty()) out = TranslationUtil.restore(tr, t.numbers);
            }
            if (out != null && !out.isEmpty()) {
                boolean multi = t != null && i + 1 < n && p.joined[i + 1];
                List<Component> comps = multi ? wrap(out) : List.of(ComponentFormatting.parseColorCodes(out));
                translated.addAll(comps);
                lineMap.put(original, comps);
                changed = true;
            } else {
                translated.add(ComponentFormatting.parseColorCodes(original));
                // 未能翻译的整句所包含的后续折行：恢复原样显示
                for (int k = i + 1; k < n && p.joined[k]; k++) {
                    translated.add(ComponentFormatting.parseColorCodes(p.lines.get(k)));
                    lineMap.remove(p.lines.get(k));
                }
            }
        }
        // 未翻译长句的折行部分必须继续保持可见
        for (int i = 0; i < n; i++) {
            if (!p.joined[i]) continue;
            int head = i;
            while (head > 0 && p.joined[head]) head--;
            if (!lineMap.containsKey(p.lines.get(head))) lineMap.remove(p.lines.get(i));
        }
        return new Result(translated, lineMap, changed);
    }

    private static List<Component> wrap(String formatted) {
        List<Component> out = new ArrayList<>();
        for (String w : PhraseMatcher.wrap(formatted, 64)) out.add(ComponentFormatting.parseColorCodes(w));
        return out;
    }
}

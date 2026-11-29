package com.npctranslator.service.item;

import com.npctranslator.config.ModConfig;
import com.npctranslator.config.TranslationPolicy;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.item.domain.ItemLinePlan;
import com.npctranslator.service.item.domain.ItemTooltipResult;
import com.npctranslator.service.lexicon.EnchantHints;
import com.npctranslator.service.lexicon.FactionRabbitNames;
import com.npctranslator.service.lexicon.FilterMenuText;
import com.npctranslator.service.lexicon.Glossary;
import com.npctranslator.service.lexicon.LocalRules;
import com.npctranslator.service.lexicon.OrderBookText;
import com.npctranslator.service.lexicon.PatternRules;
import com.npctranslator.service.lexicon.PhraseBook;
import com.npctranslator.service.lexicon.PhraseMatcher;
import com.npctranslator.service.lexicon.TableNames;
import com.npctranslator.service.lexicon.TermFixes;
import com.npctranslator.service.telemetry.CoverageService;
import com.npctranslator.service.translation.AiTranslationGateway;
import com.npctranslator.service.translation.DictionaryService;
import com.npctranslator.service.translation.domain.TranslationContext;
import com.npctranslator.text.ComponentFormatting;
import com.npctranslator.text.TranslationUtil;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 物品提示框换行规划、模板批量补译与组装器：
 * <ul>
 *   <li>短语库 / 附魔列表 / 碎片表先翻；</li>
 *   <li>Hypixel 折行描述在允许 AI 时拼接为整句，并归一化数值为 {0}；</li>
 *   <li>整页翻译或单物品补译通过 {@link AiTranslationGateway} 提交批译后，按中文像素宽度折行组装。</li>
 * </ul>
 */
public final class ItemLinePlanner {
    private static final Set<String> UNCHANGED = ConcurrentHashMap.newKeySet();

    private ItemLinePlanner() {}

    /**
     * 构建单个提示框的本地规则命中与待译模板规划。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>短语库与专有规则预处理</b>：开启短语库时等待加载就绪并执行过滤菜单、短语库、属性碎片与兔子名规则匹配。</li>
     *   <li><b>逐行固定规则解析与待译标记</b>：逐行应用模式规则、附魔列表、校对名称表及宽松名称匹配，未命中且需翻译者标为 AI 候选。</li>
     *   <li><b>折行合并与数字归一化模板构建</b>：允许 AI 时将语义连续的多行合并为整句，并按配置归一化数字生成模板。</li>
     * </ol>
     */
    public static ItemLinePlan plan(List<String> lines, boolean usePhrasebook) {
        ItemLinePlan p = new ItemLinePlan(lines);

        // 1. 短语库与专有规则预处理：应用过滤菜单、短语库、属性碎片及兔子名称直译
        String[] filter = usePhrasebook ? FilterMenuText.overrides(lines) : null;
        if (usePhrasebook) {
            applyPhrasebookAndSpecialRules(p, lines, filter);
        }

        // 2. 逐行固定规则解析与待译标记：尝试其余本地规则并标记待 AI 翻译行
        boolean[] ai = markAiCandidateLines(p, lines, filter);

        // 3. 折行合并与数字归一化模板构建：合并续行并生成最终模板
        buildAiTemplates(p, lines, ai);
        return p;
    }

    /** 收集计划中在当前菜单或全局词典里尚无译文的模板。 */
    public static void collectMissing(ItemLinePlan p, TranslationProvider provider, String menu, Collection<String> into) {
        for (TranslationUtil.Template t : p.templates) {
            if (t == null || UNCHANGED.contains(t.text)) continue;
            String tr = DictionaryService.getWithFallback(t.text, provider, menu);
            if (tr == null || tr.isEmpty()) into.add(t.text);
        }
    }

    /** 将缺失模板分批提交请求并写入词典。 */
    public static int translateMissing(Collection<String> missing, TranslationProvider provider,
                                       int batchSize, String menu) throws Exception {
        return translateMissing(missing, provider, batchSize, null, menu);
    }

    /** 将缺失模板分批提交请求；每次批次完成回调进度计数器。 */
    public static int translateMissing(Collection<String> missing, TranslationProvider provider,
                                       int batchSize, IntConsumer progress, String menu) throws Exception {
        List<String> all = new ArrayList<>(new LinkedHashSet<>(missing));
        if (all.isEmpty() || !TranslationPolicy.aiAllowed()) return 0;
        String langCode = TranslationPolicy.getEffectiveLanguageCode();
        String targetLang = TranslationPolicy.targetLanguageName(langCode);
        String ns = DictionaryService.namespace(provider, menu);
        TranslationContext ctx = TranslationContext.forTooltip(menu);
        AtomicReference<Exception> firstError = new AtomicReference<>();
        AtomicInteger ok = new AtomicInteger();
        List<CompletableFuture<Void>> tasks = new ArrayList<>();
        long t0 = System.currentTimeMillis();
        ModLog.API.info("开始 AI 批量补译（共 {} 条，接口：{}，命名空间：{}）", all.size(), provider, ns);
        for (int i = 0; i < all.size(); i += batchSize) {
            List<String> chunk = all.subList(i, Math.min(all.size(), i + batchSize));
            CompletableFuture<Map<Integer, String>> request = AiTranslationGateway.translateBatchAsync(
                    chunk, langCode, targetLang, provider, ctx);
            tasks.add(request.handle((res, failure) ->
                    handleBatchResult(chunk, res, failure, firstError, ok, progress, ns)));
        }
        CompletableFuture.allOf(tasks.toArray(new CompletableFuture[0])).join();
        ModLog.API.info("AI 批量补译完成（成功 {}/{} 条，耗时 {} ms）",
                ok.get(), all.size(), System.currentTimeMillis() - t0);
        if (ok.get() > 0) DictionaryService.save();
        if (ok.get() == 0 && firstError.get() != null) throw firstError.get();
        return ok.get();
    }

    /**
     * 根据翻译计划与词典结果组装最终提示框与行级替换映射表。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>行级覆盖率统计</b>：对非合并续行统计本地或词典命中情况并上报 {@link CoverageService}。</li>
     *   <li><b>逐行译文组装</b>：按合并占位、固定规则、空行、模板查库/回退四种情况生成组件并记录 {@code lineMap}。</li>
     *   <li><b>孤立续行映射清理</b>：若合并组首行未产生成果译文，移除其续行的空映射以保持原文完整。</li>
     * </ol>
     */
    public static ItemTooltipResult assemble(ItemLinePlan p, TranslationProvider provider, String[] rawOverride, String menu) {
        int n = p.lines.size();
        List<Component> translated = new ArrayList<>();
        Map<String, List<Component>> lineMap = new ConcurrentHashMap<>();
        boolean changed = false;
        String where = menu != null ? menu : "物品";
        int tooltipPx = maxLineWidthPx(p.lines);

        for (int i = 0; i < n; i++) {
            String original = p.lines.get(i);
            // 1. 行级覆盖率统计：非被合并续行才计入覆盖统计
            recordLineCoverage(p, i, original, provider, rawOverride, menu, where);

            // 2. 逐行译文组装：被合并行记为空映射；固定规则优先；否则查模板词典或保留原文
            if (p.fixed[i] == PhraseMatcher.MERGED || p.joined[i]) {
                lineMap.putIfAbsent(original, List.of());
                changed = true;
            } else if (p.fixed[i] != null) {
                assembleFixedLine(p, i, tooltipPx, translated, lineMap);
                changed = true;
            } else if (original.isEmpty()) {
                translated.add(Component.empty());
            } else {
                changed |= assembleTemplateOrFallback(p, i, provider, rawOverride, menu, translated, lineMap);
            }
        }

        // 3. 孤立续行映射清理：首行未成功翻译时撤销续行隐藏标记
        cleanupOrphanJoinedLines(p, lineMap);
        return new ItemTooltipResult(translated, lineMap, changed);
    }

    /** 翻译带前置列表符号、等级前缀或分类后缀的名称行（亦供 HUD 复用）。 */
    public static String bulletName(String formatted) {
        String plain = TranslationUtil.stripColorCodes(formatted).trim();
        if (plain.length() < 3 || plain.length() > 60) return null;
        String cat = translateCategorySuffix(formatted);
        if (cat != null) return cat;
        if (plain.length() > 48) return null;

        String prefixed = translateLevelOrReturnPrefix(formatted, plain);
        if (prefixed != null) return prefixed;

        Matcher m = ItemLinePatterns.BULLET.matcher(formatted);
        if (!m.matches()) return null;
        String zh = TableNames.translateName(m.group(2));
        return zh == null ? null : m.group(1) + zh;
    }

    /**
     * 翻译前后附带数量、图标或星级后缀的名称行（亦供 HUD 复用）。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>色码剥离与索引映射</b>：提取无色码文本并记录每个可见字符在原字符串中的位置索引。</li>
     *   <li><b>模式匹配与标点过滤</b>：匹配前后缀结构，排除含句末标点或超长词数的描述句。</li>
     *   <li><b>核心词段翻译还原</b>：定位核心名词在原文中的切片，含内嵌色码时逐段翻译，否则提取色码统一拼接。</li>
     * </ol>
     */
    public static String looseName(String formatted) {
        // 1. 色码剥离与索引映射：建立纯文本与原格式化字符串的下标映射
        List<Integer> at = new ArrayList<>();
        String p = stripColorWithIndexMap(formatted, at);
        if (p.trim().length() < 3 || p.trim().length() > 60) return null;

        // 2. 模式匹配与标点过滤：匹配宽松名称结构并过滤非名称句式
        Matcher m = ItemLinePatterns.LOOSE.matcher(p);
        if (!m.matches()) return null;
        String core = m.group(2).trim();
        if (hasDisallowedLoosePunctuation(m, core)) return null;

        // 3. 核心词段翻译还原：反查原格式化区间，按是否含内嵌色码分别翻译拼接
        int cs = m.start(2) + (m.group(2).length() - m.group(2).replaceFirst("^\\s+", "").length());
        int fs = at.get(cs);
        int fe = at.get(cs + core.length() - 1) + 1;
        String inner = formatted.substring(fs, fe);
        if (inner.contains("§")) {
            String colored = translateColoredInnerSegments(inner);
            if (colored != null) return formatted.substring(0, fs) + colored + formatted.substring(fe);
        }
        String zh = nameOf(core);
        if (zh == null) return null;
        return formatted.substring(0, fs) + extractColorCodes(inner) + zh + formatted.substring(fe);
    }

    private static void applyPhrasebookAndSpecialRules(ItemLinePlan p, List<String> lines, String[] filter) {
        for (int w = 0; w < 80 && !PhraseBook.isReady(); w++) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                break;
            }
        }
        String[] pb = FilterMenuText.translateLines(lines, filter);
        System.arraycopy(pb, 0, p.fixed, 0, lines.size());
        String[] shards = ShardTranslationService.translateLines(lines);
        for (int k = 0; k < lines.size(); k++) {
            if (shards[k] != null) p.fixed[k] = shards[k];
        }
        String rabbitName = FactionRabbitNames.tooltipName(lines);
        if (rabbitName != null) p.fixed[0] = rabbitName;
    }

    private static boolean[] markAiCandidateLines(ItemLinePlan p, List<String> lines, String[] filter) {
        int n = lines.size();
        boolean[] ai = new boolean[n];
        for (int i = 0; i < n; i++) {
            String parsed = lines.get(i);
            p.fixed[i] = resolveFixedLine(i, parsed, p.fixed[i], filter);
            ai[i] = !parsed.isEmpty() && p.fixed[i] == null && TranslationUtil.needsTranslation(parsed);
        }
        return ai;
    }

    private static String resolveFixedLine(int index, String parsed, String current, String[] filter) {
        String out = current;
        String rule = filter != null && filter[index] != null
                ? filter[index]
                : (parsed.isEmpty() ? null : PatternRules.translate(parsed));
        if (rule != null && out != PhraseMatcher.MERGED) out = rule;
        String enchant = parsed.isEmpty() ? null : EnchantHints.translateList(parsed);
        if (enchant != null && out != PhraseMatcher.MERGED) out = enchant;
        if (out != null || parsed.isEmpty()) return out;

        if (index == 0) out = TableNames.translateName(parsed);
        if (out == null) out = glossaryName(parsed);
        if (out == null) out = bulletName(parsed);
        if (out == null) out = looseName(parsed);
        return out;
    }

    private static String glossaryName(String formatted) {
        String plain = TranslationUtil.stripColorCodes(formatted).trim();
        if (plain.length() < 3 || plain.length() > 48) return null;
        String zh = Glossary.index().exact(plain);
        if (zh == null || zh.equals(plain) || zh.isEmpty()) return null;
        Matcher lead = Pattern.compile("^((?:§[0-9a-fk-or])*)").matcher(formatted.trim());
        return (lead.find() ? lead.group(1) : "") + zh;
    }

    private static void buildAiTemplates(ItemLinePlan p, List<String> lines, boolean[] ai) {
        ModConfig c = ModConfig.INSTANCE;
        boolean normalize = c == null || c.api.normalizeNumbers;
        int n = lines.size();
        int i = 0;
        while (i < n) {
            if (!ai[i]) {
                i++;
                continue;
            }
            int end = mergeContinuationLines(lines, ai, i, p);
            String text = joinMergedLines(lines, i, end);
            p.templates[i] = normalize ? TranslationUtil.normalize(text) : TranslationUtil.Template.raw(text);
            i = end + 1;
        }
    }

    private static int mergeContinuationLines(List<String> lines, boolean[] ai, int start, ItemLinePlan p) {
        int j = start;
        int len = plain(lines.get(start)).length();
        while (TranslationPolicy.aiAllowed() && j + 1 < lines.size() && j - start < 5 && ai[j + 1]
                && continues(lines.get(j), lines.get(j + 1)) && len < 300) {
            j++;
            len += plain(lines.get(j)).length();
            p.joined[j] = true;
        }
        return j;
    }

    private static String joinMergedLines(List<String> lines, int start, int end) {
        if (end <= start) return lines.get(start);
        StringBuilder sb = new StringBuilder(lines.get(start));
        for (int k = start + 1; k <= end; k++) {
            sb.append(' ').append(lines.get(k).replaceFirst("^[\\s  ]+", ""));
        }
        return sb.toString();
    }

    private static boolean continues(String prev, String next) {
        String a = plain(prev);
        String b = plain(next);
        if (!isContinuationBoundary(prev, next, a, b)) return false;
        char last = a.charAt(a.length() - 1);
        char first = b.charAt(0);
        boolean unfinished = Character.isLowerCase(last) || last == ',' || last == '，' || Character.isLowerCase(first);
        return unfinished && hasCompatibleColor(prev, next, last, first);
    }

    private static boolean isContinuationBoundary(String prev, String next, String a, String b) {
        if (OrderBookText.isBoundary(prev) || OrderBookText.isBoundary(next)) return false;
        if (PhraseMatcher.isBar(prev) || PhraseMatcher.isBar(next)) return false;
        if (a.length() < 18 || b.isEmpty()) return false;
        if (ItemLinePatterns.SENTENCE_END.matcher(a).matches()) return false;
        if (ItemLinePatterns.LABEL_LINE.matcher(a).matches() || ItemLinePatterns.LABEL_LINE.matcher(b).matches()) {
            return false;
        }
        return !ItemLinePatterns.BULLET_START.matcher(b).matches();
    }

    private static boolean hasCompatibleColor(String prev, String next, char last, char first) {
        String lead = leadColor(next);
        if (lead.isEmpty() || lead.equalsIgnoreCase(lastColor(prev)) || lead.equalsIgnoreCase(leadColor(prev))) {
            return true;
        }
        boolean prevOpen = Character.isLowerCase(last) || last == ',';
        return prevOpen && (Character.isLowerCase(first) || Character.isDigit(first));
    }

    private static String leadColor(String s) {
        String t = s.replaceFirst("^[\\s  ]+", "");
        String col = "";
        int i = 0;
        while (i + 1 < t.length() && t.charAt(i) == '§') {
            String code = t.substring(i, i + 2);
            if (ItemLinePatterns.COLOR.matcher(code).matches()) col = code;
            i += 2;
        }
        return col;
    }

    private static String lastColor(String s) {
        Matcher m = ItemLinePatterns.COLOR.matcher(s);
        String col = "";
        while (m.find()) col = m.group();
        return col;
    }

    private static Void handleBatchResult(List<String> chunk, Map<Integer, String> res, Throwable failure,
                                          AtomicReference<Exception> firstError, AtomicInteger ok,
                                          IntConsumer progress, String ns) {
        try {
            if (failure != null) {
                Throwable cause = failure instanceof CompletionException && failure.getCause() != null
                        ? failure.getCause()
                        : failure;
                firstError.compareAndSet(null, cause instanceof Exception e ? e : new IllegalStateException(cause));
                return null;
            }
            int got = 0;
            for (Map.Entry<Integer, String> e : res.entrySet()) {
                String template = chunk.get(e.getKey());
                if (!TranslationUtil.placeholdersMatch(template, e.getValue())) continue;
                if (unchanged(template, e.getValue())) {
                    UNCHANGED.add(template);
                    ModLog.DEBUG.info("AI left the line untranslated: {}", template);
                    continue;
                }
                DictionaryService.put(template, e.getValue(), ns);
                ModLog.API.info("  [AI 批译] {} => {}",
                        TranslationUtil.stripColorCodes(template),
                        TranslationUtil.stripColorCodes(e.getValue()));
                got++;
            }
            ok.addAndGet(got);
        } catch (Exception e) {
            firstError.compareAndSet(null, e);
        } finally {
            if (progress != null) progress.accept(chunk.size());
        }
        return null;
    }

    private static boolean unchanged(String template, String translated) {
        String a = TranslationUtil.stripColorCodes(template).replaceAll("\\s+", " ").trim();
        String b = TranslationUtil.stripColorCodes(translated).replaceAll("\\s+", " ").trim();
        return a.equalsIgnoreCase(b) && TranslationUtil.needsTranslation(template);
    }

    private static int maxLineWidthPx(List<String> lines) {
        int tooltipPx = 0;
        for (String l : lines) tooltipPx = Math.max(tooltipPx, PhraseMatcher.widthPx(l));
        return tooltipPx;
    }

    private static void recordLineCoverage(ItemLinePlan p, int i, String original, TranslationProvider provider,
                                           String[] rawOverride, String menu, String where) {
        if (p.fixed[i] == PhraseMatcher.MERGED || p.joined[i]) return;
        boolean has = p.fixed[i] != null;
        if (!has && p.templates[i] != null) {
            String tr = rawOverride != null && rawOverride[i] != null
                    ? rawOverride[i]
                    : DictionaryService.getWithFallback(p.templates[i].text, provider, menu);
            has = tr != null && !tr.isEmpty();
        }
        CoverageService.record(original, has, i == 0 ? "物品名称" : where);
    }

    private static void assembleFixedLine(ItemLinePlan p, int i, int tooltipPx,
                                          List<Component> translated, Map<String, List<Component>> lineMap) {
        String original = p.lines.get(i);
        List<String> source = new ArrayList<>();
        source.add(original);
        for (int k = i + 1; k < p.lines.size() && p.fixed[k] == PhraseMatcher.MERGED; k++) {
            source.add(p.lines.get(k));
        }
        List<Component> wrapped = new ArrayList<>();
        for (String w : PhraseMatcher.layout(p.fixed[i], source, tooltipPx)) {
            wrapped.add(ComponentFormatting.parseColorCodes(w));
        }
        translated.addAll(wrapped);
        lineMap.put(original, wrapped);
    }

    private static boolean assembleTemplateOrFallback(ItemLinePlan p, int i, TranslationProvider provider,
                                                      String[] rawOverride, String menu,
                                                      List<Component> translated, Map<String, List<Component>> lineMap) {
        String original = p.lines.get(i);
        String out = rawOverride != null ? TermFixes.apply(rawOverride[i]) : null;
        TranslationUtil.Template t = p.templates[i];
        if (out == null && t != null) {
            String tr = DictionaryService.getWithFallback(t.text, provider, menu);
            if (tr != null && !tr.isEmpty()) out = TranslationUtil.restore(tr, t.numbers);
        }
        if (out != null && !out.isEmpty()) {
            boolean multi = t != null && i + 1 < p.lines.size() && p.joined[i + 1];
            List<Component> comps = multi ? wrap(out) : List.of(ComponentFormatting.parseColorCodes(out));
            translated.addAll(comps);
            lineMap.put(original, comps);
            return true;
        }
        translated.add(ComponentFormatting.parseColorCodes(original));
        for (int k = i + 1; k < p.lines.size() && p.joined[k]; k++) {
            translated.add(ComponentFormatting.parseColorCodes(p.lines.get(k)));
            lineMap.remove(p.lines.get(k));
        }
        return false;
    }

    private static void cleanupOrphanJoinedLines(ItemLinePlan p, Map<String, List<Component>> lineMap) {
        for (int i = 0; i < p.lines.size(); i++) {
            if (!p.joined[i]) continue;
            int head = i;
            while (head > 0 && p.joined[head]) head--;
            if (!lineMap.containsKey(p.lines.get(head))) lineMap.remove(p.lines.get(i));
        }
    }

    private static String translateCategorySuffix(String formatted) {
        Matcher c = ItemLinePatterns.CATEGORY.matcher(formatted);
        if (!c.matches() || !LocalRules.ITEM_CATEGORIES.containsKey(c.group(3))) return null;
        String name = bulletName(c.group(1));
        return name == null ? null : name + c.group(2) + LocalRules.ITEM_CATEGORIES.get(c.group(3)) + c.group(4);
    }

    private static String translateLevelOrReturnPrefix(String formatted, String plain) {
        Matcher to = ItemLinePatterns.TO_NAME.matcher(formatted);
        if (to.matches()) {
            String zh = TableNames.translateName(to.group(3));
            if (zh != null) return to.group(1) + "返回" + to.group(2) + zh.replaceFirst("^(?:§[0-9a-fk-or])*", "");
        }
        Matcher lv = ItemLinePatterns.LEVEL_NAME.matcher(formatted);
        if (lv.matches()) {
            String zh = TableNames.translateName(lv.group(3));
            if (zh != null) return lv.group(1) + "[等级 " + lv.group(2) + "] " + zh;
        }
        if (plain.matches("\\[Lv\\d+\\] .+")) {
            int close = formatted.indexOf("] ");
            String zh = close < 0 ? null : TableNames.translateName(formatted.substring(close + 2));
            if (zh != null) return formatted.substring(0, close + 2).replaceFirst("Lv", "等级 ") + zh;
        }
        return null;
    }

    private static String stripColorWithIndexMap(String formatted, List<Integer> at) {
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

    private static boolean hasDisallowedLoosePunctuation(Matcher m, String core) {
        if (core.length() < 3 || core.split(" ").length > 6) return true;
        if (core.endsWith(".") && !core.matches(".*\\b(?:Mk|Jr|Sr|St)\\.$")) return true;
        return m.group(3).replaceAll("x[\\d,]+(?:-[\\d,]+)?|\\(\\d[\\d.,]*%\\)|\\d[\\d,.]*", "")
                .matches(".*[.!?,:;].*");
    }

    private static String translateColoredInnerSegments(String inner) {
        StringBuilder out = new StringBuilder();
        Matcher cm = Pattern.compile("((?:§[0-9a-fk-or])*)([^§]*)").matcher(inner);
        while (cm.find()) {
            if (cm.group().isEmpty()) continue;
            String w = cm.group(2);
            String z = w.trim().isEmpty() ? "" : nameOf(w.trim());
            if (z == null) return null;
            out.append(cm.group(1)).append(z);
        }
        return out.toString();
    }

    private static String extractColorCodes(String inner) {
        StringBuilder codesInside = new StringBuilder();
        Matcher cm = Pattern.compile("§[0-9a-fk-or]").matcher(inner);
        while (cm.find()) codesInside.append(cm.group());
        return codesInside.toString();
    }

    private static String nameOf(String core) {
        String z = TableNames.translateName(core);
        if (z != null) z = z.replaceFirst("^(?:§[0-9a-fk-or])*", "").trim();
        if (z == null || z.isEmpty()) {
            String v = PhraseBook.translateValue(core);
            z = v.equals(core) ? null : v;
        }
        if (z == null) z = PhraseBook.suffixWord(core);
        if (z == null && core.length() > 4 && core.endsWith("s") && !core.endsWith("ss")) {
            String singular = core.endsWith("ies")
                    ? core.substring(0, core.length() - 3) + "y"
                    : core.substring(0, core.length() - 1);
            String one = TableNames.translateName(singular);
            if (one != null) z = one.replaceFirst("^(?:§[0-9a-fk-or])*", "").trim();
        }
        if (z == null || z.isEmpty() || z.matches(".*[A-Za-z]{3,}.*")) return null;
        return z;
    }

    private static String plain(String formatted) {
        return TranslationUtil.stripColorCodes(formatted).trim();
    }

    private static List<Component> wrap(String formatted) {
        List<Component> out = new ArrayList<>();
        for (String w : PhraseMatcher.wrap(formatted, 64)) out.add(ComponentFormatting.parseColorCodes(w));
        return out;
    }
}

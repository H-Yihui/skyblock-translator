package com.npctranslator.service.telemetry;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.npctranslator.config.ModPaths;
import com.npctranslator.config.TranslationPolicy;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.lexicon.OrderBookText;
import com.npctranslator.service.lexicon.PhraseBook;
import com.npctranslator.service.lexicon.PhraseMatcher;
import com.npctranslator.service.lexicon.TableNames;
import com.npctranslator.text.ComponentFormatting;
import com.npctranslator.text.TranslationUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 原文采集服务：将游戏内展示的所有英文文本（物品名称与描述、菜单标题、侧边栏、Tab 列表、
 * 屏幕标题、动作栏、Boss 血条、聊天、名称标签及其他模组提示）无论是否已翻译均去重记录至
 * {@code config/npcTranslator/text.tsv} 与 {@code tooltips.jsonl}。
 */
public final class CollectorService {
    public static final String ITEM_NAME = "物品名称";
    public static final String ITEM_LINE = "物品描述";
    public static final String MENU_TITLE = "菜单标题";
    public static final String SIDEBAR = "侧边栏";
    public static final String TAB = "Tab列表";
    public static final String TITLE = "屏幕标题";
    public static final String SUBTITLE = "屏幕副标题";
    public static final String ACTION_BAR = "动作栏";
    public static final String BOSS_BAR = "Boss血条";
    public static final String CHAT = "聊天";
    public static final String ITEM_SENTENCE = "物品描述（整句）";
    public static final String WORLD = "名称与悬浮文字";
    public static final String MOD_TEXT = "其他模组提示";
    public static final String PRICE_TABLE = "价格表格";
    public static final String BOOK = "书本";
    public static final String HOVER = "悬停提示";

    public static final File FILE = ModPaths.COLLECTED_TEXT.toFile();
    public static final File SAMPLES = ModPaths.TOOLTIP_SAMPLES.toFile();

    private static final File OLD_FILE = ModPaths.LEGACY_MENU_TEXT.toFile();
    private static final Set<String> SEEN = ConcurrentHashMap.newKeySet();
    private static final Set<String> RAW = ConcurrentHashMap.newKeySet();
    private static final Map<String, AtomicInteger> TOTAL = new ConcurrentHashMap<>();
    private static final Map<String, AtomicInteger> ADDED = new ConcurrentHashMap<>();
    private static final ConcurrentLinkedQueue<String> PENDING = new ConcurrentLinkedQueue<>();
    private static final AtomicLong CAPTURE_GENERATION = new AtomicLong();
    private static final ThreadPoolExecutor CAPTURES = new ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(8192), r -> {
                Thread t = new Thread(r, "NPCTranslator-TextCapture");
                t.setDaemon(true);
                return t;
            });
    private static final ScheduledExecutorService FLUSHER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "NPCTranslator-TextFlush");
        t.setDaemon(true);
        return t;
    });
    private static final Set<String> SAMPLE_KEYS = new HashSet<>();

    private static volatile boolean loaded = false;
    private static volatile long lastFlush = 0;
    private static boolean samplesLoaded = false;
    private static volatile Pattern selfName;
    private static volatile boolean selfNameLooked = false;
    private static volatile Set<String> lastCollectedItemLines = Collections.emptySet();
    private static volatile long lastCollectedItemAt = 0;

    static {
        FLUSHER.scheduleWithFixedDelay(CollectorService::flush, 2, 2, TimeUnit.SECONDS);
    }

    private CollectorService() {}

    /** 采集悬停物品提示框及其整句拼接样本。 */
    public static void collectTooltip(List<Component> tooltip, String menu) {
        if (!enabled() || tooltip == null || tooltip.isEmpty()) return;
        try {
            Set<String> seen = new HashSet<>();
            for (Component c : tooltip) seen.add(c.getString());
            lastCollectedItemLines = seen;
            lastCollectedItemAt = System.currentTimeMillis();
            String where = menu != null ? menu : "背包";
            List<String> lines = new ArrayList<>(tooltip.size());
            for (int i = 0; i < tooltip.size(); i++) {
                String f = ComponentFormatting.toFormattedString(tooltip.get(i)).trim();
                lines.add(f);
                if (!f.isEmpty()) {
                    record(i == 0 ? ITEM_NAME : ITEM_LINE, where, f, null);
                }
            }
            recordSentences(where, lines);
            recordTooltip(where, lines);
        } catch (Throwable ignored) {
        }
    }

    /** 返回最近一次在物品钩子中采集到的纯文本行集合（用于区分渲染附加行，250ms 内有效）。 */
    public static Set<String> recentItemLines() {
        return System.currentTimeMillis() - lastCollectedItemAt < 250
                ? lastCollectedItemLines
                : Collections.emptySet();
    }

    /**
     * 记录完整提示框样式样本至 {@code tooltips.jsonl}。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>前置开关与中文过滤</b>：空列表、关闭采集或已包含中文行时直接跳过。</li>
     *   <li><b>异步加载去重索引与落盘</b>：投递后台单线程，首次加载已有样本键去重后追加 JSON 行。</li>
     * </ol>
     */
    public static void recordTooltip(String where, List<String> lines) {
        // 1. 前置开关与中文过滤：仅采集全英文原始提示框样本
        if (lines == null || lines.isEmpty() || !enabled()) return;
        for (String l : lines) if (hasChinese(l)) return;
        List<String> copy = new ArrayList<>(lines);
        String menu = where == null ? "" : where;

        // 2. 异步加载去重索引与落盘：投递到单线程采集队列写入 JSONL
        try {
            CAPTURES.execute(() -> writeTooltipSample(menu, copy));
        } catch (RejectedExecutionException ignored) {
        }
    }

    /** 将提示框（第 1..n 行）中的每个折行句式合并为单条记录采集。 */
    public static void recordSentences(String where, List<String> lines) {
        if (lines == null || lines.size() < 3 || !enabled()) return;
        try {
            int i = 1;
            while (i < lines.size()) {
                int j = i;
                while (j + 1 < lines.size() && j - i < 7
                        && PhraseMatcher.continuesLine(lines.get(j), lines.get(j + 1))) {
                    j++;
                }
                if (j > i) {
                    StringBuilder sb = new StringBuilder(lines.get(i).trim());
                    for (int k = i + 1; k <= j; k++) sb.append(' ').append(lines.get(k).trim());
                    record(ITEM_SENTENCE, where, sb.toString(), null);
                }
                i = j + 1;
            }
        } catch (Throwable ignored) {
        }
    }

    /** 处理可能包含多行的组件（例如 Tab 页眉页脚、多行名称标签）。 */
    public static void record(String type, String where, Component text) {
        if (text == null || !enabled()) return;
        try {
            String f = ComponentFormatting.toFormattedString(text);
            if (f.indexOf('\n') < 0) {
                record(type, where, f, null);
            } else {
                for (String line : f.split("\n")) record(type, where, line, null);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 采集单行英文文本（异步过滤、归一化并去重）。 */
    public static void record(String type, String where, String formatted, String current) {
        if (formatted == null || type == null || !enabled()) return;
        if (hasChinese(formatted)) return;
        String level = OrderBookText.collectionTemplate(formatted);
        String rawKey = type + "\t" + (level == null ? formatted : level);
        if (RAW.size() > 50000) RAW.clear();
        if (!RAW.add(rawKey)) return;
        long generation = CAPTURE_GENERATION.get();
        try {
            CAPTURES.execute(() -> recordCaptured(type, where, formatted, current, generation));
        } catch (RejectedExecutionException full) {
            RAW.remove(rawKey);
        }
    }

    /** 当前是否开启原文采集。 */
    public static boolean enabled() {
        try {
            return TranslationPolicy.collectEnabled();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 立即将待写入队列刷盘。 */
    public static synchronized void flush() {
        if (PENDING.isEmpty()) return;
        ModPaths.ensureDir();
        boolean header = !FILE.exists();
        try (Writer w = new OutputStreamWriter(new FileOutputStream(FILE, true), StandardCharsets.UTF_8)) {
            if (header) w.write(CollectorPatterns.HEADER);
            String row;
            while ((row = PENDING.poll()) != null) w.write(row + "\n");
        } catch (Exception e) {
            ModLog.COLLECTOR.warn("写入采集文本文件失败：{}", e.getMessage());
        }
    }

    /** 删除采集文件并重置所有内存计数与集合。 */
    public static synchronized void reset() {
        CAPTURE_GENERATION.incrementAndGet();
        CAPTURES.getQueue().clear();
        load();
        PENDING.clear();
        SEEN.clear();
        RAW.clear();
        TOTAL.clear();
        ADDED.clear();
        if (FILE.exists() && !FILE.delete()) ModLog.COLLECTOR.warn("无法删除采集文本文件：{}", FILE);
        ModLog.COLLECTOR.info("已清空并重置原文采集记录");
    }

    /** 返回按总数降序排列的分类统计：类别 -> [文件总条数, 本次会话新增条数]。 */
    public static Map<String, int[]> summary() {
        load();
        Map<String, int[]> out = new LinkedHashMap<>();
        List<String> keys = new ArrayList<>(TOTAL.keySet());
        keys.sort((a, b) -> TOTAL.get(b).get() - TOTAL.get(a).get());
        for (String k : keys) {
            AtomicInteger a = ADDED.get(k);
            out.put(k, new int[] { TOTAL.get(k).get(), a == null ? 0 : a.get() });
        }
        return out;
    }

    /** 已去重收录的总条目数。 */
    public static int total() {
        load();
        return SEEN.size();
    }

    /** 将玩家自己的名称替换为 {玩家}，便于在不泄露隐私的情况下分享采集文件。 */
    public static String anonymize(String text) {
        if (!selfNameLooked) {
            try {
                String name = Minecraft.getInstance().getUser().getName();
                if (name != null && name.length() >= 2) {
                    selfName = Pattern.compile("(?<![A-Za-z0-9_])" + Pattern.quote(name) + "(?![A-Za-z0-9_])",
                            Pattern.CASE_INSENSITIVE);
                }
            } catch (Throwable ignored) {
            }
            selfNameLooked = true;
        }
        Pattern p = selfName;
        if (p == null || text == null || text.isEmpty()) return text;
        return p.matcher(text).replaceAll("{玩家}");
    }

    private static void writeTooltipSample(String menu, List<String> copy) {
        try {
            ensureSamplesLoaded();
            if (SAMPLE_KEYS.size() >= 30000 || !SAMPLE_KEYS.add(sampleKey(menu, copy))) return;
            appendTooltipSample(menu, copy);
        } catch (Throwable ignored) {
        }
    }

    private static void ensureSamplesLoaded() {
        if (samplesLoaded) return;
        samplesLoaded = true;
        if (!SAMPLES.exists()) return;
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(SAMPLES), StandardCharsets.UTF_8))) {
            String row;
            while ((row = r.readLine()) != null) {
                parseSampleKeyRow(row);
            }
        } catch (Exception ignored) {
        }
    }

    private static void parseSampleKeyRow(String row) {
        try {
            JsonObject o = JsonParser.parseString(row).getAsJsonObject();
            List<String> ls = new ArrayList<>();
            for (JsonElement e : o.getAsJsonArray("lines")) ls.add(e.getAsString());
            SAMPLE_KEYS.add(sampleKey(o.get("menu").getAsString(), ls));
        } catch (Exception ignored) {
        }
    }

    private static void appendTooltipSample(String menu, List<String> copy) throws Exception {
        JsonObject o = new JsonObject();
        o.addProperty("menu", anonymize(menu));
        JsonArray a = new JsonArray();
        for (String l : copy) a.add(anonymize(l));
        o.add("lines", a);
        ModPaths.ensureDir();
        try (Writer w = new OutputStreamWriter(new FileOutputStream(SAMPLES, true), StandardCharsets.UTF_8)) {
            w.write(o.toString() + "\n");
        }
    }

    private static String sampleKey(String menu, List<String> lines) {
        return menu.replaceAll("\\d[\\d,.]*", "#") + "\u0001"
                + String.join("\n", lines).replaceAll("\\d[\\d,.]*", "#");
    }

    private static synchronized void recordCaptured(String type, String where, String formatted, String current,
                                                    long generation) {
        if (generation != CAPTURE_GENERATION.get()) return;
        String plain = anonymize(TranslationUtil.stripColorCodes(formatted).trim());
        if (plain.isEmpty() || !TranslationUtil.needsTranslation(plain)) return;
        if (hasChinese(plain)) return;
        if (type.equals(CHAT) && !plain.startsWith("[NPC]") && CollectorPatterns.PLAYER_CHAT.matcher(plain).find()) {
            return;
        }
        load();
        String level = OrderBookText.collectionTemplate(plain);
        String template = level == null ? foldItems(TranslationUtil.normalize(plain).text) : level;
        if (SEEN.size() > CollectorPatterns.LIMIT || !SEEN.add(type + "\t" + template)) return;
        String cur = current;
        if (cur == null) cur = lookup(type, formatted.trim());
        cur = cur == null ? "" : anonymize(TranslationUtil.stripColorCodes(cur).trim());
        if (cur.equals(plain)) cur = "";
        PENDING.add(type + "\t" + clean(anonymize(where)) + "\t" + clean(template) + "\t"
                + clean(plain) + "\t" + clean(cur));
        count(TOTAL, type);
        count(ADDED, type);
        long now = System.currentTimeMillis();
        if (now - lastFlush > 5000) {
            lastFlush = now;
            flush();
        }
    }

    /**
     * 首次访问时从磁盘加载历史采集文本，顺带清理含中文/随机玩家名条目并重写去重。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>旧版迁移与文件读取</b>：必要时迁移旧文件，逐行过滤并归一化加载到 {@code SEEN}。</li>
     *   <li><b>异常条目重写落盘</b>：若读取过程中发生剔除、匿名化或合并去重，先备份再重写清洗后的文件。</li>
     * </ol>
     */
    private static synchronized void load() {
        if (loaded) return;
        loaded = true;
        if (!FILE.exists() && OLD_FILE.exists()) migrate();
        if (!FILE.exists()) return;

        // 1. 旧版迁移与文件读取：逐行清洗历史采集数据并建立内存去重索引
        List<String> kept = new ArrayList<>();
        Boolean changed = readAndCleanCollectedFile(kept);
        if (changed == null) return;

        // 2. 异常条目重写落盘：当存在数据清洗或去重时备份并重写文件
        if (changed && !rewriteCleanedFile(kept)) return;
        ModLog.COLLECTOR.info("已加载历史采集文本 {}，共 {} 条（清理重写：{}）",
                ModPaths.displayPath(ModPaths.COLLECTED_TEXT), SEEN.size(), changed);
    }

    private static Boolean readAndCleanCollectedFile(List<String> kept) {
        boolean changed = false;
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(FILE), StandardCharsets.UTF_8))) {
            String line;
            boolean first = true;
            while ((line = r.readLine()) != null) {
                if (first) {
                    first = false;
                    if (line.startsWith("类别")) continue;
                }
                changed |= processLoadedLine(line, kept);
            }
            return changed;
        } catch (Exception e) {
            ModLog.COLLECTOR.warn("读取采集文本文件失败：{}", e.getMessage());
            return null;
        }
    }

    private static boolean processLoadedLine(String line, List<String> kept) {
        String[] p = line.split("\t", -1);
        if (p.length < 3) return false;
        if (hasChinese(p[2])) return true;
        if (p[0].equals(TAB) && p.length > 3 && CollectorPatterns.RANDOM_NAME.matcher(p[3]).matches()) {
            return true;
        }
        boolean modified = false;
        String cleanLine = anonymize(line);
        if (!cleanLine.equals(line)) {
            modified = true;
            p = cleanLine.split("\t", -1);
        }
        String level = OrderBookText.collectionTemplate(p[2]);
        String folded = level == null ? foldItems(p[2]) : level;
        if (!folded.equals(p[2])) {
            modified = true;
            p[2] = folded;
            cleanLine = String.join("\t", p);
        }
        if (SEEN.add(p[0] + "\t" + p[2])) {
            count(TOTAL, p[0]);
            kept.add(cleanLine);
        } else {
            modified = true;
        }
        return modified;
    }

    private static boolean rewriteCleanedFile(List<String> kept) {
        ModPaths.ensureDir();
        try {
            Files.copy(FILE.toPath(), new File(FILE.getPath() + ".bak").toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            ModLog.COLLECTOR.warn("备份采集文本文件失败：{}", e.getMessage());
            return false;
        }
        try (Writer w = new OutputStreamWriter(new FileOutputStream(FILE), StandardCharsets.UTF_8)) {
            w.write(CollectorPatterns.HEADER);
            for (String row : kept) w.write(row + "\n");
            return true;
        } catch (Exception e) {
            ModLog.COLLECTOR.warn("重写清理后的采集文本文件失败：{}", e.getMessage());
            return false;
        }
    }

    private static boolean hasChinese(String s) {
        return CollectorPatterns.CJK.matcher(s.replace("{玩家}", "").replace("{物品}", "")).find();
    }

    private static void migrate() {
        List<String> rows = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(OLD_FILE), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split("\t", -1);
                if (p.length < 5 || p[0].equals("菜单")) continue;
                String type = p[1].equals("名称") ? ITEM_NAME : ITEM_LINE;
                rows.add(anonymize(type + "\t" + p[0] + "\t" + p[2] + "\t" + p[3] + "\t" + p[4]));
            }
        } catch (Exception e) {
            ModLog.COLLECTOR.warn("读取旧版菜单采集文件失败：{}", e.getMessage());
            return;
        }
        ModPaths.ensureDir();
        try (Writer w = new OutputStreamWriter(new FileOutputStream(FILE), StandardCharsets.UTF_8)) {
            w.write(CollectorPatterns.HEADER);
            for (String row : rows) w.write(row + "\n");
            ModLog.COLLECTOR.info("已从旧版菜单采集文件迁移 {} 条记录至 {}",
                    rows.size(), ModPaths.displayPath(ModPaths.COLLECTED_TEXT));
        } catch (Exception e) {
            ModLog.COLLECTOR.warn("迁移写入采集文本文件失败：{}", e.getMessage());
        }
    }

    private static String foldItems(String template) {
        if (template == null || template.indexOf("x ") < 0) return template;
        try {
            Matcher m = CollectorPatterns.COUNT_X.matcher(template);
            StringBuilder sb = new StringBuilder();
            int last = 0;
            while (m.find()) {
                if (m.start() < last) continue;
                int start = m.end();
                String rest = template.substring(start);
                String[] words = rest.split(" ", 8);
                int n = Math.min(6, words.length);
                for (int k = n; k >= 1; k--) {
                    String cand = String.join(" ", Arrays.copyOf(words, k));
                    String trimmed = cand.replaceAll("[!.,:]+$", "");
                    if (trimmed.isEmpty() || TableNames.exact(trimmed) == null) continue;
                    if (!CollectorPatterns.NAME_END.matcher(rest.substring(trimmed.length())).lookingAt()) continue;
                    sb.append(template, last, start).append("{物品}");
                    last = start + trimmed.length();
                    break;
                }
            }
            if (last == 0) return template;
            sb.append(template.substring(last));
            return sb.toString();
        } catch (Throwable t) {
            return template;
        }
    }

    private static void count(Map<String, AtomicInteger> map, String type) {
        map.computeIfAbsent(type, k -> new AtomicInteger()).incrementAndGet();
    }

    private static String lookup(String type, String formatted) {
        try {
            String priceLevel = OrderBookText.translate(formatted);
            if (priceLevel != null) return priceLevel;
            String out = type.equals(ITEM_NAME) ? TableNames.translateName(formatted) : null;
            if (out == null) out = PhraseBook.translate(formatted);
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }
}

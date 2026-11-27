package com.npctranslator;

import com.npctranslator.text.ComponentFormatting;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.HashSet;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import net.minecraft.client.Minecraft;

/**
 * 将游戏内展示的所有英文文本（物品名称与描述、菜单标题、侧边栏、Tab 列表、屏幕标题、动作栏、
 * Boss 血条、聊天、名称标签及其他模组提示）无论是否已翻译均记录至 config/npc_translator_text.tsv。
 * 数字会折叠为 {0}，且每个“类别 + 模板”只写入一次，便于后续导入术语表。
 */
public final class TextCollector {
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

    /** 跨越多行折行的描述句，拼接为完整句式并作为单条记录收集。 */
    public static final String ITEM_SENTENCE = "物品描述（整句）";
    public static final String WORLD = "名称与悬浮文字";
    public static final String MOD_TEXT = "其他模组提示";
    public static final String PRICE_TABLE = "价格表格";
    public static final String BOOK = "书本";
    public static final String HOVER = "悬停提示";

    public static final File FILE = new File(FabricLoader.getInstance().getConfigDir().toFile(), "npc_translator_text.tsv");

    /** 1.5.1-zh.3-beta.5 版本的旧文件（仅记录菜单物品），首次加载时会自动迁移转换。 */
    private static final File OLD_FILE = new File(FabricLoader.getInstance().getConfigDir().toFile(), "npc_translator_menu_text.tsv");
    private static final String HEADER = "类别\t位置\t英文（数字为 {0}）\t原文示例\t当前译文\n";
    private static final int LIMIT = 200000;
    private static final Pattern CJK = Pattern.compile("[\\u4e00-\\u9fff]");

    /** 已写入的“类别 + 模板”集合。 */
    private static final Set<String> SEEN = ConcurrentHashMap.newKeySet();

    /** 已处理过的“类别 + 原文”集合：让 Tab 列表、侧边栏等每帧调用方跳过重复归一化开销。 */
    private static final Set<String> RAW = ConcurrentHashMap.newKeySet();
    private static final Map<String, AtomicInteger> TOTAL = new ConcurrentHashMap<>();
    private static final Map<String, AtomicInteger> ADDED = new ConcurrentHashMap<>();
    private static final ConcurrentLinkedQueue<String> PENDING = new ConcurrentLinkedQueue<>();
    private static volatile boolean loaded = false;
    private static volatile long lastFlush = 0;
    private static final AtomicLong CAPTURE_GENERATION = new AtomicLong();
    private static final ThreadPoolExecutor CAPTURES = new ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(8192), r -> {
                Thread t = new Thread(r, "NPCTranslator-TextCapture"); t.setDaemon(true); return t;
            });
    private static final ScheduledExecutorService FLUSHER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "NPCTranslator-TextFlush"); t.setDaemon(true); return t;
    });

    static {
        // 即使玩家停止悬停新文本，也定时将最近几条采集结果刷盘持久化。
        FLUSHER.scheduleWithFixedDelay(TextCollector::flush, 2, 2, TimeUnit.SECONDS);
    }

    /** 玩家聊天、私聊与频道消息不属于游戏内固定文本，不予采集。 */
    private static final Pattern PLAYER_CHAT = Pattern.compile(
            "^(?:(?:Guild|Party|Officer|Co-op|Coop) > |(?:From|To) (?:\\[[A-Z+]+\\] )?[A-Za-z0-9_]{1,16}: "
            + "|(?:\\[\\d+\\] (?:\\S{1,3} )?)?\\[(?:VIP\\+?|MVP\\+{0,2}|YOUTUBE|ADMIN|GM|OWNER|MOD|HELPER|STAFF|PIG\\+{3}|INNIT|MCP|EVENTS)\\] [A-Za-z0-9_]{1,16}(?: \\S{1,4})?: "
            + "|\\[\\d+\\] (?:\\S{1,3} )?[A-Za-z0-9_]{1,16}(?: \\S{1,4})?: )");

    /**
     * 带完整颜色代码的提示框样本（config/npc_translator_tooltips.jsonl，每行一个 JSON 对象）：
     * 用于离线回放并校验翻译后提示框的断行、合并与颜色排版。
     * 每个“菜单 + 提示框结构（数字折叠）”仅保留一个样本，上限 30,000 条。
     */
    public static final File SAMPLES = new File(FabricLoader.getInstance().getConfigDir().toFile(), "npc_translator_tooltips.jsonl");
    private static final Set<String> SAMPLE_KEYS = new HashSet<>();
    private static boolean samplesLoaded = false;

    /** Hypixel 为 Tab 列表占位条目生成的随机档案名（例如 "7s8ju6w488"）。 */
    private static final Pattern RANDOM_NAME = Pattern.compile("(?=.*\\d)(?=.*[a-z])[a-z0-9]{8,12}");
    private static final Pattern NAME_END = Pattern.compile("$|[!.,:;)\\]]| (?:for|to|from|at|each|in|and|with|was|has|have|is)\\b");
    private static final Pattern COUNT_X = Pattern.compile("\\{\\d+\\}x ");

    private static volatile Pattern selfName;
    private static volatile boolean selfNameLooked = false;

    private TextCollector() {}

    public static void recordTooltip(String where, List<String> lines) {
        if (lines == null || lines.isEmpty() || !enabled()) return;
        for (String l : lines) if (hasChinese(l)) return;   // 已翻译过的文本跳过
        final List<String> copy = new ArrayList<>(lines);
        final String menu = where == null ? "" : where;
        try {
            CAPTURES.execute(() -> {
                try {
                    if (!samplesLoaded) {
                        samplesLoaded = true;
                        if (SAMPLES.exists()) {
                            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(SAMPLES), StandardCharsets.UTF_8))) {
                                String row;
                                while ((row = r.readLine()) != null) {
                                    try {
                                        JsonObject o = JsonParser.parseString(row).getAsJsonObject();
                                        List<String> ls = new ArrayList<>();
                                        for (JsonElement e : o.getAsJsonArray("lines")) ls.add(e.getAsString());
                                        SAMPLE_KEYS.add(sampleKey(o.get("menu").getAsString(), ls));
                                    } catch (Exception ignored) {
                                    }
                                }
                            }
                        }
                    }
                    if (SAMPLE_KEYS.size() >= 30000 || !SAMPLE_KEYS.add(sampleKey(menu, copy))) return;
                    JsonObject o = new JsonObject();
                    o.addProperty("menu", anonymize(menu));
                    JsonArray a = new JsonArray();
                    for (String l : copy) a.add(anonymize(l));
                    o.add("lines", a);
                    try (Writer w = new OutputStreamWriter(new FileOutputStream(SAMPLES, true), StandardCharsets.UTF_8)) {
                        w.write(o.toString() + "\n");
                    }
                } catch (Throwable ignored) {
                }
            });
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
                while (j + 1 < lines.size() && j - i < 7 && PhraseMatcher.continuesLine(lines.get(j), lines.get(j + 1))) j++;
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

    /**
     * 采集单行文本。{@code current} 为当前显示的译文；若为 null 且该文本此前未见过，
     * 则从本地数据中查询当前译文。
     */
    public static void record(String type, String where, String formatted, String current) {
        if (formatted == null || type == null || !enabled()) return;
        if (hasChinese(formatted)) return; // 在进入工作队列前先拦截已翻译的中文输出。
        String level = OrderBookText.collectionTemplate(formatted);
        String rawKey = type + "\t" + (level == null ? formatted : level);
        if (RAW.size() > 50000) RAW.clear();
        if (!RAW.add(rawKey)) return;
        long generation = CAPTURE_GENERATION.get();
        try {
            CAPTURES.execute(() -> recordCaptured(type, where, formatted, current, generation));
        } catch (RejectedExecutionException full) {
            RAW.remove(rawKey); // 队列满时放弃本次并允许下次显示时重试；绝不阻塞或无限扩充队列。
        }
    }

    public static boolean enabled() {
        try {
            return NPCTranslatorClient.collectEnabled();
        } catch (Throwable t) {
            return false;
        }
    }

    public static synchronized void flush() {
        if (PENDING.isEmpty()) return;
        boolean header = !FILE.exists();
        try (Writer w = new OutputStreamWriter(new FileOutputStream(FILE, true), StandardCharsets.UTF_8)) {
            if (header) w.write(HEADER);
            String row;
            while ((row = PENDING.poll()) != null) w.write(row + "\n");
        } catch (Exception e) {
            System.err.println("[NPCTranslator] text file: " + e.getMessage());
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
        if (FILE.exists() && !FILE.delete()) System.err.println("[NPCTranslator] could not delete " + FILE);
    }

    /** 返回按总数降序排列的分类统计：类别 -> [文件总条数, 本次会话新增条数]。 */
    public static Map<String, int[]> summary() {
        load();
        Map<String, int[]> out = new LinkedHashMap<>();
        List<String> keys = new ArrayList<>(TOTAL.keySet());
        keys.sort((a, b) -> TOTAL.get(b).get() - TOTAL.get(a).get());
        for (String k : keys) {
            AtomicInteger a = ADDED.get(k);
            out.put(k, new int[]{TOTAL.get(k).get(), a == null ? 0 : a.get()});
        }
        return out;
    }

    public static int total() {
        load();
        return SEEN.size();
    }

    private static String sampleKey(String menu, List<String> lines) {
        return menu.replaceAll("\\d[\\d,.]*", "#") + "\u0001" + String.join("\n", lines).replaceAll("\\d[\\d,.]*", "#");
    }

    private static synchronized void recordCaptured(String type, String where, String formatted, String current, long generation) {
        if (generation != CAPTURE_GENERATION.get()) return;

        String plain = anonymize(TranslationUtil.stripColorCodes(formatted).trim());
        if (plain.isEmpty() || !TranslationUtil.needsTranslation(plain)) return;
        // 已含中文的行属于本模组自身的输出（译文、提示），而非游戏英文原文
        if (hasChinese(plain)) return;
        if (type.equals(CHAT) && !plain.startsWith("[NPC]") && PLAYER_CHAT.matcher(plain).find()) return;
        load();
        String level = OrderBookText.collectionTemplate(plain);
        String template = level == null ? foldItems(TranslationUtil.normalize(plain).text) : level;
        if (SEEN.size() > LIMIT || !SEEN.add(type + "\t" + template)) return;
        String cur = current;
        if (cur == null) cur = lookup(type, formatted.trim());
        cur = cur == null ? "" : anonymize(TranslationUtil.stripColorCodes(cur).trim());
        if (cur.equals(plain)) cur = "";
        PENDING.add(type + "\t" + clean(anonymize(where)) + "\t" + clean(template) + "\t" + clean(plain) + "\t" + clean(cur));
        count(TOTAL, type);
        count(ADDED, type);
        long now = System.currentTimeMillis();
        if (now - lastFlush > 5000) {
            lastFlush = now;
            flush();
        }
    }

    private static synchronized void load() {
        if (loaded) return;
        loaded = true;
        if (!FILE.exists() && OLD_FILE.exists()) migrate();
        if (!FILE.exists()) return;
        List<String> kept = new ArrayList<>();
        boolean changed = false;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(FILE), StandardCharsets.UTF_8))) {
            String line;
            boolean first = true;
            while ((line = r.readLine()) != null) {
                if (first) { first = false; if (line.startsWith("类别")) continue; }
                String[] p = line.split("\t", -1);
                if (p.length < 3) continue;
                // 清理旧版本写入的行：丢弃模组自身的中文输出并匿名化玩家名
                if (hasChinese(p[2])) { changed = true; continue; }
                if (p[0].equals(TAB) && p.length > 3 && RANDOM_NAME.matcher(p[3]).matches()) { changed = true; continue; }
                String clean = anonymize(line);
                if (!clean.equals(line)) { changed = true; p = clean.split("\t", -1); }
                String level = OrderBookText.collectionTemplate(p[2]);
                String folded = level == null ? foldItems(p[2]) : level;
                if (!folded.equals(p[2])) {
                    changed = true;
                    p[2] = folded;
                    clean = String.join("\t", p);
                }
                if (SEEN.add(p[0] + "\t" + p[2])) {
                    count(TOTAL, p[0]);
                    kept.add(clean);
                } else {
                    changed = true;
                }
            }
        } catch (Exception e) {
            System.err.println("[NPCTranslator] text file: " + e.getMessage());
            return;
        }
        if (changed) {
            try {
                Files.copy(FILE.toPath(), new File(FILE.getPath() + ".bak").toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception e) {
                System.err.println("[NPCTranslator] text file backup: " + e.getMessage());
                return;
            }
            try (Writer w = new OutputStreamWriter(new FileOutputStream(FILE), StandardCharsets.UTF_8)) {
                w.write(HEADER);
                for (String row : kept) w.write(row + "\n");
            } catch (Exception e) {
                System.err.println("[NPCTranslator] text file: " + e.getMessage());
            }
        }
    }

    private static boolean hasChinese(String s) {
        return CJK.matcher(s.replace("{玩家}", "").replace("{物品}", "")).find();
    }

    /** 旧版列顺序：菜单, 类型 (名称/描述), 英文, 原文示例, 当前译文。 */
    private static void migrate() {
        List<String> rows = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(OLD_FILE), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split("\t", -1);
                if (p.length < 5 || p[0].equals("菜单")) continue;
                String type = p[1].equals("名称") ? ITEM_NAME : ITEM_LINE;
                rows.add(anonymize(type + "\t" + p[0] + "\t" + p[2] + "\t" + p[3] + "\t" + p[4]));
            }
        } catch (Exception e) {
            System.err.println("[NPCTranslator] old menu text file: " + e.getMessage());
            return;
        }
        try (Writer w = new OutputStreamWriter(new FileOutputStream(FILE), StandardCharsets.UTF_8)) {
            w.write(HEADER);
            for (String row : rows) w.write(row + "\n");
        } catch (Exception e) {
            System.err.println("[NPCTranslator] text file: " + e.getMessage());
        }
    }

    /** 将玩家自己的名称替换为 {玩家}，便于在不泄露隐私的情况下分享采集文件。 */
    static String anonymize(String text) {
        if (!selfNameLooked) {
            try {
                String name = Minecraft.getInstance().getUser().getName();
                if (name != null && name.length() >= 2) {
                    selfName = Pattern.compile("(?<![A-Za-z0-9_])" + Pattern.quote(name) + "(?![A-Za-z0-9_])", Pattern.CASE_INSENSITIVE);
                }
            } catch (Throwable ignored) {
            }
            selfNameLooked = true;
        }
        Pattern p = selfName;
        if (p == null || text == null || text.isEmpty()) return text;
        return p.matcher(text).replaceAll("{玩家}");
    }

    /**
     * 当数量后紧跟的词组匹配术语表中的物品名时，将 "Instant Sell of {1}x Enchanted Raw Salmon"
     * 折叠为 "Instant Sell of {1}x {物品}"，使 Bazaar / 拍卖行记录按句式模板去重，而非每个物品记一条。
     */
    static String foldItems(String template) {
        if (template == null || template.indexOf("x ") < 0) return template;
        try {
            Matcher m = COUNT_X.matcher(template);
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
                    // 物品名必须位于短语末尾（例如 "… for"、"!" 或行尾），避免误把 "Fine" 等前缀词当作完整物品名
                    if (!NAME_END.matcher(rest.substring(trimmed.length())).lookingAt()) continue;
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

package com.npctranslator;

import com.npctranslator.text.ComponentFormatting;
import com.npctranslator.config.ModConfig;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Team;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import net.minecraft.network.chat.ComponentContents;

/**
 * 记分板侧边栏与快捷栏上方切换物品时显示的物品名称。
 *
 * 渲染绝不等待网络请求：仅当译文已就绪时（短语库、物品提示框写入的词典或此前后台批次的结果）才绘制译文。
 * 未知的侧边栏行或物品名称会入队，每 2 秒在后台统一翻译一次。
 */
public final class HudTranslator {
    private static final Pattern HAS_WORD = Pattern.compile(".*[A-Za-z]{2,}.*");
    private static final Map<String, Component> CACHE = new ConcurrentHashMap<>();
    private static final Set<String> PENDING = ConcurrentHashMap.newKeySet();
    private static final ConcurrentLinkedQueue<String> QUEUE = new ConcurrentLinkedQueue<>();
    private static final Map<String, Long> FAILED = new ConcurrentHashMap<>();
    private static ScheduledExecutorService executor;

    // ── /translate debug ──
    public static volatile boolean debug = false;
    private static final Set<String> DEBUG_SEEN = ConcurrentHashMap.newKeySet();

    /** 记录当前正在查询的文本展示位置，供翻译覆盖率统计使用。 */
    private static final ThreadLocal<String> WHERE = new ThreadLocal<>();

    // ── 世界悬浮文本（NPC 名称/副标题、全息文字、TextDisplay） ──────────────────

    private static final Map<String, Component> WORLD_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Long> WORLD_MISS = new ConcurrentHashMap<>();

    // ── Skyblocker 的表格行（价格等）：内容放在 GridComponent$Contents 里，getString() 是空的 ──
    private static volatile Class<?> gridClass;
    private static volatile Method gridGroup, gridCells;
    private static volatile Constructor<?> gridCtor;
    private static volatile boolean gridBroken = false;

    private HudTranslator() {}

    public static synchronized void init() {
        if (executor != null) return;
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "NPCTranslator-HUD");
            t.setDaemon(true);
            return t;
        });
        executor.scheduleWithFixedDelay(HudTranslator::flushSafely, 3, 2, TimeUnit.SECONDS);
    }

    /** 在清空词典时调用，以清除已失效的渲染缓存。 */
    public static void clearCache() {
        CACHE.clear();
        FAILED.clear();
        WORLD_CACHE.clear();
        WORLD_MISS.clear();
    }

    // ── 侧边栏 ─────────────────────────────────────────────────────────────

    public static MutableComponent sidebarRow(Team team, Component name) {
        MutableComponent original = PlayerTeam.formatNameForTeam(team, name);
        TextCollector.record(TextCollector.SIDEBAR, "", original);
        ModConfig c = cfg();
        if (c == null || !c.enabled || !c.translateSidebar) return original;
        try {
            Component t = translateLine(original);
            return t == null ? original : t.copy();
        } catch (Exception e) {
            return original;
        }
    }

    public static Component sidebarTitle(Objective objective) {
        Component original = objective.getDisplayName();
        TextCollector.record(TextCollector.SIDEBAR, "标题", original);
        ModConfig c = cfg();
        if (c == null || !c.enabled || !c.translateSidebar) return original;
        try {
            Component t = translateLine(original);
            return t == null ? original : t;
        } catch (Exception e) {
            return original;
        }
    }

    /** 玩家身份条目在到达此方法前已由 Tab 钩子过滤排除。 */
    public static Component tabText(Component original) { return hudText(original, "TAB"); }

    public static Component overlayText(Component original) { return hudText(original, "OVERLAY"); }

    public static Component regionText(Component original) { return hudText(original, "REGION"); }

    public static Component screenTitle(Component original) { return hudText(original, "TITLE"); }

    /** Boss 血条文本：任务目标与限时事件；其余文本保持原样。 */
    public static Component bossBar(Component original) {
        ModConfig c = cfg();
        if (original == null || c == null || !c.enabled || !c.usePhrasebook) return original;
        String formatted = ComponentFormatting.toFormattedString(original);
        String key = "BOSS:" + formatted;
        Component cached = WORLD_CACHE.get(key);
        if (cached != null) return cached;
        String out = HudText.boss(formatted);
        if (out == null) out = RuntimeText.event(formatted);
        Coverage.record(formatted, out != null, "Boss血条");
        Component shown = out == null ? original : ComponentFormatting.parseColorCodes(out);
        if (WORLD_CACHE.size() > 3000) WORLD_CACHE.clear();
        WORLD_CACHE.put(key, shown);
        return shown;
    }

    public static Component containerTitle(Component original) {
        ModConfig c=cfg();
        if(original==null || c==null || !c.enabled || !c.usePhrasebook)return original;
        String raw=ComponentFormatting.toFormattedString(original), key="MENU:"+raw;
        Component cached=WORLD_CACHE.get(key);if(cached!=null)return cached;
        String out=RuntimeText.event(raw);
        if(out==null)out=RuntimeText.menu(raw);
        Component shown=out==null?original:ComponentFormatting.parseColorCodes(out);
        if(WORLD_CACHE.size()>3000)WORLD_CACHE.clear();WORLD_CACHE.put(key,shown);return shown;
    }

    /** 其他模组附加的文本（价格行、按钮悬停提示等）；复用世界悬浮文本的查询链路。 */
    public static Component modText(Component original) {
        collectModText(original);
        ModConfig c = cfg();
        if (c == null || !c.enabled || !c.translateModTooltips || original == null) return null;
        WHERE.set("其他模组提示");
        try {
            if (isGrid(original)) {
                WHERE.set("价格表格");
                return gridText(original);
            }
            return lookupComponent(original);
        } finally {
            WHERE.remove();
        }
    }

    /** 采集其他模组的提示行；价格表格行会逐个单元格采集。 */
    @SuppressWarnings("unchecked")
    public static void collectModText(Component line) {
        if (line == null || !TextCollector.enabled()) return;
        try {
            if (isGrid(line)) {
                for (Component cell : (List<Component>) gridCells.invoke(line.getContents())) {
                    if (cell == null) continue;
                    if (isGrid(cell)) collectModText(cell);
                    else TextCollector.record(TextCollector.PRICE_TABLE, "", cell);
                }
            } else {
                TextCollector.record(TextCollector.MOD_TEXT, "", line);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 判断提示框行是否为 Skyblocker 的表格（Grid）行。 */
    public static boolean isGrid(Component line) {
        if (line == null || gridBroken) return false;
        Object contents = line.getContents();
        if (contents == null) return false;
        Class<?> k = contents.getClass();
        if (k == gridClass) return true;
        if (gridClass != null || !k.getName().endsWith("GridComponent$Contents")) return false;
        try {
            gridGroup = k.getMethod("group");
            gridCells = k.getMethod("components");
            gridCtor = k.getConstructor(String.class, List.class);
            gridClass = k;
            return true;
        } catch (Throwable t) {
            gridBroken = true;
            debugLog("grid line not supported: " + t);
            return false;
        }
    }

    /** 记录一条翻译过程调试日志（每条不同消息仅输出一次）。 */
    public static void debugLog(String msg) {
        if (!debug) return;
        if (DEBUG_SEEN.size() > 4000) DEBUG_SEEN.clear();
        if (DEBUG_SEEN.add(msg)) System.out.println("[NPCTranslator-debug] " + msg);
    }

    /** 判断 worldText 当前是否已有译文（用于刷新已缓存的 TextDisplay）。 */
    public static boolean hasWorldText(Component original) {
        return worldText(original) != null;
    }

    /**
     * 翻译名称标签或 TextDisplay；尚无已知译文时返回 null。多行文本按行分别翻译。
     * 未命中的条目最多每 2 秒重新查询一次（以便拾取后台 AI 写入词典的结果）。
     */
    public static Component worldText(Component original) {
        TextCollector.record(TextCollector.WORLD, "", original);
        ModConfig c = cfg();
        if (c == null || !c.enabled || !c.translateWorldText || original == null) return null;
        WHERE.set("名称与悬浮文字");
        try {
            return lookupComponent(original);
        } finally {
            WHERE.remove();
        }
    }

    // ── 快捷栏上方物品名称 ───────────────────────────────────────────────────

    public static void selectedItemName(GuiGraphicsExtractor graphics, Font font, Component text, int x, int y, int width, int color) {
        Component draw = null;
        ModConfig c = cfg();
        if (c != null && c.enabled && c.translateHeldItemName) {
            try {
                draw = translateItemName(text);
            } catch (Exception ignored) {
                draw = null;
            }
        }
        if (draw == null) {
            graphics.textWithBackdrop(font, text, x, y, width, color);
            return;
        }
        int w = font.width(draw);
        // x 原为旧文本宽度下的左边缘坐标；按新宽度居中对齐。
        graphics.textWithBackdrop(font, draw, x + (width - w) / 2, y, w, color);
    }

    /** 翻译单行 HUD 文本；若尚无已知译文则入队后返回 null。 */
    private static Component translateLine(Component original) {
        String formatted = ComponentFormatting.toFormattedString(original);
        if (formatted.isEmpty()) return null;
        String deterministic = cHudTranslation(formatted, "SIDEBAR");
        if (deterministic != null) return remember(formatted, deterministic);
        Component cached = CACHE.get(formatted);
        if (cached != null) return cached;
        if (!TranslationUtil.needsTranslation(formatted)) return null;

        ModConfig c = cfg();
        String out = c.usePhrasebook ? PhraseBook.translate(formatted) : null;
        if (out == null) out = EnchantHints.translateList(formatted);
        if (out == null) {
            TranslationUtil.Template t = c.normalizeNumbers ? TranslationUtil.normalize(formatted) : TranslationUtil.Template.raw(formatted);
            String tr = TranslationDictionary.get(t.text, provider().name());
            if (tr != null && !tr.isEmpty()) {
                out = TranslationUtil.restore(tr, t.numbers);
            } else if (c.hudUseAI) {
                enqueue(t.text);
            }
        }
        Coverage.record(formatted, out != null, "侧边栏");
        return remember(formatted, out);
    }

    private static Component hudText(Component original, String surface) {
        ModConfig c = cfg();
        if (original == null || c == null || !c.enabled || !c.usePhrasebook) return original;
        String formatted = ComponentFormatting.toFormattedString(original);
        String key = "HUD:" + surface + ":" + formatted;
        Component cached = WORLD_CACHE.get(key);
        if (cached != null) return cached;
        String out = HudText.translate(formatted, surface);
        Coverage.record(formatted, out != null, surface);
        if (out == null) return original;
        Component translated = ComponentFormatting.parseColorCodes(out);
        if (WORLD_CACHE.size() > 3000) WORLD_CACHE.clear();
        WORLD_CACHE.put(key, translated);
        return translated;
    }

    /** 翻译表格行中的每个单元格；若没有任何单元格命中译文则返回 null。 */
    @SuppressWarnings("unchecked")
    private static Component gridText(Component line) {
        try {
            Object contents = line.getContents();
            String group = (String) gridGroup.invoke(contents);
            List<Component> cells = (List<Component>) gridCells.invoke(contents);
            List<Component> out = new ArrayList<>(cells.size());
            boolean any = false;
            for (Component cell : cells) {
                Component t = cell == null ? null : (isGrid(cell) ? gridText(cell) : lookupComponent(cell));
                if (debug && cell != null) debugLog("grid cell: " + ComponentFormatting.toFormattedString(cell) + (t != null ? " => " + ComponentFormatting.toFormattedString(t) : " (not yet)"));
                if (t != null) any = true;
                out.add(t != null ? t : cell);
            }
            if (!any) return null;
            MutableComponent m = MutableComponent.create((ComponentContents) gridCtor.newInstance(group, List.copyOf(out)));
            m.setStyle(line.getStyle());
            for (Component s : line.getSiblings()) m.append(s);
            return m;
        } catch (Throwable t) {
            debugLog("grid line failed: " + t);
            return null;
        }
    }

    private static Component lookupComponent(Component original) {
        try {
            String formatted = ComponentFormatting.toFormattedString(original);
            if (formatted.isEmpty()) return null;
            String contextKey = String.valueOf(WHERE.get()) + ":" + formatted;
            Component cached = WORLD_CACHE.get(contextKey);
            if (cached != null) return cached;
            long now = System.currentTimeMillis();
            Long missAt = WORLD_MISS.get(contextKey);
            if (missAt != null && now - missAt < 2000L) return null;

            String out;
            if (formatted.indexOf('\n') >= 0) {
                String[] lines = formatted.split("\n", -1);
                boolean any = false;
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < lines.length; i++) {
                    String tr = lookupLine(lines[i]);
                    if (tr != null) any = true;
                    if (i > 0) sb.append('\n');
                    sb.append(tr != null ? tr : lines[i]);
                }
                out = any ? sb.toString() : null;
            } else {
                out = lookupLine(formatted);
            }
            if (out == null) {
                if (WORLD_MISS.size() > 5000) WORLD_MISS.clear();
                WORLD_MISS.put(contextKey, now);
                return null;
            }
            WORLD_MISS.remove(contextKey);
            Component comp = ComponentFormatting.parseColorCodes(out);
            if (WORLD_CACHE.size() > 3000) WORLD_CACHE.clear();
            WORLD_CACHE.put(contextKey, comp);
            return comp;
        } catch (Exception e) {
            return null;
        }
    }

    private static String lookupLine(String formatted) {
        String out = lookupLine0(formatted);
        Coverage.record(formatted, out != null, WHERE.get());
        return out;
    }

    /** 先查短语库再查词典；未知文本行入队等待后台 AI 批量翻译。 */
    private static String lookupLine0(String formatted) {
        if (formatted.isEmpty()) return null;
        if (!TranslationUtil.needsTranslation(formatted)) { debugLog("skip (no English): " + formatted); return null; }
        ModConfig c = cfg();
        if (c.usePhrasebook && "名称与悬浮文字".equals(WHERE.get())) {
            String name = ScopedNames.world(formatted);
            if (name != null) return name;
        }
        String region = cHudTranslation(formatted, "LOCATION");
        if (region != null) return region;
        String rule = PatternRules.translate(formatted);
        if (rule != null) return rule;
        String out = c.usePhrasebook ? PhraseBook.translate(formatted) : null;
        if (out != null) { debugLog("phrasebook: " + formatted + " => " + out); return out; }
        out = EnchantHints.translateList(formatted);
        if (out != null) { debugLog("enchant list: " + formatted + " => " + out); return out; }
        out = ItemLines.bulletName(formatted);
        if (out != null) { debugLog("name: " + formatted + " => " + out); return out; }
        TranslationUtil.Template t = c.normalizeNumbers ? TranslationUtil.normalize(formatted) : TranslationUtil.Template.raw(formatted);
        String tr = TranslationDictionary.get(t.text, provider().name());
        if (tr != null && !tr.isEmpty()) { debugLog("dictionary: " + t.text + " => " + tr); return TranslationUtil.restore(tr, t.numbers); }
        if (c.hudUseAI) {
            enqueue(t.text);
            debugLog("queued for AI (" + provider() + "): " + t.text + (FAILED.containsKey(t.text) ? " [failed recently]" : ""));
        } else {
            debugLog("not translated (hudUseAI off): " + t.text);
        }
        return null;
    }

    private static String cHudTranslation(String formatted, String surface) {
        ModConfig c = cfg();
        return c != null && c.usePhrasebook ? HudText.translate(formatted, surface) : null;
    }

    /** 复用背包提示框翻译中已存入词典的物品名称。 */
    private static Component translateItemName(Component text) {
        String formatted = ComponentFormatting.toFormattedString(text).trim();
        if (formatted.isEmpty()) return null;
        Component cached = CACHE.get(formatted);
        if (cached != null) return cached;
        if (!TranslationUtil.needsTranslation(formatted)) return null;

        ModConfig c = cfg();
        // 与物品提示框第一行保持一致的匹配顺序，确保两处显示相同的名称
        String named = TableNames.translateReforgedName(formatted);
        if (named == null && c.usePhrasebook) named = PhraseBook.translate(formatted);
        if (named == null) named = TableNames.translateName(formatted);
        if (named == null) named = ItemLines.bulletName(formatted);
        if (named == null) named = ItemLines.looseName(formatted);
        if (named != null) return remember(formatted, named);
        TranslationUtil.Template t = c.normalizeNumbers ? TranslationUtil.normalize(formatted) : TranslationUtil.Template.raw(formatted);
        // 1) 查询提示框翻译写入的词典（优先当前配置服务商，再回退任意服务商）
        String tr = TranslationDictionary.get(t.text, provider().name());
        if (tr == null || tr.isEmpty()) {
            for (ModConfig.TranslationProvider p : ModConfig.TranslationProvider.values()) {
                tr = TranslationDictionary.get(t.text, p.name());
                if (tr != null && !tr.isEmpty()) break;
            }
        }
        String out = (tr != null && !tr.isEmpty()) ? TranslationUtil.restore(tr, t.numbers) : null;
        // 2) 短语库，3) 术语表精确匹配
        if (out == null && c.usePhrasebook) out = PhraseBook.translate(formatted);
        if (out == null && c.useGlossary) {
            String plain = TranslationUtil.stripColorCodes(formatted).trim();
            String g = Glossary.index().exact(plain);
            if (g != null && !g.equals(plain)) {
                String lead = formatted.startsWith("§") ? leadingCodes(formatted) : "";
                out = lead + g;
            }
        }
        if (out == null && c.hudUseAI) enqueue(t.text);
        return remember(formatted, out);
    }

    private static Component remember(String formatted, String out) {
        if (out == null) return null;
        Component comp = ComponentFormatting.parseColorCodes(out);
        if (CACHE.size() > 3000) CACHE.clear();
        CACHE.put(formatted, comp);
        return comp;
    }

    // ── 后台批量翻译 ─────────────────────────────────────────────────────────

    private static void enqueue(String template) {
        if (!NPCTranslatorClient.aiAllowed()) return;
        Long failedAt = FAILED.get(template);
        if (failedAt != null && System.currentTimeMillis() - failedAt < 120_000L) return;
        if (PENDING.add(template)) QUEUE.add(template);
    }

    private static String leadingCodes(String formatted) {
        int i = 0;
        while (i + 1 < formatted.length() && formatted.charAt(i) == '§') i += 2;
        return formatted.substring(0, i);
    }

    private static void flushSafely() {
        List<String> batch = new ArrayList<>();
        try {
            ModConfig c = cfg();
            if (c == null || !c.enabled || QUEUE.isEmpty() || !NPCTranslatorClient.aiAllowed()) return;
            ModConfig.TranslationProvider p = provider();
            if (!NPCTranslatorClient.isProviderUsable(p)) return;
            String s;
            while (batch.size() < 40 && (s = QUEUE.poll()) != null) batch.add(s);
            if (batch.isEmpty()) return;
            String lang = NPCTranslatorClient.getEffectiveLanguageCode();
            Map<Integer, String> res = NPCTranslatorClient.translateBatch(batch, lang, NPCTranslatorClient.targetLanguageName(lang), p);
            boolean changed = false;
            long now = System.currentTimeMillis();
            for (int i = 0; i < batch.size(); i++) {
                String tpl = batch.get(i);
                String tr = res.get(i);
                if (tr != null && TranslationUtil.placeholdersMatch(tpl, tr)) {
                    TranslationDictionary.put(tpl, tr, p.name());
                    changed = true;
                    debugLog("AI ok: " + tpl + " => " + tr);
                } else {
                    FAILED.put(tpl, now);
                    debugLog("AI rejected: " + tpl + " => " + tr);
                }
                PENDING.remove(tpl);
            }
            if (changed) TranslationDictionary.save();
        } catch (Throwable e) {
            long now = System.currentTimeMillis();
            for (String tpl : batch) {
                FAILED.put(tpl, now);
                PENDING.remove(tpl);
            }
            System.err.println("[NPCTranslator] HUD batch failed: " + e.getMessage());
            debugLog("AI batch failed (" + batch.size() + " lines): " + e);
        }
    }

    private static ModConfig.TranslationProvider provider() {
        ModConfig c = cfg();
        return c.autoItemProvider != null ? c.autoItemProvider : ModConfig.TranslationProvider.CUSTOM;
    }

    private static ModConfig cfg() {
        return ModConfig.INSTANCE;
    }
}

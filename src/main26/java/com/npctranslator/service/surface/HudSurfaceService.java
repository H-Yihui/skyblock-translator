package com.npctranslator.service.surface;

import com.npctranslator.config.ModConfig;
import com.npctranslator.config.TranslationPolicy;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.item.ItemLinePlanner;
import com.npctranslator.service.lexicon.EnchantHints;
import com.npctranslator.service.lexicon.Glossary;
import com.npctranslator.service.lexicon.HudText;
import com.npctranslator.service.lexicon.PatternRules;
import com.npctranslator.service.lexicon.PhraseBook;
import com.npctranslator.service.lexicon.RuntimeText;
import com.npctranslator.service.lexicon.ScopedNames;
import com.npctranslator.service.lexicon.TableNames;
import com.npctranslator.service.surface.domain.HudSurfaceType;
import com.npctranslator.service.telemetry.CollectorService;
import com.npctranslator.service.telemetry.CoverageService;
import com.npctranslator.service.translation.AiTranslationGateway;
import com.npctranslator.service.translation.DictionaryService;
import com.npctranslator.service.translation.domain.TranslationContext;
import com.npctranslator.text.ComponentFormatting;
import com.npctranslator.text.TranslationUtil;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentContents;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Team;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * 记分板、Tab 列表、Boss 血条、屏幕标题、世界全息及容器标题的零阻塞多表面翻译服务：
 * 渲染线程只做 O(1) 本地与词典查表，未命中条目入队由定时任务每 2 秒后台批量请求 AI。
 */
public final class HudSurfaceService {
    private static final Map<String, Component> CACHE = new ConcurrentHashMap<>();
    private static final Set<String> PENDING = ConcurrentHashMap.newKeySet();
    private static final ConcurrentLinkedQueue<String> QUEUE = new ConcurrentLinkedQueue<>();
    private static final Map<String, Long> FAILED = new ConcurrentHashMap<>();
    private static final ThreadLocal<String> WHERE = new ThreadLocal<>();
    private static final Map<String, Component> WORLD_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Long> WORLD_MISS = new ConcurrentHashMap<>();

    private static volatile Class<?> gridClass;
    private static volatile Method gridGroup;
    private static volatile Method gridCells;
    private static volatile Constructor<?> gridCtor;
    private static volatile boolean gridBroken = false;

    private HudSurfaceService() {}

    /** 清空所有 HUD / 世界悬浮文本缓存（词典清理后调用）。 */
    public static void clearCache() {
        CACHE.clear();
        FAILED.clear();
        WORLD_CACHE.clear();
        WORLD_MISS.clear();
    }

    public static MutableComponent sidebarRow(Team team, Component name) {
        MutableComponent original = PlayerTeam.formatNameForTeam(team, name);
        CollectorService.record(CollectorService.SIDEBAR, "", original);
        ModConfig c = ModConfig.INSTANCE;
        if (c == null || !c.general.enabled || !c.hud.translateSidebar) return original;
        Component t = translateLine(original);
        return t == null ? original : t.copy();
    }

    public static Component sidebarTitle(Objective objective) {
        Component original = objective.getDisplayName();
        CollectorService.record(CollectorService.SIDEBAR, "标题", original);
        ModConfig c = ModConfig.INSTANCE;
        if (c == null || !c.general.enabled || !c.hud.translateSidebar) return original;
        Component t = translateLine(original);
        return t == null ? original : t;
    }

    public static Component tabText(Component original) {
        return hudText(original, HudSurfaceType.TAB.legacyKey);
    }

    public static Component overlayText(Component original) {
        return hudText(original, HudSurfaceType.ACTION_BAR.legacyKey);
    }

    public static Component regionText(Component original) {
        return hudText(original, HudSurfaceType.REGION.legacyKey);
    }

    public static Component screenTitle(Component original) {
        return hudText(original, HudSurfaceType.SCREEN_TITLE.legacyKey);
    }

    public static Component bossBar(Component original) {
        ModConfig c = ModConfig.INSTANCE;
        if (original == null || c == null || !c.general.enabled || !c.item.usePhrasebook) return original;
        String formatted = ComponentFormatting.toFormattedString(original);
        String key = "BOSS:" + formatted;
        Component cached = WORLD_CACHE.get(key);
        if (cached != null) return cached;
        String out = HudText.boss(formatted);
        if (out == null) out = RuntimeText.event(formatted);
        CoverageService.record(formatted, out != null, HudSurfaceType.BOSS_BAR.legacyKey);
        Component shown = out == null ? original : ComponentFormatting.parseColorCodes(out);
        if (out != null) {
            ModLog.HUD.info("Boss 栏翻译：{} => {}",
                    TranslationUtil.stripColorCodes(formatted), TranslationUtil.stripColorCodes(out));
        }
        if (WORLD_CACHE.size() > 3000) WORLD_CACHE.clear();
        WORLD_CACHE.put(key, shown);
        return shown;
    }

    public static Component containerTitle(Component original) {
        ModConfig c = ModConfig.INSTANCE;
        if (original == null || c == null || !c.general.enabled || !c.item.usePhrasebook) return original;
        String raw = ComponentFormatting.toFormattedString(original);
        String key = "MENU:" + raw;
        Component cached = WORLD_CACHE.get(key);
        if (cached != null) return cached;
        String out = RuntimeText.event(raw);
        if (out == null) out = RuntimeText.menu(raw);
        Component shown = out == null ? original : ComponentFormatting.parseColorCodes(out);
        if (out != null) {
            ModLog.HUD.info("容器标题翻译：{} => {}",
                    TranslationUtil.stripColorCodes(raw), TranslationUtil.stripColorCodes(out));
        }
        if (WORLD_CACHE.size() > 3000) WORLD_CACHE.clear();
        WORLD_CACHE.put(key, shown);
        return shown;
    }

    public static Component modText(Component original) {
        collectModText(original);
        ModConfig c = ModConfig.INSTANCE;
        if (c == null || !c.general.enabled || !c.item.translateModTooltips || original == null) return null;
        WHERE.set(HudSurfaceType.MOD_WIDGET.legacyKey);
        try {
            if (isGrid(original)) {
                WHERE.set(CollectorService.PRICE_TABLE);
                return gridText(original);
            }
            return lookupComponent(original);
        } finally {
            WHERE.remove();
        }
    }

    @SuppressWarnings("unchecked")
    public static void collectModText(Component line) {
        if (line == null || !CollectorService.enabled()) return;
        try {
            if (isGrid(line)) {
                for (Component cell : (List<Component>) gridCells.invoke(line.getContents())) {
                    if (cell == null) continue;
                    if (isGrid(cell)) collectModText(cell);
                    else CollectorService.record(CollectorService.PRICE_TABLE, "", cell);
                }
            } else {
                CollectorService.record(CollectorService.MOD_TEXT, "", line);
            }
        } catch (Throwable ignored) {
        }
    }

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
            ModLog.DEBUG.info("grid line not supported: {}", t);
            return false;
        }
    }

    public static boolean hasWorldText(Component original) {
        return worldText(original) != null;
    }

    public static Component worldText(Component original) {
        CollectorService.record(CollectorService.WORLD, "", original);
        ModConfig c = ModConfig.INSTANCE;
        if (c == null || !c.general.enabled || !c.hud.translateWorldText || original == null) return null;
        WHERE.set(HudSurfaceType.WORLD_TAG.legacyKey);
        try {
            return lookupComponent(original);
        } finally {
            WHERE.remove();
        }
    }

    public static void selectedItemName(GuiGraphicsExtractor graphics, Font font, Component text,
                                        int x, int y, int width, int color) {
        Component draw = null;
        ModConfig c = ModConfig.INSTANCE;
        if (c != null && c.general.enabled && c.hud.translateHeldItemName) {
            draw = translateItemName(text);
        }
        if (draw == null) {
            graphics.textWithBackdrop(font, text, x, y, width, color);
            return;
        }
        int w = font.width(draw);
        graphics.textWithBackdrop(font, draw, x + (width - w) / 2, y, w, color);
    }

    /** 定时调度回调：从队列抽取最多 40 条待译模板发送给 AI 并写入词典。 */
    public static void flushPendingBatch() {
        List<String> batch = new ArrayList<>();
        try {
            TranslationProvider p = validateAndResolveBatchProvider();
            if (p == null) return;
            String s;
            while (batch.size() < 40 && (s = QUEUE.poll()) != null) batch.add(s);
            if (batch.isEmpty()) return;
            long t0 = System.currentTimeMillis();
            ModLog.HUD.info("HUD 开始 AI 批量翻译（本批 {} 条，接口：{}）", batch.size(), p);
            String lang = TranslationPolicy.getEffectiveLanguageCode();
            Map<Integer, String> res = AiTranslationGateway.translateBatch(
                    batch, lang, TranslationPolicy.targetLanguageName(lang), p, TranslationContext.forTooltip(null));
            boolean changed = false;
            int okCount = 0;
            int failCount = 0;
            long now = System.currentTimeMillis();
            for (int i = 0; i < batch.size(); i++) {
                String tpl = batch.get(i);
                String tr = res.get(i);
                if (tr != null && TranslationUtil.placeholdersMatch(tpl, tr)) {
                    DictionaryService.put(tpl, tr, p.name());
                    changed = true;
                    okCount++;
                    ModLog.HUD.info("  [HUD AI] {} => {}",
                            TranslationUtil.stripColorCodes(tpl), TranslationUtil.stripColorCodes(tr));
                } else {
                    FAILED.put(tpl, now);
                    failCount++;
                    ModLog.DEBUG.info("AI rejected: {} => {}", tpl, tr);
                }
                PENDING.remove(tpl);
            }
            if (changed) DictionaryService.save();
            ModLog.HUD.info("HUD AI 批量翻译完成：本批 {} 条，成功 {} 条，失败 {} 条，耗时 {} ms",
                    batch.size(), okCount, failCount, System.currentTimeMillis() - t0);
        } catch (Throwable e) {
            long now = System.currentTimeMillis();
            for (String tpl : batch) {
                FAILED.put(tpl, now);
                PENDING.remove(tpl);
            }
            ModLog.HUD.warn("HUD 批量翻译失败：{}", e.getMessage());
            ModLog.DEBUG.info("AI batch failed ({} lines): {}", batch.size(), e);
        }
    }

    private static Component translateLine(Component original) {
        String formatted = ComponentFormatting.toFormattedString(original);
        if (formatted.isEmpty()) return null;
        String deterministic = cHudTranslation(formatted, "SIDEBAR");
        if (deterministic != null) return remember(formatted, deterministic);
        Component cached = CACHE.get(formatted);
        if (cached != null) return cached;
        if (!TranslationUtil.needsTranslation(formatted)) return null;

        ModConfig c = ModConfig.INSTANCE;
        String out = c.item.usePhrasebook ? PhraseBook.translate(formatted) : null;
        if (out == null) out = EnchantHints.translateList(formatted);
        if (out == null) {
            TranslationUtil.Template t = c.api.normalizeNumbers
                    ? TranslationUtil.normalize(formatted)
                    : TranslationUtil.Template.raw(formatted);
            String tr = DictionaryService.get(t.text, provider().name());
            if (tr != null && !tr.isEmpty()) {
                out = TranslationUtil.restore(tr, t.numbers);
            } else if (c.hud.useAi) {
                enqueue(t.text);
            }
        }
        CoverageService.record(formatted, out != null, HudSurfaceType.SIDEBAR_ROW.legacyKey);
        return remember(formatted, out);
    }

    private static Component hudText(Component original, String surface) {
        ModConfig c = ModConfig.INSTANCE;
        if (original == null || c == null || !c.general.enabled || !c.item.usePhrasebook) return original;
        String formatted = ComponentFormatting.toFormattedString(original);
        String key = "HUD:" + surface + ":" + formatted;
        Component cached = WORLD_CACHE.get(key);
        if (cached != null) return cached;
        String out = HudText.translate(formatted, surface);
        CoverageService.record(formatted, out != null, surface);
        if (out == null) return original;
        ModLog.HUD.info("HUD[{}] 翻译：{} => {}", surface,
                TranslationUtil.stripColorCodes(formatted), TranslationUtil.stripColorCodes(out));
        Component translated = ComponentFormatting.parseColorCodes(out);
        if (WORLD_CACHE.size() > 3000) WORLD_CACHE.clear();
        WORLD_CACHE.put(key, translated);
        return translated;
    }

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
                if (ModLog.isDebugMode() && cell != null) {
                    ModLog.DEBUG.info("grid cell: {}{}", ComponentFormatting.toFormattedString(cell),
                            t != null ? " => " + ComponentFormatting.toFormattedString(t) : " (not yet)");
                }
                if (t != null) any = true;
                out.add(t != null ? t : cell);
            }
            if (!any) return null;
            MutableComponent m = MutableComponent.create((ComponentContents) gridCtor.newInstance(group, List.copyOf(out)));
            m.setStyle(line.getStyle());
            for (Component s : line.getSiblings()) m.append(s);
            return m;
        } catch (Throwable t) {
            ModLog.DEBUG.info("grid line failed: {}", t);
            return null;
        }
    }

    private static Component lookupComponent(Component original) {
        try {
            String formatted = ComponentFormatting.toFormattedString(original);
            if (formatted.isEmpty()) return null;
            String contextKey = WHERE.get() + ":" + formatted;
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
            ModLog.HUD.info("表面[{}] 翻译：{} => {}", WHERE.get(),
                    TranslationUtil.stripColorCodes(formatted).replace("\n", " | "),
                    TranslationUtil.stripColorCodes(out).replace("\n", " | "));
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
        CoverageService.record(formatted, out != null, WHERE.get());
        return out;
    }

    /**
     * 按本地规则、词典缓存与 AI 队列三级顺序解析单行表面文本（未命中时入队并返回 null）。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>英语文本过滤与本地规则检索</b>：跳过非英文行，依次检索世界作用域、区域、模式规则、短语库、附魔及条目名。</li>
     *   <li><b>词典缓存查询</b>：归一化动态数字后查询持久化词典并还原数字占位符。</li>
     *   <li><b>AI 队列入队</b>：若开启 HUD AI 且未处于失败冷却期，则入队等待定时批量翻译。</li>
     * </ol>
     */
    private static String lookupLine0(String formatted) {
        if (formatted.isEmpty()) return null;
        if (!TranslationUtil.needsTranslation(formatted)) {
            ModLog.DEBUG.info("skip (no English): {}", formatted);
            return null;
        }

        // 1. 英语文本过滤与本地规则检索：命中局部规则或词库直接返回
        ModConfig c = ModConfig.INSTANCE;
        String local = lookupLocalLine(formatted, c);
        if (local != null) return local;

        // 2. 词典缓存查询与 3. AI 队列入队
        return lookupDictOrEnqueue(formatted, c);
    }

    private static String lookupLocalLine(String formatted, ModConfig c) {
        if (c.item.usePhrasebook && HudSurfaceType.WORLD_TAG.legacyKey.equals(WHERE.get())) {
            String name = ScopedNames.world(formatted);
            if (name != null) return name;
        }
        String region = cHudTranslation(formatted, "LOCATION");
        if (region != null) return region;
        String rule = PatternRules.translate(formatted);
        if (rule != null) return rule;
        return lookupPhraseOrName(formatted, c.item.usePhrasebook);
    }

    private static String lookupPhraseOrName(String formatted, boolean usePhrasebook) {
        String out = usePhrasebook ? PhraseBook.translate(formatted) : null;
        if (out != null) {
            ModLog.DEBUG.info("phrasebook: {} => {}", formatted, out);
            return out;
        }
        out = EnchantHints.translateList(formatted);
        if (out != null) {
            ModLog.DEBUG.info("enchant list: {} => {}", formatted, out);
            return out;
        }
        out = ItemLinePlanner.bulletName(formatted);
        if (out != null) {
            ModLog.DEBUG.info("name: {} => {}", formatted, out);
        }
        return out;
    }

    private static String lookupDictOrEnqueue(String formatted, ModConfig c) {
        TranslationUtil.Template t = c.api.normalizeNumbers
                ? TranslationUtil.normalize(formatted)
                : TranslationUtil.Template.raw(formatted);
        String tr = DictionaryService.get(t.text, provider().name());
        if (tr != null && !tr.isEmpty()) {
            ModLog.DEBUG.info("dictionary: {} => {}", t.text, tr);
            return TranslationUtil.restore(tr, t.numbers);
        }
        if (c.hud.useAi) {
            enqueue(t.text);
            if (ModLog.isDebugMode()) {
                ModLog.DEBUG.info("queued for AI ({}): {}{}", provider(), t.text,
                        FAILED.containsKey(t.text) ? " [failed recently]" : "");
            }
        } else {
            ModLog.DEBUG.info("not translated (hudUseAI off): {}", t.text);
        }
        return null;
    }

    private static String cHudTranslation(String formatted, String surface) {
        ModConfig c = ModConfig.INSTANCE;
        return c != null && c.item.usePhrasebook ? HudText.translate(formatted, surface) : null;
    }

    /**
     * 翻译快捷栏上方显示的手持物品名称组件。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>缓存与英文过滤</b>：命中内存缓存直接返回，非英文文本跳过。</li>
     *   <li><b>本地名称表与词缀匹配</b>：依次尝试重铸名、短语库、校对名称表及列表/宽松名称匹配。</li>
     *   <li><b>词典与术语表回退及 AI 入队</b>：查询当前与全服务商词典并按需回退术语表，仍缺失且开启 HUD AI 时入队。</li>
     * </ol>
     */
    private static Component translateItemName(Component text) {
        // 1. 缓存与英文过滤
        String formatted = ComponentFormatting.toFormattedString(text).trim();
        if (formatted.isEmpty()) return null;
        Component cached = CACHE.get(formatted);
        if (cached != null) return cached;
        if (!TranslationUtil.needsTranslation(formatted)) return null;

        // 2. 本地名称表与词缀匹配
        ModConfig c = ModConfig.INSTANCE;
        String named = translateNamedItemLocally(formatted, c.item.usePhrasebook);
        if (named != null) return remember(formatted, named);

        // 3. 词典与术语表回退及 AI 入队
        TranslationUtil.Template t = c.api.normalizeNumbers
                ? TranslationUtil.normalize(formatted)
                : TranslationUtil.Template.raw(formatted);
        String out = lookupItemNameInDict(t);
        if (out == null && c.item.usePhrasebook) out = PhraseBook.translate(formatted);
        if (out == null && c.api.useGlossary) out = lookupGlossaryItemName(formatted);
        if (out == null && c.hud.useAi) enqueue(t.text);
        return remember(formatted, out);
    }

    private static String translateNamedItemLocally(String formatted, boolean usePhrasebook) {
        String named = TableNames.translateReforgedName(formatted);
        if (named == null && usePhrasebook) named = PhraseBook.translate(formatted);
        if (named == null) named = TableNames.translateName(formatted);
        if (named == null) named = ItemLinePlanner.bulletName(formatted);
        if (named == null) named = ItemLinePlanner.looseName(formatted);
        return named;
    }

    private static String lookupItemNameInDict(TranslationUtil.Template t) {
        String tr = DictionaryService.get(t.text, provider().name());
        if (tr == null || tr.isEmpty()) {
            for (TranslationProvider p : TranslationProvider.values()) {
                tr = DictionaryService.get(t.text, p.name());
                if (tr != null && !tr.isEmpty()) break;
            }
        }
        return (tr != null && !tr.isEmpty()) ? TranslationUtil.restore(tr, t.numbers) : null;
    }

    private static String lookupGlossaryItemName(String formatted) {
        String plain = TranslationUtil.stripColorCodes(formatted).trim();
        String g = Glossary.index().exact(plain);
        if (g == null || g.equals(plain)) return null;
        String lead = formatted.startsWith("§") ? leadingCodes(formatted) : "";
        return lead + g;
    }

    private static Component remember(String formatted, String out) {
        if (out == null) return null;
        Component comp = ComponentFormatting.parseColorCodes(out);
        if (CACHE.size() > 3000) CACHE.clear();
        if (CACHE.put(formatted, comp) == null) {
            ModLog.HUD.info("HUD 文本翻译：{} => {}",
                    TranslationUtil.stripColorCodes(formatted), TranslationUtil.stripColorCodes(out));
        }
        return comp;
    }

    private static void enqueue(String template) {
        if (!TranslationPolicy.aiAllowed()) return;
        Long failedAt = FAILED.get(template);
        if (failedAt != null && System.currentTimeMillis() - failedAt < 120_000L) return;
        if (PENDING.add(template)) QUEUE.add(template);
    }

    private static String leadingCodes(String formatted) {
        int i = 0;
        while (i + 1 < formatted.length() && formatted.charAt(i) == '§') i += 2;
        return formatted.substring(0, i);
    }

    /** 校验 HUD 批量 AI 翻译的前置条件并解析可用服务商，不满足时返回 null。 */
    private static TranslationProvider validateAndResolveBatchProvider() {
        ModConfig c = ModConfig.INSTANCE;
        if (c == null || !c.general.enabled || QUEUE.isEmpty() || !TranslationPolicy.aiAllowed()) return null;
        TranslationProvider p = provider();
        return TranslationPolicy.isProviderUsable(p) ? p : null;
    }

    private static TranslationProvider provider() {
        ModConfig c = ModConfig.INSTANCE;
        return c.api.autoItemProvider != null ? c.api.autoItemProvider : TranslationProvider.CUSTOM;
    }
}

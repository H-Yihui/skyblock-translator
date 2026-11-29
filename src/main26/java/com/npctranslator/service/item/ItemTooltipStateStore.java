package com.npctranslator.service.item;

import com.google.common.collect.MapMaker;
import com.npctranslator.config.enums.TranslationProvider;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 物品提示框运行时缓存与状态存储聚合根：统一管控渲染缓存、行映射表、挂起/还原/强刷状态及扩展行节流状态，
 * 避免业务服务与 UI 面板直接操作裸静态 {@code Map/Set}。
 */
public final class ItemTooltipStateStore {
    private static final Map<String, TranslationProvider> TRANSLATED_PROVIDER_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, List<Component>> ITEM_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Map<String, List<Component>>> ITEM_LINE_MAP = new ConcurrentHashMap<>();
    private static final Set<String> PENDING_ITEMS = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static final Map<List<Component>, Boolean> PROCESSED_TOOLTIPS = new MapMaker().weakKeys().makeMap();
    private static final Set<String> REVERTED_ITEMS = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static final Set<String> ACTIVE_TRANSLATED_ITEMS = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static final Set<String> FORCE_AI_ITEMS = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static final Set<Component> MOD_TRANSLATED = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static final Set<String> EXTRA_PENDING = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static final Map<String, Long> EXTRA_LAST = new ConcurrentHashMap<>();
    private static final Set<String> TOGGLED_THIS_TICK = Collections.newSetFromMap(new ConcurrentHashMap<>());

    private static volatile Set<String> lastItemLines = Collections.emptySet();
    private static volatile long lastItemLinesAt = 0;

    private ItemTooltipStateStore() {}

    /** 清空每 Tick 去重集合（在客户端 Tick 末尾调用）。 */
    public static void clearTickToggles() {
        TOGGLED_THIS_TICK.clear();
    }

    /** 标记指定物品与按键后缀在本 Tick 已处理。 */
    public static boolean tryAcquireTickToggle(String toggleKey) {
        return TOGGLED_THIS_TICK.add(toggleKey);
    }

    /** 清理全部物品翻译缓存与激活记录（在清空/删除词典后调用）。 */
    public static void clearRuntimeCaches() {
        ITEM_CACHE.clear();
        ITEM_LINE_MAP.clear();
        ACTIVE_TRANSLATED_ITEMS.clear();
    }

    /** 清空所有缓存及待翻译、还原、挂起标记（断线离开服务器时调用）。 */
    public static void clearOnDisconnect() {
        ITEM_CACHE.clear();
        ITEM_LINE_MAP.clear();
        PENDING_ITEMS.clear();
        ACTIVE_TRANSLATED_ITEMS.clear();
        REVERTED_ITEMS.clear();
    }

    /** 按菜单后缀清理失效的菜单项缓存（用于 Shift/Ctrl + M 强制重译整页）。 */
    public static void invalidateMenu(String menu) {
        if (menu == null) return;
        String suffix = "@" + menu;
        for (String key : new ArrayList<>(ITEM_CACHE.keySet())) {
            if (key.endsWith(suffix)) {
                ITEM_CACHE.remove(key);
                ITEM_LINE_MAP.remove(key);
                ACTIVE_TRANSLATED_ITEMS.remove(key);
                TRANSLATED_PROVIDER_CACHE.remove(key);
            }
        }
    }

    public static boolean isAlreadyTranslated(String cacheKey) {
        return ACTIVE_TRANSLATED_ITEMS.contains(cacheKey) && ITEM_CACHE.containsKey(cacheKey);
    }

    public static boolean hasErrorCached(String cacheKey) {
        return !ACTIVE_TRANSLATED_ITEMS.contains(cacheKey)
                && ITEM_CACHE.containsKey(cacheKey)
                && ITEM_CACHE.get(cacheKey).stream().anyMatch(t -> t.getString().startsWith("⚠"));
    }

    public static TranslationProvider getProvider(String cacheKey) {
        return TRANSLATED_PROVIDER_CACHE.get(cacheKey);
    }

    public static TranslationProvider getProviderOrDefault(String cacheKey, TranslationProvider def) {
        return TRANSLATED_PROVIDER_CACHE.getOrDefault(cacheKey, def);
    }

    public static List<Component> getCachedTooltip(String cacheKey) {
        return ITEM_CACHE.get(cacheKey);
    }

    public static boolean containsCachedTooltip(String cacheKey) {
        return ITEM_CACHE.containsKey(cacheKey);
    }

    public static void putCachedTooltip(String cacheKey, List<Component> tooltip) {
        ITEM_CACHE.put(cacheKey, tooltip);
    }

    public static Map<String, List<Component>> getLineMap(String cacheKey) {
        return ITEM_LINE_MAP.get(cacheKey);
    }

    public static void putLineMap(String cacheKey, Map<String, List<Component>> lineMap) {
        ITEM_LINE_MAP.put(cacheKey, lineMap);
    }

    public static boolean isPending(String cacheKey) {
        return PENDING_ITEMS.contains(cacheKey);
    }

    public static void markPending(String cacheKey) {
        PENDING_ITEMS.add(cacheKey);
    }

    public static void unmarkPending(String cacheKey) {
        PENDING_ITEMS.remove(cacheKey);
    }

    public static boolean isActive(String cacheKey) {
        return ACTIVE_TRANSLATED_ITEMS.contains(cacheKey);
    }

    public static void activate(String cacheKey, TranslationProvider provider) {
        ACTIVE_TRANSLATED_ITEMS.add(cacheKey);
        TRANSLATED_PROVIDER_CACHE.put(cacheKey, provider);
    }

    public static void deactivate(String cacheKey) {
        ACTIVE_TRANSLATED_ITEMS.remove(cacheKey);
    }

    public static boolean isReverted(String cacheKey) {
        return REVERTED_ITEMS.contains(cacheKey);
    }

    public static void markReverted(String cacheKey) {
        ACTIVE_TRANSLATED_ITEMS.remove(cacheKey);
        REVERTED_ITEMS.add(cacheKey);
        TRANSLATED_PROVIDER_CACHE.remove(cacheKey);
        ITEM_CACHE.remove(cacheKey);
        ITEM_LINE_MAP.remove(cacheKey);
    }

    public static void clearForRetranslate(String cacheKey, TranslationProvider provider, boolean forceAi) {
        ITEM_CACHE.remove(cacheKey);
        ITEM_LINE_MAP.remove(cacheKey);
        PENDING_ITEMS.remove(cacheKey);
        REVERTED_ITEMS.remove(cacheKey);
        activate(cacheKey, provider);
        if (forceAi) {
            FORCE_AI_ITEMS.add(cacheKey);
        }
    }

    /** 整页扫描启动前标记物品进入挂起并激活目标服务商（移除已还原标记）。 */
    public static void markPagePending(String cacheKey, TranslationProvider provider) {
        PENDING_ITEMS.add(cacheKey);
        activate(cacheKey, provider);
        REVERTED_ITEMS.remove(cacheKey);
    }

    public static void clearAfterPageEmpty(String cacheKey) {
        ACTIVE_TRANSLATED_ITEMS.remove(cacheKey);
        TRANSLATED_PROVIDER_CACHE.remove(cacheKey);
    }

    public static boolean consumeForceAi(String cacheKey) {
        return FORCE_AI_ITEMS.remove(cacheKey);
    }

    public static void markProcessedTooltip(List<Component> tooltip) {
        PROCESSED_TOOLTIPS.put(tooltip, Boolean.TRUE);
    }

    public static boolean isProcessedTooltip(List<Component> tooltip) {
        return PROCESSED_TOOLTIPS.containsKey(tooltip);
    }

    public static void markModTranslated(Component line) {
        MOD_TRANSLATED.add(line);
    }

    public static boolean isModTranslated(Component line) {
        return MOD_TRANSLATED.contains(line);
    }

    public static boolean tryAcquireExtraPending(String cacheKey, long now) {
        Long last = EXTRA_LAST.get(cacheKey);
        if (last != null && now - last < 1500L) return false;
        if (!EXTRA_PENDING.add(cacheKey)) return false;
        EXTRA_LAST.put(cacheKey, now);
        if (EXTRA_LAST.size() > 2000) EXTRA_LAST.clear();
        return true;
    }

    public static void releaseExtraPending(String cacheKey) {
        EXTRA_PENDING.remove(cacheKey);
    }

    public static void recordLastItemLines(Set<String> known) {
        lastItemLines = known;
        lastItemLinesAt = System.currentTimeMillis();
    }

    public static Set<String> recentItemLines() {
        return System.currentTimeMillis() - lastItemLinesAt < 250
                ? lastItemLines
                : Collections.emptySet();
    }
}

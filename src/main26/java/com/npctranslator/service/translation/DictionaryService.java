package com.npctranslator.service.translation;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.npctranslator.config.ModConfig;
import com.npctranslator.config.ModPaths;
import com.npctranslator.config.TranslationPolicy;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.lexicon.TermFixes;
import com.npctranslator.service.translation.domain.DictNamespace;
import com.npctranslator.text.TranslationUtil;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 持久化翻译词典服务：管理 {@code config/npcTranslator/dict.json} 的加载、保存、
 * 菜单命名空间分层查询（{@code PROVIDER@menu} 回退共享 {@code PROVIDER}）及检索清理。
 */
public final class DictionaryService {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static ConcurrentHashMap<String, String> dictionary = new ConcurrentHashMap<>();

    private DictionaryService() {}

    /** 从磁盘加载持久化翻译词典。 */
    public static void load() {
        if (Files.exists(ModPaths.DICTIONARY)) {
            try (Reader reader = Files.newBufferedReader(ModPaths.DICTIONARY, StandardCharsets.UTF_8)) {
                Type type = new TypeToken<ConcurrentHashMap<String, String>>() {}.getType();
                ConcurrentHashMap<String, String> loaded = GSON.fromJson(reader, type);
                if (loaded != null) {
                    dictionary = loaded;
                }
                ModLog.DICT.info("加载翻译词典 {} 成功，共 {} 条",
                        ModPaths.displayPath(ModPaths.DICTIONARY), dictionary.size());
            } catch (Exception e) {
                ModLog.DICT.error("加载翻译词典失败", e);
            }
        } else {
            ModLog.DICT.info("未找到翻译词典 {}，使用空词典", ModPaths.displayPath(ModPaths.DICTIONARY));
        }
    }

    /** 构造词典命名空间字符串（如 {@code CUSTOM@Bazaar ➜ Mining} 或 {@code CUSTOM}）。 */
    public static String namespace(TranslationProvider provider, String menu) {
        return new DictNamespace(provider, menu).scopedKey();
    }

    /** 优先查询当前菜单下的专用译文，未命中再回退到所有菜单共享的译文。 */
    public static String getWithFallback(String template, TranslationProvider provider, String menu) {
        if (provider == null) return null;
        if (menu != null) {
            String s = get(template, namespace(provider, menu));
            if (s != null && !s.isEmpty()) return s;
        }
        return get(template, provider.name());
    }

    /** 按显式命名空间查询译文；纯本地模式下拒绝复用历史 AI 缓存（{@code ITEM_SEEN} 标记除外）。 */
    public static String get(String original, String provider) {
        if (!"ITEM_SEEN".equals(provider) && !TranslationPolicy.aiAllowed()) return null;
        return TermFixes.apply(dictionary.get(provider + ":" + original));
    }

    /** 写入词典条目（不自动刷盘，批译结束后统一调用 {@link #save()}）。 */
    public static void put(String original, String translated, String provider) {
        if (original == null || translated == null || original.trim().isEmpty() || translated.trim().isEmpty()) return;
        dictionary.put(provider + ":" + original, translated);
    }

    /** 检查词典是否存在指定命名空间的条目。 */
    public static boolean has(String original, String provider) {
        return dictionary.containsKey(provider + ":" + original);
    }

    /** 移除单条精确缓存条目。 */
    public static void remove(String original, String provider) {
        if (original != null) dictionary.remove(provider + ":" + original);
    }

    /** 忘记指定聊天行对应的原句及归一化模板缓存。 */
    public static void forgetChatText(String formatted, String dictProvider) {
        ModConfig cfg = ModConfig.INSTANCE;
        boolean normalize = cfg == null || cfg.api.normalizeNumbers;
        TranslationUtil.Template t = normalize
                ? TranslationUtil.normalize(formatted)
                : TranslationUtil.Template.raw(formatted);
        remove(t.text, dictProvider);
        remove(formatted, dictProvider);
    }

    /** 清空全部词典条目并删除持久化文件。 */
    public static void clear() {
        int removed = dictionary.size();
        dictionary.clear();
        try {
            Files.deleteIfExists(ModPaths.DICTIONARY);
            ModLog.DICT.info("已清空翻译词典（移除 {} 条）", removed);
        } catch (IOException e) {
            ModLog.DICT.warn("删除翻译词典文件失败", e);
        }
    }

    /** 查找原文或译文包含关键字的条目（忽略颜色代码，不区分大小写）。 */
    public static List<Map.Entry<String, String>> find(String keyword, int limit) {
        List<Map.Entry<String, String>> out = new ArrayList<>();
        String kw = keyword.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> e : dictionary.entrySet()) {
            if (matches(e, kw)) {
                out.add(e);
                if (out.size() >= limit) break;
            }
        }
        return out;
    }

    /** 返回当前词典总条目数。 */
    public static int size() {
        return dictionary.size();
    }

    /** 移除原文或译文命中关键字的条目，并在有删除时落盘。 */
    public static int removeMatching(String keyword) {
        String kw = keyword.toLowerCase(Locale.ROOT);
        int n = 0;
        for (Map.Entry<String, String> e : new ArrayList<>(dictionary.entrySet())) {
            if (matches(e, kw) && dictionary.remove(e.getKey()) != null) n++;
        }
        if (n > 0) {
            ModLog.DICT.info("按关键词「{}」移除词典条目 {} 条", keyword, n);
            save();
        }
        return n;
    }

    /** 统计每个菜单下保存的条目数，按数量降序排列。 */
    public static List<Map.Entry<String, Integer>> menus() {
        Map<String, Integer> count = new HashMap<>();
        for (String key : dictionary.keySet()) {
            String menu = menuOf(key);
            if (menu != null) count.merge(menu, 1, Integer::sum);
        }
        List<Map.Entry<String, Integer>> out = new ArrayList<>(count.entrySet());
        out.sort((a, b) -> b.getValue() - a.getValue());
        return out;
    }

    /** 删除所有菜单名称包含关键字（不区分大小写）的已保存条目。 */
    public static int removeMenu(String keyword) {
        String kw = keyword.toLowerCase(Locale.ROOT);
        int n = 0;
        for (Map.Entry<String, String> e : new ArrayList<>(dictionary.entrySet())) {
            String menu = menuOf(e.getKey());
            if (menu != null && menu.toLowerCase(Locale.ROOT).contains(kw)
                    && dictionary.remove(e.getKey()) != null) {
                n++;
            }
        }
        if (n > 0) {
            ModLog.DICT.info("按菜单关键词「{}」移除词典条目 {} 条", keyword, n);
            save();
        }
        return n;
    }

    /** 删除指定精确菜单名称下的所有已保存条目。 */
    public static int removeMenuExact(String menu) {
        int n = 0;
        for (String key : new ArrayList<>(dictionary.keySet())) {
            if (menu.equals(menuOf(key)) && dictionary.remove(key) != null) n++;
        }
        if (n > 0) {
            ModLog.DICT.info("已移除菜单「{}」下的词典条目 {} 条", menu, n);
            save();
        }
        return n;
    }

    /** 提取条目键所属的菜单名（如 {@code "CUSTOM@Bazaar ➜ Mining:..."} → {@code "Bazaar ➜ Mining"}），共享条目返回 null。 */
    public static String menuOf(String key) {
        int colon = key.indexOf(':');
        String ns = colon >= 0 ? key.substring(0, colon) : key;
        int at = ns.indexOf('@');
        return at >= 0 ? ns.substring(at + 1) : null;
    }

    /** 将内存词典持久化写入磁盘。 */
    public static synchronized void save() {
        ModPaths.ensureDir();
        try (Writer writer = Files.newBufferedWriter(ModPaths.DICTIONARY, StandardCharsets.UTF_8)) {
            GSON.toJson(dictionary, writer);
            ModLog.DICT.debug("保存翻译词典 {} 成功，共 {} 条",
                    ModPaths.displayPath(ModPaths.DICTIONARY), dictionary.size());
        } catch (Exception e) {
            ModLog.DICT.error("保存翻译词典失败", e);
        }
    }

    private static boolean matches(Map.Entry<String, String> e, String kw) {
        String key = e.getKey();
        if (key.startsWith("ITEM_SEEN:")) return false;
        int colon = key.indexOf(':');
        String original = colon >= 0 ? key.substring(colon + 1) : key;
        return TranslationUtil.stripColorCodes(original).toLowerCase(Locale.ROOT).contains(kw)
                || TranslationUtil.stripColorCodes(e.getValue()).toLowerCase(Locale.ROOT).contains(kw);
    }
}

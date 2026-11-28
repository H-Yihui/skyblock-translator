package com.npctranslator;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.npctranslator.config.ModPaths;
import com.npctranslator.log.ModLog;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.ConcurrentHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class TranslationDictionary {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    // 原文 -> 译文
    private static ConcurrentHashMap<String, String> dictionary = new ConcurrentHashMap<>();

    // 加载翻译词典
    public static void load() {
        if (Files.exists(ModPaths.DICTIONARY)) {
            try (Reader reader = Files.newBufferedReader(ModPaths.DICTIONARY, StandardCharsets.UTF_8)) {
                Type type = new TypeToken<ConcurrentHashMap<String, String>>() {}.getType();
                ConcurrentHashMap<String, String> loaded = GSON.fromJson(reader, type);
                if (loaded != null) {
                    dictionary = loaded;
                }
            } catch (Exception e) {
                ModLog.DICT.error("加载翻译词典失败", e);
            }
        }
    }

    public static String get(String original, String provider) {
        // 仅校对表 / 校对表 + 社区语料：不使用以前 AI 翻译的结果
        if (!"ITEM_SEEN".equals(provider) && !NPCTranslatorClient.aiAllowed()) return null;
        return TermFixes.apply(dictionary.get(provider + ":" + original));
    }

    public static void put(String original, String translated, String provider) {
        if (original == null || translated == null || original.trim().isEmpty() || translated.trim().isEmpty()) return;
        dictionary.put(provider + ":" + original, translated);
    }

    public static boolean has(String original, String provider) {
        return dictionary.containsKey(provider + ":" + original);
    }

    public static void clear() {
        dictionary.clear();
        try {
            Files.deleteIfExists(ModPaths.DICTIONARY);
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

    public static int size() {
        return dictionary.size();
    }

    public static int removeMatching(String keyword) {
        String kw = keyword.toLowerCase(Locale.ROOT);
        int n = 0;
        for (Map.Entry<String, String> e : new ArrayList<>(dictionary.entrySet())) {
            if (matches(e, kw) && dictionary.remove(e.getKey()) != null) n++;
        }
        if (n > 0) save();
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
        for (String key : new ArrayList<>(dictionary.keySet())) {
            String menu = menuOf(key);
            if (menu != null && menu.toLowerCase(Locale.ROOT).contains(kw) && dictionary.remove(key) != null) n++;
        }
        if (n > 0) save();
        return n;
    }

    /** 删除指定精确菜单名称下的所有已保存条目。 */
    public static int removeMenuExact(String menu) {
        int n = 0;
        for (String key : new ArrayList<>(dictionary.keySet())) {
            if (menu.equals(menuOf(key)) && dictionary.remove(key) != null) n++;
        }
        if (n > 0) save();
        return n;
    }

    /** 提取条目键所属的菜单名（如 "CUSTOM@Bazaar ➜ Mining:..." → "Bazaar ➜ Mining"），共享条目返回 null。 */
    public static String menuOf(String key) {
        int colon = key.indexOf(':');
        String ns = colon >= 0 ? key.substring(0, colon) : key;
        int at = ns.indexOf('@');
        return at >= 0 ? ns.substring(at + 1) : null;
    }

    public static void remove(String original, String provider) {
        if (original != null) dictionary.remove(provider + ":" + original);
    }

    public static synchronized void save() {
        ModPaths.ensureDir();
        try (Writer writer = Files.newBufferedWriter(ModPaths.DICTIONARY, StandardCharsets.UTF_8)) {
            GSON.toJson(dictionary, writer);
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

package com.npctranslator;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.lang.reflect.Type;
import java.util.concurrent.ConcurrentHashMap;

public class TranslationDictionary {
    private static final File DICT_FILE = new File(FabricLoader.getInstance().getConfigDir().toFile(), "npc_translator_dict.json");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    
    // 原文 -> 译文
    private static ConcurrentHashMap<String, String> dictionary = new ConcurrentHashMap<>();

    public static void load() {
        if (DICT_FILE.exists()) {
            try (FileReader reader = new FileReader(DICT_FILE)) {
                Type type = new TypeToken<ConcurrentHashMap<String, String>>() {}.getType();
                ConcurrentHashMap<String, String> loaded = GSON.fromJson(reader, type);
                if (loaded != null) {
                    dictionary = loaded;
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    public static synchronized void save() {
        try (FileWriter writer = new FileWriter(DICT_FILE)) {
            GSON.toJson(dictionary, writer);
        } catch (Exception e) {
            e.printStackTrace();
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
        if (DICT_FILE.exists()) {
            DICT_FILE.delete();
        }
    }

    public static void remove(String original, String provider) {
        if (original != null) dictionary.remove(provider + ":" + original);
    }

    /** 查找原文或译文包含关键字的条目（忽略颜色代码，不区分大小写）。 */
    public static java.util.List<java.util.Map.Entry<String, String>> find(String keyword, int limit) {
        java.util.List<java.util.Map.Entry<String, String>> out = new java.util.ArrayList<>();
        String kw = keyword.toLowerCase(java.util.Locale.ROOT);
        for (java.util.Map.Entry<String, String> e : dictionary.entrySet()) {
            if (matches(e, kw)) {
                out.add(e);
                if (out.size() >= limit) break;
            }
        }
        return out;
    }

    public static int removeMatching(String keyword) {
        String kw = keyword.toLowerCase(java.util.Locale.ROOT);
        int n = 0;
        for (java.util.Map.Entry<String, String> e : new java.util.ArrayList<>(dictionary.entrySet())) {
            if (matches(e, kw) && dictionary.remove(e.getKey()) != null) n++;
        }
        if (n > 0) save();
        return n;
    }

    private static boolean matches(java.util.Map.Entry<String, String> e, String kw) {
        String key = e.getKey();
        if (key.startsWith("ITEM_SEEN:")) return false;
        int colon = key.indexOf(':');
        String original = colon >= 0 ? key.substring(colon + 1) : key;
        return TranslationUtil.stripColorCodes(original).toLowerCase(java.util.Locale.ROOT).contains(kw)
                || TranslationUtil.stripColorCodes(e.getValue()).toLowerCase(java.util.Locale.ROOT).contains(kw);
    }

    /** 提取条目键所属的菜单名（如 "CUSTOM@Bazaar ➜ Mining:..." → "Bazaar ➜ Mining"），共享条目返回 null。 */
    public static String menuOf(String key) {
        int colon = key.indexOf(':');
        String ns = colon >= 0 ? key.substring(0, colon) : key;
        int at = ns.indexOf('@');
        return at >= 0 ? ns.substring(at + 1) : null;
    }

    /** 统计每个菜单下保存的条目数，按数量降序排列。 */
    public static java.util.List<java.util.Map.Entry<String, Integer>> menus() {
        java.util.Map<String, Integer> count = new java.util.HashMap<>();
        for (String key : dictionary.keySet()) {
            String menu = menuOf(key);
            if (menu != null) count.merge(menu, 1, Integer::sum);
        }
        java.util.List<java.util.Map.Entry<String, Integer>> out = new java.util.ArrayList<>(count.entrySet());
        out.sort((a, b) -> b.getValue() - a.getValue());
        return out;
    }

    /** 删除所有菜单名称包含关键字（不区分大小写）的已保存条目。 */
    public static int removeMenu(String keyword) {
        String kw = keyword.toLowerCase(java.util.Locale.ROOT);
        int n = 0;
        for (String key : new java.util.ArrayList<>(dictionary.keySet())) {
            String menu = menuOf(key);
            if (menu != null && menu.toLowerCase(java.util.Locale.ROOT).contains(kw) && dictionary.remove(key) != null) n++;
        }
        if (n > 0) save();
        return n;
    }

    /** 删除指定精确菜单名称下的所有已保存条目。 */
    public static int removeMenuExact(String menu) {
        int n = 0;
        for (String key : new java.util.ArrayList<>(dictionary.keySet())) {
            if (menu.equals(menuOf(key)) && dictionary.remove(key) != null) n++;
        }
        if (n > 0) save();
        return n;
    }

    public static int size() {
        return dictionary.size();
    }
}

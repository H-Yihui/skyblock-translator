package com.npctranslator.service.lexicon;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.npctranslator.log.ModLog;
import com.npctranslator.text.TranslationUtil;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 来自人工校对术语表（defaults/table_names.json）的名称数据：涵盖物品、宠物、生物、区域、
 * 重铸与附魔，以及从表格备注中提取的社区别称。
 * 提示框上的物品名可能带有前置重铸与后置星级，均在此统一拆解处理。
 */
public final class TableNames {
    private static final String RESOURCE = "/assets/hypixel-npc-and-items-translate/defaults/table_names.json";
    private static final String FIXES = "/assets/hypixel-npc-and-items-translate/defaults/npc_translator_fixes.json";

    /** "Big Brain III"、"Absorb 1-4"：名称后紧跟等级或范围。 */
    private static final Pattern TIER = Pattern.compile("^(.+?) ([IVXLCDM]+|\\d+(?:-\\d+)?)$");

    /** "2x Fire Spiral Rune I"：名称前方带有数量前缀。 */
    private static final Pattern COUNT = Pattern.compile("^((?:§[0-9a-fk-or])*)(\\d[\\d,]*x )(.+)$");
    private static final String VANILLA = "/assets/hypixel-npc-and-items-translate/defaults/vanilla_names.json";

    /** 来自 NEU 物品列表的受保护名称：看似“重铸 + 物品”但实际为完整物品名（如 "Refined Mithril"、"Giant Cleaver"）。 */
    private static final String NOT_REFORGED_RES = "/assets/hypixel-npc-and-items-translate/defaults/not_reforged.json";
    private static Set<String> notReforged = Collections.emptySet();
    private static volatile boolean loaded = false;
    private static Map<String, String> names = Collections.emptyMap();
    private static Map<String, List<String>> aliases = Collections.emptyMap();

    /** 同时会作为物品名前缀出现的重铸名称（如 "Heroic Hyperion"）。 */
    private static Map<String, String> reforges = Collections.emptyMap();

    private static final Pattern PET = Pattern.compile("^\\[Lvl (\\d+)\\] (.+)$");

    /** 物品名末尾的星级、大师星等装饰符号。 */
    private static final Pattern SUFFIX = Pattern.compile("^(.*?[^\\s✪➊➋➌➍➎⚚✦✿◆♦●])((?:\\s*[✪➊➋➌➍➎⚚✦✿◆♦●]+)+.*)$");
    private static final Pattern LEAD = Pattern.compile("^((?:§[0-9a-fk-or])*)");
    private static final Pattern ICON_LEAD = Pattern.compile("^(?:[\\uE000-\\uF8FF\\u2600-\\u27BF]+\\s+)+");

    private TableNames() {}

    /** 全部名称映射，供术语表与短语库加载使用。 */
    public static Map<String, String> all() {
        load();
        return names;
    }

    public static String exact(String en) {
        load();
        return names.get(en);
    }

    /**
     * 获取聊天说话者（如 "[NPC] Kelly: ..."）的中文名：优先查找 "Name (NPC)" 条目，其次查普通名称，
     * 但当普通名称同时是重铸名时跳过（例如重铸 Sunny 阳光 ≠ NPC 桑尼）。未命中返回 null。
     */
    public static String npcName(String en) {
        load();
        String zh = names.get(en + " (NPC)");
        if (zh != null) return zh.replaceFirst("\\s*[（(]NPC[)）]$", "");
        if (reforges.containsKey(en)) return null;
        return names.get(en);
    }

    /** 显式重铸前缀优先于可能过时的整名句式缓存。 */
    public static String translateReforgedName(String formatted) {
        load();
        if (formatted == null) return null;
        String plain = TranslationUtil.stripColorCodes(formatted).trim();
        Matcher sm0 = SUFFIX.matcher(plain);
        if (protectedName(sm0.matches() ? sm0.group(1).trim() : plain)) return null;
        String prefix = reforgePrefix(plain);
        if (prefix == null) return null;
        int sp = prefix.length();
        String body = translateName(plain.substring(sp + 1));
        if (body == null) return null;
        Matcher lm = LEAD.matcher(formatted);
        String lead = lm.find() ? lm.group(1) : "";
        // 常规路径可以完整保留星级颜色与后缀装饰。
        String regular = translateName(formatted);
        String joined = lead + reforges.get(plain.substring(0, sp)) + " ";
        if (regular != null && regular.startsWith(joined)) return regular;
        return joined + body;
    }

    /**
     * 翻译带 § 格式码的物品名称行：精确匹配、"[Lvl 100] 宠物"、"重铸 物品名 ✪✪✪"。
     * 若术语表中无基础名称条目则返回 null。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>重铸与精确直译</b>：优先按“校对重铸 + 校对物品”组合翻译，其次尝试整名精确匹配。</li>
     *   <li><b>数量前缀与宠物特判</b>：剥离 {@code 2x } 数量前缀递归翻译，或匹配 {@code [Lvl N] 宠物名}。</li>
     *   <li><b>星级后缀剥离与重铸/等级回退</b>：拆出星级后缀后分别尝试核心名、非受保护重铸前缀及附魔等级后缀。</li>
     * </ol>
     */
    public static String translateName(String formatted) {
        load();
        if (formatted == null || formatted.isEmpty()) return null;

        // 1. 重铸与精确直译：已重铸物品优先按组合规则，避免被旧整名缓存覆盖
        Matcher lm = LEAD.matcher(formatted);
        String lead = lm.find() ? lm.group(1) : "";
        String plain = TranslationUtil.stripColorCodes(formatted).trim();
        String reforged = reforgedName(formatted, plain, lead);
        if (reforged != null) return reforged;
        String zh = names.get(plain);
        if (zh != null) return lead + zh;

        // 2. 数量前缀与宠物特判
        String countPrefixed = translateCountPrefixed(formatted);
        if (countPrefixed != null) return countPrefixed;
        Matcher pet = PET.matcher(plain);
        if (pet.matches()) {
            String p = names.get(pet.group(2));
            return p == null ? null : lead + "[等级 " + pet.group(1) + "] " + p;
        }

        // 3. 星级后缀剥离与重铸/等级回退
        return translateByCoreAndReforge(formatted, plain, lead);
    }

    /** 提取剥离了重铸、星级与宠物等级的英文基础名，供别称查询使用。 */
    public static String baseName(String plain) {
        load();
        if (plain == null) return null;
        plain = plain.trim();
        if (names.containsKey(plain)) return plain;
        Matcher pet = PET.matcher(plain);
        if (pet.matches()) return names.containsKey(pet.group(2)) ? pet.group(2) : null;
        Matcher sm = SUFFIX.matcher(plain);
        String core = sm.matches() ? sm.group(1).trim() : plain;
        if (names.containsKey(core)) return core;
        String prefix = reforgePrefix(core);
        int sp = prefix == null ? -1 : prefix.length();
        if (sp > 0 && reforges.containsKey(core.substring(0, sp)) && names.containsKey(core.substring(sp + 1))) {
            return core.substring(sp + 1);
        }
        return null;
    }

    public static List<String> aliases(String en) {
        load();
        List<String> a = aliases.get(en);
        return a == null ? List.of() : a;
    }

    private static String translateCountPrefixed(String formatted) {
        Matcher cnt = COUNT.matcher(formatted.trim());
        if (!cnt.matches()) return null;
        String rest = translateName(cnt.group(1) + cnt.group(3));
        if (rest == null || !rest.startsWith(cnt.group(1))) return rest;
        return cnt.group(1) + cnt.group(2) + rest.substring(cnt.group(1).length());
    }

    private static String translateByCoreAndReforge(String formatted, String plain, String lead) {
        String suffix = "";
        String core = plain;
        Matcher sm = SUFFIX.matcher(plain);
        if (sm.matches()) {
            core = sm.group(1).trim();
            // 保留原格式化行中星级自身携带的颜色代码
            int at = indexAfterPlain(formatted, core.length());
            suffix = at >= 0 ? formatted.substring(at) : sm.group(2);
        }
        String base = names.get(core);
        String reforge = null;
        if (base == null && !protectedName(core)) {
            String prefix = reforgePrefix(core);
            if (prefix != null) {
                reforge = reforges.get(prefix);
                if (reforge != null) base = names.get(core.substring(prefix.length() + 1));
            }
        }
        if (base == null) {
            reforge = null; // 仅由“附魔 + 等级”组成的名称不应被误判为“重铸 + 物品”。
            base = translateTierName(core);
        }
        if (base == null) return null;
        return lead + (reforge != null ? reforge + " " : "") + base + suffix;
    }

    private static String translateTierName(String core) {
        Matcher tier = TIER.matcher(core);
        if (!tier.matches()) return null;
        String b = names.get(tier.group(1));
        return b != null ? b + " " + tier.group(2) : null;
    }

    /**
     * 按优先级加载人工校对表、修正表、原版译名、去图标裸名索引及受保护名称列表（幂等）。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>主名称表加载</b>：读取 {@code table_names.json} 中的名称、重铸和社区别名。</li>
     *   <li><b>修正表补充</b>：从 {@code npc_translator_fixes.json} 补充缺失的条目。</li>
     *   <li><b>原版名称覆盖</b>：用 {@code vanilla_names.json} 覆盖非重铸原版物品译名。</li>
     *   <li><b>裸名索引构建</b>：为前置图标/对勾条目建立去图标后的回退映射。</li>
     *   <li><b>受保护名称加载</b>：读取 {@code not_reforged.json} 并发布全部引用。</li>
     * </ol>
     */
    private static synchronized void load() {
        if (loaded) return;
        loaded = true;
        Map<String, String> n = new HashMap<>();
        Map<String, List<String>> a = new HashMap<>();
        Map<String, String> r = new HashMap<>();

        // 1. 主名称表加载
        loadPrimaryTable(n, a, r);
        // 2. 修正表补充
        loadFixNames(n);
        // 3. 原版名称覆盖
        loadVanillaNames(n, r);
        // 4. 裸名索引构建
        indexBareIconNames(n);
        // 5. 受保护名称加载
        Set<String> nr = loadNotReforged();

        notReforged = nr;
        names = n;
        aliases = a;
        reforges = r;
        ModLog.DATA.info("校对名称表加载完成：名称 {} 条，重铸 {} 条，别名 {} 组，受保护名称 {} 条",
                n.size(), r.size(), a.size(), nr.size());
    }

    private static void loadPrimaryTable(Map<String, String> n, Map<String, List<String>> a, Map<String, String> r) {
        try (InputStream in = TableNames.class.getResourceAsStream(RESOURCE)) {
            if (in == null) return;
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("names").entrySet()) {
                n.put(e.getKey(), e.getValue().getAsString());
            }
            if (root.has("reforges")) {
                for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("reforges").entrySet()) {
                    r.put(e.getKey(), e.getValue().getAsString());
                }
            }
            if (root.has("aliases")) {
                for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("aliases").entrySet()) {
                    List<String> list = new ArrayList<>();
                    for (JsonElement x : e.getValue().getAsJsonArray()) list.add(x.getAsString());
                    a.put(e.getKey(), list);
                }
            }
        } catch (Exception e) {
            ModLog.DATA.warn("读取校对名称表失败：{}", e.getMessage());
        }
    }

    /** 从内置修正文件中补充单个宝石名称（例如宝石收集页面中的独立 "Topaz"）。 */
    private static void loadFixNames(Map<String, String> n) {
        try (InputStream in = TableNames.class.getResourceAsStream(FIXES)) {
            if (in == null) return;
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            if (!root.has("output")) return;
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("output").entrySet()) {
                if (!e.getKey().startsWith("_")) n.putIfAbsent(e.getKey(), e.getValue().getAsString());
            }
        } catch (Exception e) {
            ModLog.DATA.warn("读取术语修正名称失败：{}", e.getMessage());
        }
    }

    /** 原版物品与方块使用官方译名，优先级高于普通术语表。 */
    private static void loadVanillaNames(Map<String, String> n, Map<String, String> r) {
        try (InputStream in = TableNames.class.getResourceAsStream(VANILLA)) {
            if (in == null) return;
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("names").entrySet()) {
                if (!r.containsKey(e.getKey())) n.put(e.getKey(), e.getValue().getAsString());
            }
        } catch (Exception e) {
            ModLog.DATA.warn("读取原版名称表失败：{}", e.getMessage());
        }
    }

    /** 采集时前方带有图标或对勾的条目（如 "\uE015 Fine Amber Gemstone"），同时为剥离图标后的裸名称建立映射。 */
    private static void indexBareIconNames(Map<String, String> n) {
        Map<String, String> bare = new HashMap<>();
        for (Map.Entry<String, String> e : n.entrySet()) {
            Matcher g = ICON_LEAD.matcher(e.getKey());
            if (!g.find()) continue;
            String k = e.getKey().substring(g.end()).trim();
            String v = ICON_LEAD.matcher(e.getValue()).replaceFirst("").trim();
            if (!k.isEmpty() && !v.isEmpty() && !n.containsKey(k)) bare.putIfAbsent(k, v);
        }
        n.putAll(bare);
    }

    private static Set<String> loadNotReforged() {
        Set<String> nr = new HashSet<>();
        try (InputStream in = TableNames.class.getResourceAsStream(NOT_REFORGED_RES)) {
            if (in != null) {
                for (JsonElement e : JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                        .getAsJsonArray()) {
                    nr.add(e.getAsString());
                }
            }
        } catch (Exception e) {
            ModLog.DATA.warn("读取受保护名称列表失败：{}", e.getMessage());
        }
        return nr;
    }

    /** 按“重铸 + 物品名 + 保留星级”翻译；若非重铸物品则返回 null。 */
    private static String reforgedName(String formatted, String plain, String lead) {
        String core = plain;
        String suffix = "";
        Matcher sm = SUFFIX.matcher(plain);
        if (sm.matches()) {
            core = sm.group(1).trim();
            int at = indexAfterPlain(formatted, core.length());
            suffix = at >= 0 ? formatted.substring(at) : sm.group(2);
        }
        if (protectedName(core)) return null;
        String prefix = reforgePrefix(core);
        if (prefix == null) return null;
        String reforge = reforges.get(prefix);
        String rest = core.substring(prefix.length() + 1);
        if (reforge == null) return null;
        String base = names.get(rest);
        if (base == null) return null;
        return lead + reforge + " " + base + suffix;
    }

    private static boolean protectedName(String core) {
        if (notReforged.contains(core)) return true;
        Matcher tier = TIER.matcher(core);
        return tier.matches() && notReforged.contains(tier.group(1));
    }

    /** 匹配最长的完整重铸前缀（支持多词重铸，如 Green Thumb）。 */
    private static String reforgePrefix(String text) {
        for (int at = text.lastIndexOf(' '); at > 0; at = text.lastIndexOf(' ', at - 1)) {
            String prefix = text.substring(0, at);
            if (reforges.containsKey(prefix)) return prefix;
        }
        return null;
    }

    /** 返回格式化字符串中前 {@code plainLen} 个可见字符（忽略前导空格）结束后的下标。 */
    private static int indexAfterPlain(String formatted, int plainLen) {
        int seen = 0;
        boolean started = false;
        for (int i = 0; i < formatted.length(); i++) {
            char c = formatted.charAt(i);
            if (c == '§' && i + 1 < formatted.length()) { i++; continue; }
            if (!started && Character.isWhitespace(c)) continue;
            started = true;
            seen++;
            if (seen == plainLen) return i + 1;
        }
        return -1;
    }
}

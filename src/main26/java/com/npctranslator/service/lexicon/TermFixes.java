package com.npctranslator.service.lexicon;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.npctranslator.log.ModLog;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 在内置社区语料基础上进行的术语修正（defaults/npc_translator_fixes.json）。
 * <ul>
 *   <li>{@code glossary}：用于覆盖内置术语表的条目（如宝石名称）；</li>
 *   <li>{@code output}：替换已翻译行中残留的英文专有名词
 *       （如 "精细 Topaz 宝石" → "精细黄玉"）。仅处理包含中文的文本行。</li>
 * </ul>
 */
public final class TermFixes {
    private static final String RESOURCE = "/assets/hypixel-npc-and-items-translate/defaults/npc_translator_fixes.json";
    private static final Pattern CJK = Pattern.compile("[\\u4e00-\\u9fff]");
    private static final String QUALITY = "粗糙|有瑕|精细|无瑕|完美";

    private static volatile boolean loaded = false;
    private static Map<String, String> glossary = Collections.emptyMap();
    private static Map<String, String> output = Collections.emptyMap();
    private static Pattern withGem, word, qualitySpace;
    private static final Map<String, String> CACHE = new ConcurrentHashMap<>();

    /** 应用于所有已翻译行的固定用词规范。 */
    private static final Map<String, String> ZH_REPLACE = new LinkedHashMap<>(Map.of());

    static {
        ZH_REPLACE.put("地下墓穴", "地牢"); // 统一用词：Catacombs，包含已保存的旧译文
        ZH_REPLACE.put("水晶残核", "水晶洞窟"); // Crystal Hollows；“残核”是与 Crystal Nucleus 混淆的旧译
        ZH_REPLACE.put("残核", "洞窟");
    }

    private TermFixes() {}

    /** 术语表修正项，覆盖内置术语表中的对应词条。 */
    public static Map<String, String> glossary() {
        load();
        return glossary;
    }

    /** 替换已翻译行中残留的英文专有名词；不含中文的文本保持原样返回。 */
    public static String apply(String translated) {
        if (translated == null || translated.isEmpty()) return translated;
        load();
        if (!CJK.matcher(translated).find()) return translated;
        String cached = CACHE.get(translated);
        if (cached != null) return cached;
        String out = translated;
        for (Map.Entry<String, String> r : ZH_REPLACE.entrySet()) {
            if (out.contains(r.getKey())) out = out.replace(r.getKey(), r.getValue());
        }
        if (word != null && word.matcher(out).find()) {
            out = replace(withGem, out);
            out = replace(word, out);
            out = qualitySpace.matcher(out).replaceAll("$1$2$3");
        }
        if (CACHE.size() > 5000) CACHE.clear();
        CACHE.put(translated, out);
        return out;
    }

    private static synchronized void load() {
        if (loaded) return;
        loaded = true;
        Map<String, String> g = new LinkedHashMap<>(), o = new LinkedHashMap<>();
        try (InputStream in = TermFixes.class.getResourceAsStream(RESOURCE)) {
            if (in != null) {
                JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                read(root, "glossary", g);
                read(root, "output", o);
            }
        } catch (Exception e) {
            ModLog.DATA.warn("读取术语修正配置失败：{}", e.getMessage());
        }
        glossary = Collections.unmodifiableMap(g);
        output = Collections.unmodifiableMap(o);
        if (!o.isEmpty()) {
            List<String> names = new ArrayList<>(o.keySet());
            names.sort((a, b) -> b.length() - a.length());
            StringBuilder alt = new StringBuilder();
            for (String n : names) {
                if (alt.length() > 0) alt.append('|');
                alt.append(Pattern.quote(n));
            }
            // 名称紧邻的前方字母仅在不是颜色代码（如 §a）时才视为同一单词的一部分
            String name = "(?<!(?<!§)[A-Za-z])(" + alt + ")(?![A-Za-z])";
            withGem = Pattern.compile(name + "\\s*(?:§[0-9a-fk-or])*\\s*宝石");
            word = Pattern.compile(name);
            StringBuilder zh = new StringBuilder();
            for (String v : o.values()) {
                if (zh.length() > 0) zh.append('|');
                zh.append(Pattern.quote(v));
            }
            qualitySpace = Pattern.compile("(" + QUALITY + ")\\s+((?:§[0-9a-fk-or])*)(" + zh + ")");
        }
        ModLog.DATA.info("术语修正表加载完成：术语 {} 条，输出修正 {} 条", g.size(), o.size());
    }

    private static void read(JsonObject root, String key, Map<String, String> into) {
        if (!root.has(key) || !root.get(key).isJsonObject()) return;
        for (Map.Entry<String, JsonElement> e : root.getAsJsonObject(key).entrySet()) {
            if (e.getKey().startsWith("_") || !e.getValue().isJsonPrimitive()) continue;
            into.put(e.getKey(), e.getValue().getAsString());
        }
    }

    private static String replace(Pattern p, String s) {
        Matcher m = p.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String zh = output.get(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(zh != null ? zh : m.group()));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}

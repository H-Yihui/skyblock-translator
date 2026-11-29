package com.npctranslator.service.lexicon;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.npctranslator.config.ModPaths;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.lexicon.domain.EnchantEntry;
import com.npctranslator.text.ComponentFormatting;
import net.minecraft.network.chat.Component;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 附魔副标题提示：对于提示框中找到的每个附魔（英文或中文名称后接等级），
 * 在提示框下方显示一行灰色说明「中文名 English — 简短功能」。
 * 数据来源：内置 assets/.../npc_translator_enchants.json，可被 config/npcTranslator/enchants.json 覆盖。
 */
public final class EnchantHints {
    /** 仅包含附魔列表的行中允许残留的字符：等级、箭头、分隔符、项目符号。 */
    private static final Pattern LIST_LEFTOVER = Pattern.compile("^[\\s,，、;；/|›»•◆▸+\\-→>:：()（）0-9IVXLC]*$");
    private static final Pattern LIST_SPLIT = Pattern.compile("[,，、;；]");
    private static final Pattern BULLETS = Pattern.compile("^[\\s›»•◆▸>\\-→:：]+|[\\s.。]+$");

    private static volatile Map<String, EnchantEntry> byName = Map.of();
    private static volatile Pattern pattern;
    private static volatile Map<String, EnchantEntry> byEnglish = Map.of();
    private static volatile Pattern listPattern;
    private static volatile boolean loaded;
    /** 代表一组而非单个附魔的通用名称（如 "Ultimate enchant"）：后面不跟等级。 */
    private static volatile Map<String, EnchantEntry> generics = Map.of();

    private EnchantHints() {}

    /**
     * 处理仅包含附魔名称的行（可带等级、箭头、逗号），例如
     * "Sharpness VII, Critical VII" 或 Skyblocker 的 "› Smoldering, Tabasco, Vicious"：
     * 将每个附魔名称替换为其中文译名并保留颜色。若为其他类型的行则返回 null。
     */
    public static String translateList(String formatted) {
        load();
        if (listPattern == null || formatted == null || formatted.isEmpty()) return null;
        if (!isValidEnchantListLine(formatted)) return null;
        return replaceEnchantsInFormatted(formatted);
    }

    /** 按出现顺序返回提示框中提到的附魔（已去重）。 */
    public static List<EnchantEntry> find(List<Component> tooltip) {
        load();
        List<EnchantEntry> out = new ArrayList<>();
        if (pattern == null) return out;
        for (Component line : tooltip) {
            Matcher m = pattern.matcher(line.getString().replaceAll("§.", ""));
            while (m.find()) {
                EnchantEntry e = byName.get(m.group(1));
                if (e != null && !out.contains(e)) out.add(e);
            }
            if (!generics.isEmpty()) {
                String plain = BULLETS.matcher(line.getString().replaceAll("§.", "")).replaceAll("");
                for (String part : LIST_SPLIT.split(plain)) {
                    EnchantEntry g = generics.get(part.trim().toLowerCase());
                    if (g != null && !out.contains(g)) out.add(g);
                }
            }
        }
        return out;
    }

    /** 拼装灰底附魔副标题行（例如 "  锋利 Sharpness 简短功能"）。 */
    public static Component line(EnchantEntry e) {
        String color = e.ultimate() ? "§d" : "§9";
        String zh = e.zh() == null || e.zh().isEmpty() ? e.en() : e.zh();
        String text = " §8\u25b8 " + color + zh + " §8" + e.en()
                + (e.hint() == null || e.hint().isEmpty() ? "" : " §7" + e.hint());
        return ComponentFormatting.parseColorCodes(text);
    }

    private static boolean isValidEnchantListLine(String formatted) {
        String plain = formatted.replaceAll("§.", "");
        Matcher m = listPattern.matcher(plain);
        StringBuilder rest = new StringBuilder();
        int last = 0;
        int count = 0;
        boolean generic = false;
        while (m.find()) {
            rest.append(plain, last, m.start());
            last = m.end();
            count++;
            EnchantEntry e = byEnglish.get(m.group(1));
            if (e != null && e.generic()) generic = true;
        }
        rest.append(plain.substring(last));
        if (count == 0 || !LIST_LEFTOVER.matcher(rest).matches()) return false;
        // 单个裸词（如 "Power"、"Protection"）可能是菜单标签而非附魔：必须带有等级才算
        return count > 1 || generic || rest.toString().matches(".*[IVXLC].*");
    }

    private static String replaceEnchantsInFormatted(String formatted) {
        Matcher f = listPattern.matcher(formatted);
        StringBuilder out = new StringBuilder();
        while (f.find()) {
            EnchantEntry e = byEnglish.get(f.group(1));
            String zh = e == null || e.zh() == null || e.zh().isEmpty() ? f.group(1) : e.zh();
            f.appendReplacement(out, Matcher.quoteReplacement(zh));
        }
        f.appendTail(out);
        return out.toString();
    }

    /**
     * 加载内置与用户自定义附魔提示表并编译匹配正则（幂等）。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>读取内置与用户配置</b>：先读默认 JSON，再加载用户覆盖文件。</li>
     *   <li><b>构建名称与通用词索引</b>：填充英文索引、中英全名索引与通用词映射。</li>
     *   <li><b>编译匹配正则</b>：按长度降序构造候选词并编译附魔列表与等级匹配模式。</li>
     * </ol>
     */
    private static synchronized void load() {
        if (loaded) return;
        loaded = true;

        // 1. 读取内置与用户配置
        Map<String, EnchantEntry> entries = new LinkedHashMap<>();
        readDefaultEnchants(entries);
        boolean userLoaded = readUserEnchants(entries);

        // 2. 构建名称与通用词索引
        Map<String, EnchantEntry> names = new LinkedHashMap<>();
        Map<String, EnchantEntry> english = new LinkedHashMap<>();
        buildNameIndexes(entries, names, english);
        byEnglish = english;
        byName = names;
        generics = buildGenericsIndex(entries);

        // 3. 编译匹配正则
        String enAlt = buildAlternation(english.keySet());
        // 「前面不能是字母」——但颜色/格式码中的字母（如 §l）不计入
        listPattern = enAlt.isEmpty() ? null : Pattern.compile("(?<!(?<!§)[A-Za-z])(" + enAlt + ")(?![A-Za-z])");
        String alt = buildAlternation(names.keySet());
        // SkyBlock 物品描述中附魔名称后总是跟着等级（如 "Sharpness VII"、"锋利 VII"）
        pattern = alt.isEmpty() ? null : Pattern.compile("(?<![A-Za-z])(" + alt + ") ?([IVXL]{1,4})(?![A-Za-z])");
        ModLog.DATA.info("附魔提示表加载完成：共 {} 条（用户覆盖：{}）", entries.size(), userLoaded);
    }

    private static void readDefaultEnchants(Map<String, EnchantEntry> entries) {
        try (InputStream in = EnchantHints.class.getResourceAsStream(
                "/assets/hypixel-npc-and-items-translate/defaults/npc_translator_enchants.json")) {
            if (in != null) read(new InputStreamReader(in, StandardCharsets.UTF_8), entries);
        } catch (Exception e) {
            ModLog.DATA.warn("读取内置附魔提示失败：{}", e.getMessage());
        }
    }

    private static boolean readUserEnchants(Map<String, EnchantEntry> entries) {
        try {
            Path user = ModPaths.ENCHANTS;
            if (Files.exists(user)) {
                try (Reader r = Files.newBufferedReader(user, StandardCharsets.UTF_8)) {
                    read(r, entries);
                    return true;
                }
            }
        } catch (Throwable e) {
            ModLog.DATA.warn("读取用户附魔提示配置失败：{}", e.getMessage());
        }
        return false;
    }

    private static void buildNameIndexes(Map<String, EnchantEntry> entries,
                                         Map<String, EnchantEntry> names,
                                         Map<String, EnchantEntry> english) {
        for (EnchantEntry e : entries.values()) {
            names.put(e.en(), e);
            english.put(e.en(), e);
            for (String a : e.aliases()) {
                names.putIfAbsent(a, e);
                english.putIfAbsent(a, e);
            }
            if (e.zh() != null && !e.zh().isEmpty()) names.putIfAbsent(e.zh(), e);
        }
    }

    private static Map<String, EnchantEntry> buildGenericsIndex(Map<String, EnchantEntry> entries) {
        Map<String, EnchantEntry> gen = new LinkedHashMap<>();
        for (EnchantEntry e : entries.values()) {
            if (!e.generic()) continue;
            gen.put(e.en().toLowerCase(), e);
            for (String a : e.aliases()) gen.put(a.toLowerCase(), e);
            if (e.zh() != null && !e.zh().isEmpty()) gen.put(e.zh().toLowerCase(), e);
        }
        return gen;
    }

    private static String buildAlternation(Collection<String> keys) {
        List<String> sorted = new ArrayList<>(keys);
        sorted.sort((a, b) -> b.length() - a.length());
        StringBuilder alt = new StringBuilder();
        for (String k : sorted) {
            if (alt.length() > 0) alt.append('|');
            alt.append(Pattern.quote(k));
        }
        return alt.toString();
    }

    private static void read(Reader reader, Map<String, EnchantEntry> into) {
        JsonElement root = JsonParser.parseReader(reader);
        JsonArray arr = root.isJsonArray() ? root.getAsJsonArray() : root.getAsJsonObject().getAsJsonArray("enchants");
        if (arr == null) return;
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) continue;
            JsonObject o = el.getAsJsonObject();
            if (!o.has("en")) continue;
            String en = o.get("en").getAsString();
            String zh = o.has("zh") ? o.get("zh").getAsString() : "";
            String hint = o.has("hint") ? o.get("hint").getAsString() : "";
            boolean ult = o.has("ultimate") && o.get("ultimate").getAsBoolean();
            boolean generic = o.has("generic") && o.get("generic").getAsBoolean();
            List<String> aliases = new ArrayList<>();
            if (o.has("aliases") && o.get("aliases").isJsonArray()) {
                for (JsonElement a : o.getAsJsonArray("aliases")) aliases.add(a.getAsString());
            } else if (into.containsKey(en)) {
                aliases.addAll(into.get(en).aliases()); // 用户配置文件未指定别名时保留内置别名
            }
            into.put(en, new EnchantEntry(en, zh, hint, ult, aliases, generic));
        }
    }
}

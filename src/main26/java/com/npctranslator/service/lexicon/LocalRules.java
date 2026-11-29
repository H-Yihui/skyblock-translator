package com.npctranslator.service.lexicon;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.lexicon.domain.LocalRulesData;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * 随包本地静态规则与映射表（读取自 {@code defaults/local_rules.json}），
 * 集中承载图标折叠、中文断行标点、词缀映射、物品分类及默认系统 Prompt 等纯数据配置。
 */
public final class LocalRules {
    private static final String RESOURCE = "/assets/hypixel-npc-and-items-translate/defaults/local_rules.json";
    private static final String FALLBACK_PROMPT =
            "The text comes from Hypixel SkyBlock, a Minecraft MMORPG server. "
            + "Translate naturally for players. Keep SkyBlock proper nouns consistent: item names, reforges, enchantments, "
            + "pets, mobs, bosses, slayers, dungeons floors, NPC names, locations, collections and skill names. "
            + "If you are not sure about the standard translation of such a proper noun, keep the original English name. "
            + "Keep stat names short (e.g. Strength, Crit Damage, Mana) in their common community translation.";

    /** 解析后的完整本地规则快照对象。 */
    public static final LocalRulesData DATA = loadRules();
    /** 默认系统提示词模板。 */
    public static final String DEFAULT_CUSTOM_PROMPT = DATA.defaultCustomPrompt();
    /** Hypixel 资源包私用区属性图标 -> 语料通用符号映射。 */
    public static final Map<Character, Character> GLYPHS = DATA.glyphs();
    /** 中文断行禁止出现在行首的标点集合。 */
    public static final String CLOSING = DATA.closing();
    /** 中文断行禁止出现在行尾的标点集合。 */
    public static final String OPENING = DATA.opening();
    /** 优先在其后断行的中文标点集合。 */
    public static final String CJK_BREAK_AFTER = DATA.cjkBreakAfter();
    /** 适合在其后软断行的中文虚词集合。 */
    public static final String SOFT_AFTER = DATA.softAfter();
    /** 适合在其前软断行的中文虚词集合。 */
    public static final String SOFT_BEFORE = DATA.softBefore();
    /** 短语库占位符后置词缀映射。 */
    public static final Map<String, String> PHRASE_SUFFIXES = DATA.phraseSuffixes();
    /** 短语库占位符前置词缀映射。 */
    public static final Map<String, String> PHRASE_PREFIXES = DATA.phrasePrefixes();
    /** 物品或收集分类括号标签映射。 */
    public static final Map<String, String> ITEM_CATEGORIES = DATA.itemCategories();
    /** Bazaar 历史记录时间单位映射。 */
    public static final Map<String, String> BAZAAR_UNITS = DATA.bazaarUnits();
    /** Bazaar 历史记录交易动作映射。 */
    public static final Map<String, String> BAZAAR_ACTIONS = DATA.bazaarActions();

    private LocalRules() {}

    private static LocalRulesData loadRules() {
        String prompt = FALLBACK_PROMPT;
        Map<Character, Character> glyphs = Collections.emptyMap();
        String closing = "，。！？；、：）」』】》〉…%,.!?;:)]}";
        String opening = "（「『【《〈([{";
        String cjkBreakAfter = "，。！？；、：）」』】》…";
        String softAfter = "的和与或及并而但在把被将对给从向以于时后中上内了着过个次即可就也都";
        String softBefore = "的和与或及并而但在把被将对给从向以于即可就也都";
        Map<String, String> phraseSuffixes = Collections.emptyMap();
        Map<String, String> phrasePrefixes = Collections.emptyMap();
        Map<String, String> itemCategories = Collections.emptyMap();
        Map<String, String> bazaarUnits = Collections.emptyMap();
        Map<String, String> bazaarActions = Collections.emptyMap();

        try (InputStream in = LocalRules.class.getResourceAsStream(RESOURCE)) {
            if (in != null) {
                JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                        .getAsJsonObject();
                String loadedPrompt = readString(root, "defaultCustomPrompt", null);
                if (loadedPrompt != null && !loadedPrompt.isBlank()) {
                    prompt = loadedPrompt;
                }
                glyphs = readCharMap(root.getAsJsonObject("glyphs"));

                JsonObject wrapping = root.getAsJsonObject("wrapping");
                if (wrapping != null) {
                    closing = readString(wrapping, "closing", closing);
                    opening = readString(wrapping, "opening", opening);
                    cjkBreakAfter = readString(wrapping, "cjkBreakAfter", cjkBreakAfter);
                    softAfter = readString(wrapping, "softAfter", softAfter);
                    softBefore = readString(wrapping, "softBefore", softBefore);
                }

                JsonObject phraseBook = root.getAsJsonObject("phraseBook");
                if (phraseBook != null) {
                    phraseSuffixes = readStringMap(phraseBook.getAsJsonObject("suffixes"));
                    phrasePrefixes = readStringMap(phraseBook.getAsJsonObject("prefixes"));
                }

                itemCategories = readStringMap(root.getAsJsonObject("itemCategories"));

                JsonObject bazaar = root.getAsJsonObject("bazaarHistory");
                if (bazaar != null) {
                    bazaarUnits = readStringMap(bazaar.getAsJsonObject("units"));
                    bazaarActions = readStringMap(bazaar.getAsJsonObject("actions"));
                }
                ModLog.DATA.info("本地规则加载完成：图标映射 {} 条，词缀 {}/{} 条，物品分类 {} 条",
                        glyphs.size(), phrasePrefixes.size(), phraseSuffixes.size(), itemCategories.size());
            } else {
                ModLog.DATA.warn("未找到内置本地规则文件 {}，将使用默认兜底规则", RESOURCE);
            }
        } catch (Exception e) {
            ModLog.DATA.warn("读取内置本地规则配置失败：{}", e.getMessage());
        }

        return new LocalRulesData(
                prompt, glyphs, closing, opening, cjkBreakAfter, softAfter, softBefore,
                phraseSuffixes, phrasePrefixes, itemCategories, bazaarUnits, bazaarActions);
    }

    private static String readString(JsonObject obj, String key, String fallback) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return fallback;
        return obj.get(key).getAsString();
    }

    private static Map<String, String> readStringMap(JsonObject obj) {
        if (obj == null) return Collections.emptyMap();
        Map<String, String> out = new HashMap<>(obj.size());
        for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
            if (!entry.getValue().isJsonNull()) {
                out.put(entry.getKey(), entry.getValue().getAsString());
            }
        }
        return Collections.unmodifiableMap(out);
    }

    private static Map<Character, Character> readCharMap(JsonObject obj) {
        if (obj == null) return Collections.emptyMap();
        Map<Character, Character> out = new HashMap<>(obj.size());
        for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
            String key = entry.getKey();
            if (key.isEmpty() || entry.getValue().isJsonNull()) continue;
            String val = entry.getValue().getAsString();
            if (!val.isEmpty()) {
                out.put(key.charAt(0), val.charAt(0));
            }
        }
        return Collections.unmodifiableMap(out);
    }
}

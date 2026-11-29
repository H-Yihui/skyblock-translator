package com.npctranslator.service.item;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.npctranslator.config.ModPaths;
import com.npctranslator.service.lexicon.PhraseMatcher;
import com.npctranslator.service.lexicon.ShardPhraseMatcher;
import com.npctranslator.log.ModLog;
import com.npctranslator.text.TranslationUtil;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 属性碎片（Shard）专译服务：基于校对表翻译精确已知碎片标题与效果行，并将缺失风味文本写入 {@code shards_missing.jsonl}。
 */
public final class ShardTranslationService {
    private static final Set<String> NAMES = new HashSet<>();
    private static final ShardPhraseMatcher MATCHER;
    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();

    static {
        List<String[]> entries = new ArrayList<>();
        try (InputStream in = ShardTranslationService.class.getResourceAsStream(
                "/assets/hypixel-npc-and-items-translate/defaults/table_shards.json")) {
            if (in != null) {
                JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                        .getAsJsonObject();
                for (var e : root.getAsJsonObject("names").entrySet()) {
                    NAMES.add(PhraseMatcher.normalize(e.getKey()));
                    entries.add(new String[] { e.getKey(), e.getValue().getAsString() });
                }
                for (JsonElement e : root.getAsJsonArray("entries")) {
                    JsonObject r = e.getAsJsonObject();
                    entries.add(new String[] { r.get("en").getAsString(), r.get("zh").getAsString() });
                }
            }
        } catch (Exception e) {
            ModLog.DATA.warn("读取碎片翻译表失败：{}", e.getMessage());
        }
        MATCHER = new ShardPhraseMatcher(entries, true);
        ModLog.DATA.info("属性碎片翻译表加载完成：碎片 {} 种，规则 {} 条", NAMES.size(), entries.size());
    }

    private ShardTranslationService() {}

    /** 在物品缓存中保留碎片的数字等级；普通物品则折叠数字构建模板键。 */
    public static TranslationUtil.Template cacheTemplate(String visibleText) {
        int end = visibleText.indexOf('\n');
        String name = end < 0 ? visibleText : visibleText.substring(0, end);
        return isShardName(name) ? TranslationUtil.Template.raw(visibleText) : TranslationUtil.normalize(visibleText);
    }

    /** 翻译属性碎片提示行，并把未知风味描述追加写入 {@code shards_missing.jsonl}。 */
    public static String[] translateLines(List<String> lines) {
        if (!isShard(lines)) return new String[lines.size()];
        // 较长的碎片效果属于同一段落，仍以空行和字段标签作为分隔
        String[] out = MATCHER.translateLines(lines, 24);
        for (int i = 1; i < lines.size(); i++) {
            if (!lines.get(i).contains("§o")) continue;
            int end = i + 1;
            while (end < lines.size() && !PhraseMatcher.normalize(lines.get(end)).isEmpty()
                    && lines.get(end).contains("§o")) {
                end++;
            }
            boolean missing = false;
            for (int k = i; k < end; k++) {
                if (out[k] == null) missing = true;
            }
            if (!missing) {
                i = end - 1;
                continue;
            }
            String paragraph = String.join(" ", lines.subList(i, end));
            String original = paragraph.replaceAll("§.", "").replaceAll("\\s+", " ").trim();
            String title = lines.get(0).replaceAll("§.", "");
            if (original.matches(".*[A-Za-z]{3,}.*") && REPORTED.add(title + "\n" + original)) {
                try {
                    JsonObject record = new JsonObject();
                    record.addProperty("shard", title);
                    record.addProperty("original", original);
                    ModPaths.ensureDir();
                    Path file = ModPaths.SHARDS_MISSING;
                    synchronized (REPORTED) {
                        Files.writeString(file, record + "\n", StandardCharsets.UTF_8,
                                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                    }
                } catch (IOException ignored) {
                }
            }
            i = end - 1;
        }
        return out;
    }

    public static boolean isShard(List<String> lines) {
        return !lines.isEmpty() && isShardName(lines.get(0));
    }

    public static boolean isShardName(String name) {
        return NAMES.contains(PhraseMatcher.normalize(name));
    }
}

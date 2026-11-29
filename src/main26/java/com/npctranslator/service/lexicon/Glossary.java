package com.npctranslator.service.lexicon;

import com.npctranslator.text.TranslationUtil;
import com.npctranslator.config.TranslationPolicy;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.npctranslator.config.ModPaths;
import com.npctranslator.log.ModLog;

import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.io.InputStream;

/**
 * config/npcTranslator/glossary.json  —  { "English term": "固定译名", ... }
 * 以下划线 "_" 开头的键为注释。文件修改后会自动重新读取，
 * 因此无需重启游戏即可生效。
 */
public final class Glossary {
    private static final File FILE = ModPaths.GLOSSARY.toFile();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private static volatile Map<String, String> terms = Collections.emptyMap();
    private static volatile TranslationUtil.GlossaryIndex index = new TranslationUtil.GlossaryIndex(Collections.emptyMap());
    private static volatile long loadedModified = -1L;

    private static Map<String, String> builtIn;

    private Glossary() {}

    public static synchronized void ensureFile() {
        if (FILE.exists()) return;
        Map<String, String> sample = new LinkedHashMap<>();
        sample.put("_说明", "模组已内置一万多条术语。这里写你自己想改或想加的：左边英文原文，右边固定译名，想保留英文就左右写一样。这里的条目优先于内置的。保存后游戏内自动生效。以下划线开头的键是注释。");
        sample.put("_示例", "\"Hyperion\": \"Hyperion\"");
        ModPaths.ensureDir();
        try (Writer w = new OutputStreamWriter(Files.newOutputStream(FILE.toPath()), StandardCharsets.UTF_8)) {
            GSON.toJson(sample, w);
            ModLog.DATA.info("已创建默认用户术语表文件 {}", ModPaths.displayPath(ModPaths.GLOSSARY));
        } catch (Exception e) {
            ModLog.DATA.warn("创建默认术语表文件失败", e);
        }
    }

    /** 清空内置数据缓存，以便按当前翻译来源重新构建。 */
    public static synchronized void invalidate() {
        builtIn = null;
        loadedModified = Long.MIN_VALUE;
    }

    /** 用于快速匹配的预构建索引（文件变更时自动重建）。 */
    public static TranslationUtil.GlossaryIndex index() {
        get();
        return index;
    }

    public static int size() {
        return get().size();
    }

    /** 当前术语表；若磁盘文件有修改则重新加载。 */
    public static Map<String, String> get() {
        long mod = FILE.exists() ? FILE.lastModified() : 0L;
        if (mod != loadedModified) {
            reload(mod);
        }
        return terms;
    }

    private static synchronized void reload(long mod) {
        if (mod == loadedModified) return;
        Map<String, String> loaded = new LinkedHashMap<>(builtIn());
        if (FILE.exists()) {
            try (Reader r = new InputStreamReader(Files.newInputStream(FILE.toPath()), StandardCharsets.UTF_8)) {
                Type type = new TypeToken<LinkedHashMap<String, String>>() {}.getType();
                Map<String, String> m = GSON.fromJson(r, type);
                if (m != null) {
                    for (Map.Entry<String, String> e : m.entrySet()) {
                        if (e.getKey() == null || e.getValue() == null) continue;
                        if (e.getKey().startsWith("_")) continue;
                        loaded.put(e.getKey(), e.getValue());
                    }
                }
            } catch (Exception e) {
                ModLog.DATA.warn("读取用户术语表失败：{}", e.getMessage());
            }
        }
        terms = Collections.unmodifiableMap(loaded);
        index = new TranslationUtil.GlossaryIndex(loaded);
        loadedModified = mod;
        ModLog.DATA.info("术语表加载完成：共 {} 条（包含社区语料：{}）",
                loaded.size(), TranslationPolicy.corpusAllowed());
    }

    /** Jar 包内置的术语表（defaults/npc_translator_glossary.json）；配置文件可覆盖其中的条目。 */
    private static synchronized Map<String, String> builtIn() {
        if (builtIn != null) return builtIn;
        Map<String, String> m = new LinkedHashMap<>();
        if (TranslationPolicy.corpusAllowed()) try (InputStream in = Glossary.class.getResourceAsStream("/assets/hypixel-npc-and-items-translate/defaults/npc_translator_glossary.json")) {
            if (in != null) {
                Type type = new TypeToken<LinkedHashMap<String, String>>() {}.getType();
                Map<String, String> raw = GSON.fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), type);
                if (raw != null) {
                    for (Map.Entry<String, String> e : raw.entrySet()) {
                        if (e.getKey() == null || e.getValue() == null || e.getKey().startsWith("_")) continue;
                        m.put(e.getKey(), e.getValue());
                    }
                }
            }
        } catch (Exception e) {
            ModLog.DATA.warn("读取内置术语表失败：{}", e.getMessage());
        }
        if (TranslationPolicy.corpusAllowed()) m.putAll(TermFixes.glossary()); // 修正（如宝石名）覆盖社区语料
        m.putAll(TableNames.all()); // 校对表优先
        builtIn = Collections.unmodifiableMap(m);
        return builtIn;
    }
}

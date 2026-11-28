package com.npctranslator.config;

import com.npctranslator.log.ModLog;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 模组本地配置与数据文件路径统一管理。
 * 所有运行时读写文件均收敛在 {@code config/npcTranslator/} 目录下，并在初始化时自动迁移旧版散落在 {@code config/} 根目录的文件。
 */
public final class ModPaths {
    /** 模组配置子目录名称。 */
    public static final String DIR_NAME = "npcTranslator";
    private static final Path ROOT_CONFIG_DIR = FabricLoader.getInstance().getConfigDir();
    /** 模组专属配置根目录（{@code config/npcTranslator}）。 */
    public static final Path CONFIG_DIR = ROOT_CONFIG_DIR.resolve(DIR_NAME);

    /** 主配置文件（包含 API Key 等模组设置）。 */
    public static final Path CONFIG = CONFIG_DIR.resolve("config.json");
    /** AI 翻译缓存词典文件。 */
    public static final Path DICTIONARY = CONFIG_DIR.resolve("dict.json");
    /** 用户自定义术语表文件。 */
    public static final Path GLOSSARY = CONFIG_DIR.resolve("glossary.json");
    /** 用户自定义固定句式短语库文件。 */
    public static final Path PHRASEBOOK = CONFIG_DIR.resolve("phrasebook.json");
    /** 用户自定义附魔译名与说明文件。 */
    public static final Path ENCHANTS = CONFIG_DIR.resolve("enchants.json");
    /** 游戏英文原文采集文件。 */
    public static final Path COLLECTED_TEXT = CONFIG_DIR.resolve("text.tsv");
    /** 提示框完整样本回放文件。 */
    public static final Path TOOLTIP_SAMPLES = CONFIG_DIR.resolve("tooltips.jsonl");
    /** 翻译覆盖率缺失统计文件。 */
    public static final Path MISSING_COVERAGE = CONFIG_DIR.resolve("missing.tsv");
    /** 提示框问题反馈报告文件。 */
    public static final Path REPORTS = CONFIG_DIR.resolve("reports.txt");
    /** 未知碎片风味文本采集文件。 */
    public static final Path SHARDS_MISSING = CONFIG_DIR.resolve("shards_missing.jsonl");
    /** 更早期版本遗留的菜单采集文件，仅用于向 {@link #COLLECTED_TEXT} 转换导入。 */
    public static final Path LEGACY_MENU_TEXT = ROOT_CONFIG_DIR.resolve("npc_translator_menu_text.tsv");

    private static final Map<String, Path> LEGACY_MIGRATIONS = new LinkedHashMap<>();
    private static volatile boolean migrated = false;

    static {
        LEGACY_MIGRATIONS.put("npc_translator.json", CONFIG);
        LEGACY_MIGRATIONS.put("npc_translator_dict.json", DICTIONARY);
        LEGACY_MIGRATIONS.put("npc_translator_glossary.json", GLOSSARY);
        LEGACY_MIGRATIONS.put("npc_translator_phrasebook.json", PHRASEBOOK);
        LEGACY_MIGRATIONS.put("npc_translator_enchants.json", ENCHANTS);
        LEGACY_MIGRATIONS.put("npc_translator_text.tsv", COLLECTED_TEXT);
        LEGACY_MIGRATIONS.put("npc_translator_tooltips.jsonl", TOOLTIP_SAMPLES);
        LEGACY_MIGRATIONS.put("npc_translator_missing.tsv", MISSING_COVERAGE);
        LEGACY_MIGRATIONS.put("npc_translator_reports.txt", REPORTS);
        LEGACY_MIGRATIONS.put("npc_translator_shards_missing.jsonl", SHARDS_MISSING);
        migrateLegacyFiles();
    }

    private ModPaths() {}

    /** 确保配置子目录存在，并将旧版散落在 {@code config/} 根目录的文件自动迁移至新路径（幂等）。 */
    public static synchronized void migrateLegacyFiles() {
        if (migrated) return;
        migrated = true;
        ensureDir();
        for (Map.Entry<String, Path> entry : LEGACY_MIGRATIONS.entrySet()) {
            String oldName = entry.getKey();
            Path oldPath = ROOT_CONFIG_DIR.resolve(oldName);
            Path newPath = entry.getValue();
            try {
                if (Files.exists(oldPath) && !Files.exists(newPath)) {
                    Files.move(oldPath, newPath);
                    ModLog.CONFIG.info("已自动迁移旧配置文件：config/{} -> {}", oldName, displayPath(newPath));
                }
            } catch (Exception e) {
                ModLog.CONFIG.warn("迁移旧配置文件失败：config/" + oldName + " -> " + displayPath(newPath), e);
            }
        }
    }

    /** 确保模组配置子目录 {@code config/npcTranslator} 存在。 */
    public static void ensureDir() {
        try {
            Files.createDirectories(CONFIG_DIR);
        } catch (Exception e) {
            ModLog.CONFIG.warn("创建配置目录失败：" + CONFIG_DIR, e);
        }
    }

    /** 返回面向用户展示的相对配置路径（如 {@code config/npcTranslator/text.tsv}）。 */
    public static String displayPath(Path path) {
        return "config/" + DIR_NAME + "/" + path.getFileName();
    }
}

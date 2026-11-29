package com.npctranslator.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.npctranslator.service.lexicon.LocalRules;
import com.npctranslator.config.section.ApiConfig;
import com.npctranslator.config.section.ChatBubbleConfig;
import com.npctranslator.config.section.ChatConfig;
import com.npctranslator.config.section.GeneralConfig;
import com.npctranslator.config.section.HudConfig;
import com.npctranslator.config.section.ItemConfig;
import com.npctranslator.config.section.TtsConfig;
import com.npctranslator.log.ModLog;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 模组运行配置根对象：按功能划分为 7 个独立分区，支持从旧版扁平 JSON 自动升级迁移。
 */
public class ModConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    /** 默认系统提示词（外置自 {@code defaults/local_rules.json}）。 */
    public static final String DEFAULT_CUSTOM_PROMPT = LocalRules.DEFAULT_CUSTOM_PROMPT;
    /** 全局生效的配置实例。 */
    public static ModConfig INSTANCE = new ModConfig();

    public GeneralConfig general = new GeneralConfig();
    public ApiConfig api = new ApiConfig();
    public ChatConfig chat = new ChatConfig();
    public ItemConfig item = new ItemConfig();
    public HudConfig hud = new HudConfig();
    public TtsConfig tts = new TtsConfig();
    public ChatBubbleConfig chatBubble = new ChatBubbleConfig();

    /** 从默认配置路径加载并校验；若发现旧版扁平配置格式则自动升级并回写磁盘。 */
    public static void load() {
        if (!Files.exists(ModPaths.CONFIG)) {
            ModLog.CONFIG.info("未找到配置文件 {}，使用默认配置", ModPaths.displayPath(ModPaths.CONFIG));
            return;
        }
        try (Reader reader = Files.newBufferedReader(ModPaths.CONFIG, StandardCharsets.UTF_8)) {
            ParseResult result = parse(reader);
            INSTANCE = result.config();
            if (result.migrated()) {
                ModLog.CONFIG.info("检测到旧版扁平配置格式，已自动升级为分组结构并回写 {}",
                        ModPaths.displayPath(ModPaths.CONFIG));
                save();
            }
            ModLog.CONFIG.info("加载配置文件 {} 成功", ModPaths.displayPath(ModPaths.CONFIG));
        } catch (Exception e) {
            ModLog.CONFIG.error("加载配置文件失败，将使用默认配置", e);
            INSTANCE = new ModConfig();
        }
    }

    /** 校验并保存当前配置到 {@link ModPaths#CONFIG}。 */
    public static void save() {
        if (INSTANCE != null) {
            INSTANCE.validate();
        }
        ModPaths.ensureDir();
        try (Writer writer = Files.newBufferedWriter(ModPaths.CONFIG, StandardCharsets.UTF_8)) {
            GSON.toJson(INSTANCE, writer);
            ModLog.CONFIG.info("保存配置文件 {} 成功", ModPaths.displayPath(ModPaths.CONFIG));
        } catch (Exception e) {
            ModLog.CONFIG.error("保存配置文件失败", e);
        }
    }

    /** 从任意字符流解析配置（兼容新版分组格式与旧版扁平格式），不触发磁盘与 FabricLoader 依赖。 */
    public static ParseResult parse(Reader reader) {
        JsonElement element = JsonParser.parseReader(reader);
        if (element == null || !element.isJsonObject()) {
            ModConfig fallback = new ModConfig();
            fallback.validate();
            return new ParseResult(fallback, false);
        }
        JsonObject root = element.getAsJsonObject();
        if (LegacyConfigMigrator.isLegacyFlatJson(root)) {
            return new ParseResult(LegacyConfigMigrator.fromFlatJson(root), true);
        }
        ModConfig parsed = GSON.fromJson(root, ModConfig.class);
        if (parsed == null) {
            parsed = new ModConfig();
        }
        parsed.validate();
        return new ParseResult(parsed, false);
    }

    /** 兜底所有分区的非空实例，并逐一校验各分区字段约束。 */
    public void validate() {
        if (general == null) general = new GeneralConfig();
        if (api == null) api = new ApiConfig();
        if (chat == null) chat = new ChatConfig();
        if (item == null) item = new ItemConfig();
        if (hud == null) hud = new HudConfig();
        if (tts == null) tts = new TtsConfig();
        if (chatBubble == null) chatBubble = new ChatBubbleConfig();

        general.validate();
        api.validate();
        chat.validate();
        item.validate();
        hud.validate();
        tts.validate();
        chatBubble.validate();
    }

    /** 配置解析结果：包含校验后的配置实例以及是否经过旧扁平格式迁移的标记。 */
    public record ParseResult(ModConfig config, boolean migrated) {}
}

package com.npctranslator;

import com.npctranslator.config.ModPaths;
import com.npctranslator.log.ModLog;
import com.npctranslator.text.ComponentFormatting;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * “此翻译有误”报告工具：将最近一次悬停物品的原始提示框与实际显示提示框写入
 * config/npcTranslator/reports.txt，以便结合完整上下文排查断行与颜色异常。
 */
public final class TranslationReport {

    public static final File FILE = ModPaths.REPORTS.toFile();

    private static volatile List<Component> hoverOriginal;
    private static volatile long hoverAt;
    private static volatile List<Component> lastOriginal;
    private static volatile List<Component> lastShown;
    private static volatile String lastMenu;

    private TranslationReport() {}

    /** 游戏构建的原始物品提示框（翻译前）。 */
    public static void original(List<Component> tooltip) {
        if (tooltip == null || tooltip.isEmpty()) return;
        hoverOriginal = new ArrayList<>(tooltip);
        hoverAt = System.currentTimeMillis();
    }

    /** 即将绘制到屏幕上的提示框。 */
    public static void shown(List<Component> tooltip) {
        List<Component> orig = hoverOriginal;
        if (tooltip == null || tooltip.isEmpty() || orig == null || System.currentTimeMillis() - hoverAt > 300) return;
        lastOriginal = orig;
        lastShown = new ArrayList<>(tooltip);
        lastMenu = NPCTranslatorClient.currentMenu();
    }

    /** 将要被反馈的物品名称；若尚未悬停过任何物品则返回 null。 */
    public static String pendingName() {
        List<Component> o = lastOriginal;
        return o == null ? null : o.get(0).getString();
    }

    /** 将最近一次悬停的物品追加写入报告文件；返回物品名称，无记录时返回 null。 */
    public static synchronized String write(String note) {
        List<Component> orig = lastOriginal, shown = lastShown;
        if (orig == null || shown == null) return null;
        StringBuilder sb = new StringBuilder();
        sb.append("==== ").append(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        sb.append(" | 菜单：").append(lastMenu != null ? TextCollector.anonymize(lastMenu) : "（背包）");
        sb.append(" | 版本：").append(FabricLoader.getInstance().getModContainer("hypixel-npc-and-items-translate")
                .map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("?")).append('\n');
        if (note != null && !note.isBlank()) sb.append("备注：").append(note.trim()).append('\n');
        sb.append("[原文]\n");
        for (Component c : orig) sb.append("  ").append(line(c)).append('\n');
        sb.append("[显示]\n");
        for (Component c : shown) sb.append("  ").append(line(c)).append('\n');
        sb.append('\n');
        ModPaths.ensureDir();
        try (Writer w = new OutputStreamWriter(new FileOutputStream(FILE, true), StandardCharsets.UTF_8)) {
            w.write(sb.toString());
        } catch (Exception e) {
            ModLog.COLLECTOR.warn("写入提示框问题报告失败：{}", e.getMessage());
            return null;
        }
        return orig.get(0).getString();
    }

    /** 序列化为带格式文本并将 § 替换为 &x，方便在文本文件中阅读颜色代码。 */
    private static String line(Component c) {
        String f;
        try {
            f = ComponentFormatting.toFormattedString(c);
        } catch (Throwable t) {
            f = c.getString();
        }
        return TextCollector.anonymize(f.replace('§', '&'));
    }
}

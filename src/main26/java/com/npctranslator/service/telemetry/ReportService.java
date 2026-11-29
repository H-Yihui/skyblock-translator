package com.npctranslator.service.telemetry;

import com.npctranslator.config.ModPaths;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.telemetry.domain.TooltipSnapshot;
import com.npctranslator.text.ComponentFormatting;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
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
 * 翻译问题反馈报告服务：配对最近一次悬停物品的原始提示框与实际显示提示框，
 * 写入 {@code config/npcTranslator/reports.txt} 并在游戏内提示玩家文件路径。
 */
public final class ReportService {
    public static final File FILE = ModPaths.REPORTS.toFile();

    private static volatile List<Component> hoverOriginal;
    private static volatile long hoverAt;
    private static volatile TooltipSnapshot lastSnapshot;

    private ReportService() {}

    /** 记录游戏构建的原始物品提示框（翻译前）。 */
    public static void recordOriginal(List<Component> tooltip) {
        if (tooltip == null || tooltip.isEmpty()) return;
        hoverOriginal = new ArrayList<>(tooltip);
        hoverAt = System.currentTimeMillis();
    }

    /** 记录即将绘制到屏幕上的提示框并与 300ms 内的原文快照配对。 */
    public static void recordShown(List<Component> tooltip, String menuName) {
        List<Component> orig = hoverOriginal;
        if (tooltip == null || tooltip.isEmpty() || orig == null || System.currentTimeMillis() - hoverAt > 300) {
            return;
        }
        lastSnapshot = new TooltipSnapshot(orig, new ArrayList<>(tooltip), menuName);
    }

    /** 写入报告并通过聊天栏反馈操作结果。 */
    public static void writeAndNotify(Minecraft client, String note) {
        if (client == null || client.player == null) return;
        String name = write(note);
        if (name == null) {
            client.player.sendSystemMessage(
                    Component.literal("[翻译反馈] 还没有可记录的物品：先把鼠标停在有问题的物品上，再按 F8 或输入 /translate report")
                            .withStyle(ChatFormatting.RED));
        } else {
            client.player.sendSystemMessage(
                    Component.literal("[翻译反馈] 已记录「" + name + "」的原文与显示内容 → "
                            + ModPaths.displayPath(ModPaths.REPORTS))
                            .withStyle(ChatFormatting.GREEN));
        }
    }

    /** 将最近一次悬停的物品追加写入报告文件；返回物品名称，无记录时返回 null。 */
    public static synchronized String write(String note) {
        TooltipSnapshot snap = lastSnapshot;
        if (snap == null || snap.original() == null || snap.shown() == null) return null;
        StringBuilder sb = new StringBuilder();
        sb.append("==== ").append(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        sb.append(" | 菜单：").append(snap.menu() != null ? CollectorService.anonymize(snap.menu()) : "（背包）");
        sb.append(" | 版本：").append(FabricLoader.getInstance().getModContainer("hypixel-npc-and-items-translate")
                .map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("?")).append('\n');
        if (note != null && !note.isBlank()) sb.append("备注：").append(note.trim()).append('\n');
        sb.append("[原文]\n");
        for (Component c : snap.original()) sb.append("  ").append(serializeLine(c)).append('\n');
        sb.append("[显示]\n");
        for (Component c : snap.shown()) sb.append("  ").append(serializeLine(c)).append('\n');
        sb.append('\n');
        ModPaths.ensureDir();
        try (Writer w = new OutputStreamWriter(new FileOutputStream(FILE, true), StandardCharsets.UTF_8)) {
            w.write(sb.toString());
        } catch (Exception e) {
            ModLog.COLLECTOR.warn("写入提示框问题报告失败：{}", e.getMessage());
            return null;
        }
        String itemName = snap.original().get(0).getString();
        ModLog.COLLECTOR.info("已写入翻译问题反馈报告（物品：{}）-> {}", itemName, ModPaths.displayPath(ModPaths.REPORTS));
        return itemName;
    }

    private static String serializeLine(Component c) {
        String f;
        try {
            f = ComponentFormatting.toFormattedString(c);
        } catch (Throwable t) {
            f = c.getString();
        }
        return CollectorService.anonymize(f.replace('§', '&'));
    }
}

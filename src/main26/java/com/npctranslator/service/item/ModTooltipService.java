package com.npctranslator.service.item;

import com.npctranslator.config.ModConfig;
import com.npctranslator.config.TranslationPolicy;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.item.domain.ShortcutLabels;
import com.npctranslator.service.item.domain.TooltipAction;
import com.npctranslator.service.lexicon.OrderBookText;
import com.npctranslator.service.surface.HudSurfaceService;
import com.npctranslator.service.telemetry.CollectorService;
import com.npctranslator.service.telemetry.ReportService;
import com.npctranslator.text.ComponentFormatting;
import com.npctranslator.text.TranslationUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 第三方模组附加提示行与通用非物品 Tooltip 的渲染二阶段补译服务。
 */
public final class ModTooltipService {
    private ModTooltipService() {}

    /** 既非物品名也非物品 Lore 的行由其他模组添加：尝试在物品钩子阶段预先翻译。 */
    public static void translateForeignLines(ItemStack stack, List<Component> tooltip) {
        Set<String> own = new HashSet<>();
        try {
            own.add(stack.getHoverName().getString());
            ItemLore lore = stack.get(DataComponents.LORE);
            if (lore != null) {
                for (Component l : lore.lines()) own.add(l.getString());
            }
        } catch (Exception ignored) {
        }
        if (own.size() <= 1) return;
        for (int i = 0; i < tooltip.size(); i++) {
            Component line = tooltip.get(i);
            String plain = line.getString();
            boolean grid = HudSurfaceService.isGrid(line);
            if (!grid && (plain.isBlank() || own.contains(plain))) continue;
            if (ModLog.isDebugMode()) {
                ModLog.DEBUG.info("item hook, mod line: {}", ComponentFormatting.toFormattedString(line));
            }
            Component t = HudSurfaceService.modText(line);
            if (t != null) {
                tooltip.set(i, t);
                ItemTooltipStateStore.markModTranslated(t);
            }
        }
    }

    /**
     * 对即将绘制到屏幕上的每个提示框调用：补充翻译晚于物品钩子注入的行或非物品 UI 提示框，
     * 并通知 {@link ReportService} 记录最终显示快照。
     */
    public static List<Component> processRenderedTooltip(List<Component> components, TooltipAction action,
                                                       long animationTick, ShortcutLabels shortcuts) {
        List<Component> out = processRenderedTooltip0(components, action, animationTick, shortcuts);
        ReportService.recordShown(out, ItemTooltipKeys.currentMenu());
        return out;
    }

    /**
     * 执行渲染期提示框二阶段处理：采集原文、按开关补译第三方模组行，并对未处理提示框尝试通用翻译。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>旁路采集与前置校验</b>：记录渲染态提示行，校验总开关及列表非空。</li>
     *   <li><b>第三方模组行补译</b>：开启时输出调试标记并逐行补译非物品原生/非已译行。</li>
     *   <li><b>通用提示框回退与标记继承</b>：对未经过物品钩子的通用提示框进入公共状态机，并在列表拷贝后继承已处理标记。</li>
     * </ol>
     */
    private static List<Component> processRenderedTooltip0(List<Component> components, TooltipAction action,
                                                         long animationTick, ShortcutLabels shortcuts) {
        // 1. 旁路采集与前置校验：采集渲染态第三方行并校验总开关
        collectRenderedTooltip(components);
        ModConfig cfg = ModConfig.INSTANCE;
        if (cfg == null || !cfg.general.enabled || components == null || components.isEmpty()) return components;

        // 2. 第三方模组行补译：补译晚于物品钩子注入的模组附加提示行
        boolean processed = ItemTooltipStateStore.isProcessedTooltip(components);
        List<Component> out = cfg.item.translateModTooltips ? translateModTooltipLines(components) : components;

        // 3. 通用提示框回退与标记继承：非物品提示框进入通用翻译并保持 processed 标记
        if (!processed && TranslationPolicy.isEnabled()) {
            try {
                if (out == components) out = new ArrayList<>(components);
                handleGeneralTooltip(out, action, animationTick, shortcuts);
            } catch (Exception ignored) {
            }
        }
        if (out != components && processed) {
            ItemTooltipStateStore.markProcessedTooltip(out);
        }
        return out;
    }

    private static List<Component> translateModTooltipLines(List<Component> components) {
        Set<String> known = ItemTooltipStateStore.recentItemLines();
        logRenderedTooltipDebug(components, known);
        List<Component> out = components;
        for (int i = 0; i < out.size(); i++) {
            Component line = out.get(i);
            if (ItemTooltipStateStore.isModTranslated(line)) continue;
            if (!HudSurfaceService.isGrid(line) && known.contains(line.getString())) continue;
            Component t = HudSurfaceService.modText(line);
            if (t == null) continue;
            if (out == components) out = new ArrayList<>(components);
            out.set(i, t);
            ItemTooltipStateStore.markModTranslated(t);
        }
        return out;
    }

    private static void logRenderedTooltipDebug(List<Component> out, Set<String> known) {
        if (!ModLog.isDebugMode()) return;
        StringBuilder sb = new StringBuilder(
                "rendered tooltip (" + out.size() + " lines, item lines known: " + known.size() + "):");
        for (Component line : out) {
            String tag;
            if (ItemTooltipStateStore.isModTranslated(line)) tag = "[done] ";
            else if (HudSurfaceService.isGrid(line)) tag = "[grid] ";
            else tag = known.contains(line.getString()) ? "[item] " : "[mod]  ";
            sb.append("\n    ").append(tag).append(ComponentFormatting.toFormattedString(line));
        }
        ModLog.DEBUG.info("{}", sb);
    }

    private static void handleGeneralTooltip(List<Component> tooltip, TooltipAction action,
                                             long animationTick, ShortcutLabels shortcuts) {
        if (!canTranslateGeneralTooltip(tooltip)) return;
        StringBuilder content = new StringBuilder();
        StringBuilder marketContent = new StringBuilder();
        boolean market = false;
        for (Component t : tooltip) {
            String text = t.getString();
            content.append(text);
            market |= OrderBookText.collectionTemplate(text) != null;
            marketContent.append('\n').append(OrderBookText.cacheLine(text));
        }
        if (content.length() < 10) return;

        String lang = TranslationPolicy.getEffectiveLanguageCode();
        String visibleKey = market ? TranslationUtil.normalize(marketContent.toString()).text : content.toString();
        String menu = market ? ItemTooltipKeys.currentMenu() : null;
        String cacheKey = "gen_" + Integer.toHexString(visibleKey.hashCode()) + "_" + lang
                + (menu == null ? "" : "@" + menu);
        ItemTooltipService.handleTooltipStateAndRender(tooltip, cacheKey, action, animationTick, shortcuts);
    }

    /** 检查通用非物品提示框是否满足翻译前置条件（总开关、非空、未处理且不含已翻译标记）。 */
    private static boolean canTranslateGeneralTooltip(List<Component> tooltip) {
        if (!TranslationPolicy.isEnabled() || tooltip.isEmpty()) return false;
        if (ItemTooltipStateStore.isProcessedTooltip(tooltip)) return false;
        for (Component t : tooltip) {
            String str = t.getString();
            if (str.contains("✅") || str.contains("evirmek") || str.contains("Google ile") || str.contains("Yapay zeka")
                    || str.contains("Translated by") || str.contains("to translate with") || str.contains("Press [")) {
                return false;
            }
        }
        return true;
    }

    private static void collectRenderedTooltip(List<Component> components) {
        if (components == null || components.isEmpty() || !CollectorService.enabled()) return;
        try {
            Set<String> item = CollectorService.recentItemLines();
            for (Component line : components) {
                if (ItemTooltipStateStore.isModTranslated(line)) continue;
                if (!HudSurfaceService.isGrid(line) && item.contains(line.getString())) continue;
                HudSurfaceService.collectModText(line);
            }
        } catch (Throwable ignored) {
        }
    }
}

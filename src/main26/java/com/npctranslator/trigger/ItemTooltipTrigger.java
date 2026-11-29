package com.npctranslator.trigger;

import com.npctranslator.config.TranslationPolicy;
import com.npctranslator.exception.GlobalExceptionHandler;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.item.ItemTooltipKeys;
import com.npctranslator.service.item.ItemTooltipService;
import com.npctranslator.service.item.ItemTooltipStateStore;
import com.npctranslator.service.item.ModTooltipService;
import com.npctranslator.service.item.PageProgressOverlay;
import com.npctranslator.service.surface.HudSurfaceService;
import com.npctranslator.service.telemetry.CollectorService;
import com.npctranslator.service.telemetry.ReportService;
import com.npctranslator.service.telemetry.TooltipReadScope;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * 物品与渲染提示框触发器：承接 {@code ItemStackMixin}、{@code GuiGraphicsMixin}、
 * {@code WidgetTooltipMixin} 与容器进度条 {@code ScreenEvents}，完成重入判定与按键状态传递后下发给物品业务层。
 */
public final class ItemTooltipTrigger {
    private ItemTooltipTrigger() {}

    /** 注册容器界面的整页进度条绘制回调。 */
    public static void registerScreenOverlay() {
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof AbstractContainerScreen<?>) {
                ScreenEvents.afterExtract(screen).register((s, g, mx, my, delta) ->
                        GlobalExceptionHandler.runSafe("pageProgressOverlay", () -> PageProgressOverlay.draw(g)));
            }
        });
        ModLog.CLIENT.info("物品提示框进度条覆盖层注册完成");
    }

    /** 响应 {@code ItemStack.getTooltipLines}：采集原文并根据重入保护决定是否进入翻译流水线。 */
    public static List<Component> onItemTooltip(ItemStack stack, List<Component> rawTooltip) {
        return GlobalExceptionHandler.callSafe("itemTooltip", () -> processItemTooltip(stack, rawTooltip), null);
    }

    /** 响应 {@code GuiGraphicsExtractor} 多行提示框渲染阶段。 */
    public static List<Component> onRenderedTooltip(List<Component> components) {
        return GlobalExceptionHandler.callSafe("renderedTooltip", () -> ModTooltipService.processRenderedTooltip(
                components,
                HotkeyTrigger.currentTooltipAction(),
                HotkeyTrigger.animationTick(),
                HotkeyTrigger.shortcutLabels()), components);
    }

    /** 响应 {@code GuiGraphicsExtractor} 单行提示框或原版 {@code Tooltip} 组件文本转换。 */
    public static Component onModTooltipText(Component text) {
        return GlobalExceptionHandler.callSafe("modTooltipText", HudSurfaceService::modText, text, null);
    }

    /** 执行物品提示框采集与翻译流水线，并在完成后标记已处理提示框。 */
    private static List<Component> processItemTooltip(ItemStack stack, List<Component> rawTooltip) {
        if (TooltipReadScope.isCollecting()) {
            return null;
        }
        ReportService.recordOriginal(rawTooltip);
        CollectorService.collectTooltip(rawTooltip, ItemTooltipKeys.currentMenu());

        if (!TranslationPolicy.isEnabled()) {
            return null;
        }
        List<Component> tooltip = new ArrayList<>(rawTooltip);
        ItemTooltipService.handleItemTooltip(
                stack,
                tooltip,
                HotkeyTrigger.currentTooltipAction(),
                HotkeyTrigger.isShiftDown(),
                HotkeyTrigger.animationTick(),
                HotkeyTrigger.shortcutLabels());
        ItemTooltipStateStore.markProcessedTooltip(tooltip);
        return tooltip;
    }
}

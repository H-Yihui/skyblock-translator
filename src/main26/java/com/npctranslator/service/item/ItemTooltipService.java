package com.npctranslator.service.item;

import com.npctranslator.config.ModConfig;
import com.npctranslator.config.TranslationPolicy;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.item.domain.ShortcutLabels;
import com.npctranslator.service.item.domain.TooltipAction;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 单物品提示框翻译主编排服务：协调第三方行补译、按键状态机切换、
 * 异步翻译触发以及副标题/附魔/页脚装饰。
 */
public final class ItemTooltipService {
    private ItemTooltipService() {}

    /** 处理物品提示框的渲染前翻译、副标题和附魔提示追加。 */
    public static void handleItemTooltip(ItemStack stack, List<Component> tooltip,
                                         TooltipAction action, boolean shiftDown,
                                         long animationTick, ShortcutLabels shortcuts) {
        if (!TranslationPolicy.isEnabled()) return;
        Minecraft client = Minecraft.getInstance();
        if (client == null) return;

        String cacheKey = ItemTooltipKeys.itemCacheKey(stack);
        ModConfig cfg = ModConfig.INSTANCE;
        if (cfg != null && cfg.item.translateModTooltips) {
            ModTooltipService.translateForeignLines(stack, tooltip);
        }
        handleTooltipStateAndRender(tooltip, cacheKey, action, animationTick, shortcuts);
        ItemTooltipDecorator.appendNameSubtitle(stack, tooltip, shiftDown);
        ItemTooltipDecorator.appendEnchantHints(tooltip, shiftDown);

        Set<String> known = new HashSet<>();
        for (Component c : tooltip) known.add(c.getString());
        ItemTooltipStateStore.recordLastItemLines(known);
    }

    /** 公共提示框状态机与渲染组装（供物品提示框及通用非物品提示框复用）。 */
    public static void handleTooltipStateAndRender(List<Component> tooltip, String cacheKey,
                                                   TooltipAction action, long animationTick,
                                                   ShortcutLabels shortcuts) {
        ModConfig cfg = ModConfig.INSTANCE;
        if (cfg == null) return;

        TranslationProvider currentProvider = ItemTooltipStateStore.getProvider(cacheKey);
        boolean isAlreadyTranslated = ItemTooltipStateStore.isAlreadyTranslated(cacheKey);

        if (action != null) {
            applyTooltipAction(tooltip, cacheKey, action, currentProvider, isAlreadyTranslated);
        }

        boolean isTranslated = ItemTooltipStateStore.isAlreadyTranslated(cacheKey);
        boolean hasError = ItemTooltipStateStore.hasErrorCached(cacheKey);

        if (isTranslated) {
            TranslationProvider provider = ItemTooltipStateStore.getProviderOrDefault(cacheKey, TranslationProvider.CUSTOM);
            if (TranslationPolicy.isItemProviderEnabled(provider)) {
                ItemTooltipDecorator.renderTranslatedTooltip(tooltip, cacheKey, provider);
            }
        } else if (ItemTooltipStateStore.isPending(cacheKey)) {
            ItemTooltipDecorator.renderPendingSpinner(tooltip, animationTick);
        } else if (hasError) {
            ItemTooltipDecorator.renderErrorTooltip(tooltip, cacheKey);
        } else {
            tryAutoTriggerTranslation(tooltip, cacheKey, cfg);
        }

        if (!isTranslated && cfg.item.usePhrasebook
                && ItemTooltipStateStore.isActive(cacheKey)
                && !ItemTooltipStateStore.isReverted(cacheKey)) {
            ItemTooltipDecorator.applyOrderBookLines(tooltip);
        }
        ItemTooltipDecorator.renderShortcutsFooter(
                tooltip, isTranslated, ItemTooltipStateStore.isPending(cacheKey), shortcuts);
    }

    /** 根据当前热键动作执行还原原文、强制重译或切换翻译状态。 */
    private static void applyTooltipAction(List<Component> tooltip, String cacheKey, TooltipAction action,
                                           TranslationProvider currentProvider, boolean isAlreadyTranslated) {
        if (action.type() == TooltipAction.ActionType.REVERT) {
            if (!ItemTooltipStateStore.tryAcquireTickToggle(cacheKey + "_R")) return;
            ModLog.CLIENT.info("物品提示框还原原文：{}", ItemTooltipKeys.firstLinePlain(tooltip));
            ItemTooltipStateStore.markReverted(cacheKey);
            ItemTooltipKeys.unrememberItem(tooltip);
            return;
        }
        TranslationProvider rp = action.provider();
        if (rp == null || !TranslationPolicy.isItemProviderEnabled(rp)) return;
        String toggleKey = cacheKey + "_" + (action.type() == TooltipAction.ActionType.FORCE_RETRANSLATE ? "F_" : "") + rp.name();
        if (!ItemTooltipStateStore.tryAcquireTickToggle(toggleKey)) return;

        if (action.type() == TooltipAction.ActionType.FORCE_RETRANSLATE) {
            ModLog.API.info("物品提示框触发强制重译（接口：{}）：{}", rp, ItemTooltipKeys.firstLinePlain(tooltip));
            ItemTooltipTranslator.forgetTooltipLines(tooltip, rp);
            ItemTooltipStateStore.clearForRetranslate(cacheKey, rp, true);
            ItemTooltipTranslator.triggerTranslation(tooltip, cacheKey, rp);
            return;
        }
        if (isAlreadyTranslated && currentProvider == rp) {
            ModLog.CLIENT.info("物品提示框切换回原文：{}", ItemTooltipKeys.firstLinePlain(tooltip));
            ItemTooltipStateStore.markReverted(cacheKey);
            ItemTooltipKeys.unrememberItem(tooltip);
        } else {
            ItemTooltipStateStore.clearForRetranslate(cacheKey, rp, false);
            ItemTooltipTranslator.triggerTranslation(tooltip, cacheKey, rp);
        }
    }

    /** 按物品记忆或自动/本地模式策略尝试激活并触发提示框翻译。 */
    private static void tryAutoTriggerTranslation(List<Component> tooltip, String cacheKey, ModConfig cfg) {
        if (ItemTooltipStateStore.isReverted(cacheKey) || ItemTooltipStateStore.isActive(cacheKey)) {
            return;
        }
        TranslationProvider remembered = cfg.item.rememberTranslated
                ? ItemTooltipKeys.rememberedProvider(tooltip)
                : null;
        if (remembered != null) {
            ItemTooltipStateStore.activate(cacheKey, remembered);
            ItemTooltipTranslator.triggerTranslation(tooltip, cacheKey, remembered);
            return;
        }
        if (cfg.item.autoTranslate || !TranslationPolicy.aiAllowed()) {
            TranslationProvider autoProvider = cfg.api.autoItemProvider != null
                    ? cfg.api.autoItemProvider
                    : TranslationProvider.CUSTOM;
            ItemTooltipStateStore.activate(cacheKey, autoProvider);
            ItemTooltipTranslator.triggerTranslation(tooltip, cacheKey, autoProvider);
        }
    }
}

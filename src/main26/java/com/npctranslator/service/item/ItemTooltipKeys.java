package com.npctranslator.service.item;

import com.npctranslator.client.ClientAccess;
import com.npctranslator.config.ModConfig;
import com.npctranslator.config.TranslationPolicy;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.service.lexicon.OrderBookText;
import com.npctranslator.service.translation.DictionaryService;
import com.npctranslator.text.ComponentFormatting;
import com.npctranslator.text.TranslationUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.List;

/**
 * 物品提示框键与物品记忆辅助类：负责菜单命名空间键归一化、物品缓存键构建、
 * 已译物品跨菜单记忆与首行纯文本提取。
 */
public final class ItemTooltipKeys {
    private ItemTooltipKeys() {}

    /** 当前打开容器菜单的规范化标题（如 "Bazaar ➜ Mining"）；在普通/创意背包外返回 null。 */
    public static String currentMenu() {
        try {
            return menuKey(ClientAccess.getScreen(Minecraft.getInstance()));
        } catch (Throwable t) {
            return null;
        }
    }

    /** 将容器屏幕标题归一化为菜单命名空间键。 */
    public static String menuKey(Screen s) {
        if (!(s instanceof AbstractContainerScreen<?>)
                || s instanceof InventoryScreen
                || s instanceof CreativeModeInventoryScreen) {
            return null;
        }
        String t = TranslationUtil.stripColorCodes(s.getTitle().getString())
                .replaceAll("\\d+", "#").replace(':', '：').replace('@', '＠').replaceAll("\\s+", " ").trim();
        if (t.isEmpty()) return null;
        return t.length() > 60 ? t.substring(0, 60) : t;
    }

    /** 基于物品展示外观（名称 + 归一化 Lore）和当前菜单生成缓存键。 */
    public static String itemCacheKey(ItemStack stack) {
        int h;
        try {
            StringBuilder sb = new StringBuilder();
            sb.append(ComponentFormatting.toFormattedString(stack.getHoverName()));
            ItemLore lore = stack.get(DataComponents.LORE);
            if (lore != null) {
                for (Component l : lore.lines()) {
                    sb.append('\n').append(OrderBookText.cacheLine(ComponentFormatting.toFormattedString(l)));
                }
            }
            h = ShardTranslationService.cacheTemplate(sb.toString()).text.hashCode();
        } catch (Exception e) {
            h = stack.getComponents() != null ? stack.getComponents().hashCode() : 0;
        }
        String menu = currentMenu();
        return stack.getItem().toString() + "_" + Integer.toHexString(h)
                + "_" + TranslationPolicy.getEffectiveLanguageCode()
                + (menu == null ? "" : "@" + menu);
    }

    /** 记住已翻译过的物品名称（跨菜单复用显示）。 */
    public static void rememberItem(String firstLine, TranslationProvider provider) {
        String key = itemNameKey(firstLine);
        if (key == null || provider == null) return;
        if (!provider.name().equals(DictionaryService.get(key, "ITEM_SEEN"))) {
            DictionaryService.put(key, provider.name(), "ITEM_SEEN");
            DictionaryService.save();
        }
    }

    /** 移除该物品曾被翻译的记忆标记（还原原文时调用）。 */
    public static void unrememberItem(List<Component> tooltip) {
        if (tooltip == null || tooltip.isEmpty()) return;
        String key = itemNameKey(ComponentFormatting.toFormattedString(tooltip.get(0)));
        if (key != null && DictionaryService.has(key, "ITEM_SEEN")) {
            DictionaryService.remove(key, "ITEM_SEEN");
            DictionaryService.save();
        }
    }

    /** 查询物品最近一次被翻译时使用的服务商；无记录时返回 null。 */
    public static TranslationProvider rememberedProvider(List<Component> tooltip) {
        if (tooltip == null || tooltip.isEmpty()) return null;
        String key = itemNameKey(ComponentFormatting.toFormattedString(tooltip.get(0)));
        String v = key == null ? null : DictionaryService.get(key, "ITEM_SEEN");
        if (v == null) return null;
        try {
            return TranslationProvider.valueOf(v);
        } catch (Exception e) {
            return null;
        }
    }

    /** 提取提示框首行纯文本标题，空时返回占位标签。 */
    public static String firstLinePlain(List<Component> tooltip) {
        if (tooltip == null || tooltip.isEmpty()) return "<未知物品>";
        String plain = TranslationUtil.stripColorCodes(tooltip.get(0).getString()).trim();
        return plain.isEmpty() ? "<未知物品>" : plain;
    }

    private static String itemNameKey(String firstLine) {
        if (firstLine == null) return null;
        String f = firstLine.trim();
        if (f.isEmpty()) return null;
        ModConfig cfg = ModConfig.INSTANCE;
        return (cfg == null || cfg.api.normalizeNumbers) ? TranslationUtil.normalize(f).text : f;
    }
}

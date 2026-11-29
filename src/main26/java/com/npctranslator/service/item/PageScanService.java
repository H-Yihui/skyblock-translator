package com.npctranslator.service.item;

import com.npctranslator.client.ClientAccess;
import com.npctranslator.config.ModConfig;
import com.npctranslator.config.TranslationPolicy;
import com.npctranslator.config.enums.TranslationProvider;
import com.npctranslator.exception.GlobalExceptionHandler;
import com.npctranslator.exception.ProviderErrorParser;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.item.domain.ItemLinePlan;
import com.npctranslator.service.item.domain.ItemTooltipResult;
import com.npctranslator.service.item.domain.PageScanProgress;
import com.npctranslator.service.telemetry.CollectorService;
import com.npctranslator.service.telemetry.TooltipReadScope;
import com.npctranslator.service.translation.DictionaryService;
import com.npctranslator.text.ComponentFormatting;
import com.npctranslator.text.TranslationUtil;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 整页容器菜单扫描与批量翻译服务：负责菜单自动/手动扫描、跨槽位缺失去重批译、
 * 以及菜单原文自动收集。
 */
public final class PageScanService {
    private static final Set<String> PAGE_EMPTY = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static final PageScanProgress PROGRESS = new PageScanProgress();

    private static int pageScanTick = 0;
    private static int lastPageSignature = 0;
    private static int collectTick = 0;
    private static int lastCollectSignature = 0;

    private PageScanService() {}

    /** 返回当前整页扫描进度只读视图，供 {@link PageProgressOverlay} 绘制。 */
    public static PageScanProgress progress() {
        return PROGRESS;
    }

    /**
     * 在每个客户端 Tick 处理菜单收集与整页翻译触发。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>周期性菜单原文收集</b>：开启采集时每 20 Tick 扫描一次容器菜单写入采集表。</li>
     *   <li><b>触发判定与容器校验</b>：检查总开关、手动整页键或 10 Tick 自动扫描周期，确认当前停留在容器界面。</li>
     *   <li><b>手动重译清理与批译分发</b>：非输入框聚焦时按快捷键触发整页翻译（按住 Shift/Ctrl 时先清理当前菜单缓存），否则执行自动扫描。</li>
     * </ol>
     */
    public static void onClientTick(Minecraft client, boolean pagePressed, boolean shiftOrCtrlDown) {
        // 1. 周期性菜单原文收集：每 20 Tick 采集一次打开的容器菜单
        tickMenuCollection(client);

        // 2. 触发判定与容器校验：校验总开关、快捷键或自动扫描节奏及当前容器状态
        ModConfig cfg = ModConfig.INSTANCE;
        if (cfg == null || !cfg.general.enabled) return;
        boolean scan = cfg.item.autoTranslatePage && ++pageScanTick % 10 == 0;
        if (!pagePressed && !scan) return;
        if (!(ClientAccess.getScreen(client) instanceof AbstractContainerScreen<?> screen)
                || client.player == null || client.level == null) {
            lastPageSignature = 0;
            return;
        }

        // 3. 手动重译清理与批译分发：手动按键优先处理（非输入框聚焦），否则执行自动扫描
        if (pagePressed && !(screen.getFocused() instanceof EditBox)) {
            if (shiftOrCtrlDown && !PROGRESS.isRunning()) {
                resetMenuCacheForRetranslate(screen);
            }
            translatePage(client, screen, true);
            return;
        }
        if (scan) {
            translatePage(client, screen, false);
        }
    }

    private static void tickMenuCollection(Minecraft client) {
        if (!TranslationPolicy.collectEnabled() || ++collectTick % 20 != 0) return;
        try {
            if (ClientAccess.getScreen(client) instanceof AbstractContainerScreen<?> cs) {
                collectMenu(client, cs);
            }
        } catch (Throwable t) {
            ModLog.DEBUG.info("menu collect: {}", t);
        }
    }

    private static void resetMenuCacheForRetranslate(AbstractContainerScreen<?> screen) {
        String menu = ItemTooltipKeys.menuKey(screen);
        int n = menu == null ? 0 : DictionaryService.removeMenuExact(menu);
        ItemTooltipStateStore.invalidateMenu(menu);
        PAGE_EMPTY.clear();
        ModLog.DEBUG.info("page re-translate: {}, removed {}", menu, n);
    }

    /** 收集当前打开菜单内所有物品的名称与描述写入采集文件。 */
    private static void collectMenu(Minecraft client, AbstractContainerScreen<?> screen) {
        String menu = ItemTooltipKeys.menuKey(screen);
        if (menu == null || client.player == null || client.level == null) return;
        int signature = menu.hashCode();
        List<Slot> slots = new ArrayList<>();
        for (Slot slot : screen.getMenu().slots) {
            if (!slot.hasItem() || slot.container instanceof Inventory) continue;
            slots.add(slot);
            signature = signature * 31 + ItemTooltipKeys.itemCacheKey(slot.getItem()).hashCode();
        }
        if (slots.isEmpty() || signature == lastCollectSignature) return;
        lastCollectSignature = signature;
        CollectorService.record(CollectorService.MENU_TITLE, menu, screen.getTitle());
        Item.TooltipContext ctx = Item.TooltipContext.of(client.level);
        for (Slot slot : slots) {
            List<Component> tooltip;
            try (TooltipReadScope ignored = TooltipReadScope.enter()) {
                tooltip = slot.getItem().getTooltipLines(ctx, client.player, TooltipFlag.NORMAL);
            } catch (Throwable t) {
                continue;
            }
            List<String> lines = new ArrayList<>(tooltip.size());
            for (int i = 0; i < tooltip.size(); i++) {
                String f = ComponentFormatting.toFormattedString(tooltip.get(i)).trim();
                lines.add(f);
                if (!f.isEmpty()) {
                    CollectorService.record(i == 0 ? CollectorService.ITEM_NAME : CollectorService.ITEM_LINE,
                            menu, f, null);
                }
            }
            CollectorService.recordSentences(menu, lines);
            CollectorService.recordTooltip(menu, lines);
        }
    }

    /**
     * 收集当前打开菜单的所有物品，并以少量合并批次进行整页翻译。
     *
     * <p>执行流程（与方法体内编号注释一一对应）：
     * <ol>
     *   <li><b>任务占用与服务商校验</b>：确认无运行中的整页任务并解析可用服务商，不可用时按需向玩家提示。</li>
     *   <li><b>容器槽位收集与去重过滤</b>：提取菜单槽位并按签名去重，过滤已还原、进行中、空结果及已译物品。</li>
     *   <li><b>主线程提示行快照</b>：读取各待译物品的格式化提示行并剔除无需翻译的纯符号/非英文项。</li>
     *   <li><b>异步批量规划与结果落库</b>：标记 pending 并启动后台任务执行整页规划、缺失去重批译、组装回写及进度条更新。</li>
     * </ol>
     */
    private static void translatePage(Minecraft client, AbstractContainerScreen<?> screen, boolean manual) {
        // 1. 任务占用与服务商校验：确保无冲突扫描且存在可用服务商
        String menu = ItemTooltipKeys.menuKey(screen);
        TranslationProvider provider = validateAndResolvePageProvider(client, manual);
        if (provider == null) return;

        // 2. 容器槽位收集与去重过滤：收集容器物品并筛出未翻译的唯一缓存键
        List<Slot> slots = collectContainerSlots(screen);
        Map<String, List<String>> items = collectUntranslatedKeys(slots, manual);
        if (items == null) return;

        // 3. 主线程提示行快照：在渲染线程安全提取提示框文本并移除无需翻译项
        snapshotSlotTooltips(client, slots, items);
        if (items.isEmpty()) return;

        // 4. 异步批量规划与结果落库：初始化进度条、标记 pending 并提交后台任务
        PROGRESS.begin(items.size());
        for (String key : items.keySet()) {
            ItemTooltipStateStore.markPagePending(key, provider);
        }
        String menuLabel = menu != null ? menu : "未知";
        ModLog.API.info("开始整页翻译（菜单：{}，模式：{}，待处理物品：{} 个，接口：{}）",
                menuLabel, manual ? "手动" : "自动", items.size(), provider);
        CompletableFuture.runAsync(() -> executePageTranslationTask(items, provider, menu, menuLabel, manual));
    }

    /** 校验整页翻译任务是否空闲并解析可用服务商，不可用时向玩家输出提示并返回 null。 */
    private static TranslationProvider validateAndResolvePageProvider(Minecraft client, boolean manual) {
        if (PROGRESS.isRunning()) {
            if (manual) pageMessage(client, "[整页翻译] 上一页还在翻译中…", ChatFormatting.YELLOW);
            return null;
        }
        TranslationProvider provider = TranslationPolicy.pageProvider();
        if (provider == null) {
            if (manual) PROGRESS.finishBanner("整页翻译：没有可用的翻译接口，请先在设置里填自定义 API", 0xFFFF5555, 5000);
            return null;
        }
        return provider;
    }

    /** 优先提取非玩家背包槽位中的非空物品；若全空则回退扫描全部菜单槽位。 */
    private static List<Slot> collectContainerSlots(AbstractContainerScreen<?> screen) {
        List<Slot> slots = new ArrayList<>();
        for (Slot slot : screen.getMenu().slots) {
            if (slot.hasItem() && !(slot.container instanceof Inventory)) slots.add(slot);
        }
        if (slots.isEmpty()) {
            for (Slot slot : screen.getMenu().slots) {
                if (slot.hasItem()) slots.add(slot);
            }
        }
        return slots;
    }

    /** 计算菜单槽位签名并收集未翻译且未进入冷却的唯一物品键；无需处理时返回 null。 */
    private static Map<String, List<String>> collectUntranslatedKeys(List<Slot> slots, boolean manual) {
        Map<String, List<String>> items = new LinkedHashMap<>();
        int signature = 1;
        for (Slot slot : slots) {
            String key = ItemTooltipKeys.itemCacheKey(slot.getItem());
            signature = signature * 31 + key.hashCode();
            if (shouldSkipPageKey(items, key)) continue;
            items.put(key, null);
        }
        if (!manual && signature == lastPageSignature) return null;
        lastPageSignature = signature;
        if (items.isEmpty()) {
            if (manual) PROGRESS.finishBanner("整页翻译：这一页都翻译过了", 0xFF55FF55, 2500);
            return null;
        }
        return items;
    }

    private static boolean shouldSkipPageKey(Map<String, List<String>> items, String key) {
        return items.containsKey(key)
                || ItemTooltipStateStore.isReverted(key)
                || ItemTooltipStateStore.isPending(key)
                || PAGE_EMPTY.contains(key)
                || ItemTooltipStateStore.isAlreadyTranslated(key);
    }

    /** 在主线程读取各槽位物品提示框，并保留确实包含待译文本的条目。 */
    private static void snapshotSlotTooltips(Minecraft client, List<Slot> slots, Map<String, List<String>> items) {
        Item.TooltipContext ctx = Item.TooltipContext.of(client.level);
        TooltipFlag flag = client.options.advancedItemTooltips ? TooltipFlag.ADVANCED : TooltipFlag.NORMAL;
        for (Slot slot : slots) {
            ItemStack stack = slot.getItem();
            String key = ItemTooltipKeys.itemCacheKey(stack);
            if (!items.containsKey(key) || items.get(key) != null) continue;
            List<String> lines = readFormattedTooltip(stack, ctx, client, flag);
            if (lines != null) items.put(key, lines);
        }
        items.values().removeIf(Objects::isNull);
    }

    private static List<String> readFormattedTooltip(ItemStack stack, Item.TooltipContext ctx,
                                                     Minecraft client, TooltipFlag flag) {
        List<Component> tooltip;
        try (TooltipReadScope ignored = TooltipReadScope.enter()) {
            tooltip = stack.getTooltipLines(ctx, client.player, flag);
        } catch (Throwable t) {
            return null;
        }
        List<String> lines = new ArrayList<>(tooltip.size());
        boolean any = false;
        for (Component c : tooltip) {
            String f = ComponentFormatting.toFormattedString(c).trim();
            lines.add(f);
            if (!any && !f.isEmpty() && TranslationUtil.needsTranslation(f)) any = true;
        }
        return any ? lines : null;
    }

    /** 后台执行整页规划、去重批译、结果组装落库及异常/进度条收尾。 */
    private static void executePageTranslationTask(Map<String, List<String>> items, TranslationProvider provider,
                                                   String menu, String menuLabel, boolean manual) {
        long t0 = System.currentTimeMillis();
        try {
            ModConfig cfg = ModConfig.INSTANCE;
            boolean usePb = cfg == null || cfg.item.usePhrasebook;
            Map<String, ItemLinePlan> plans = new LinkedHashMap<>();
            LinkedHashSet<String> missing = new LinkedHashSet<>();
            for (Map.Entry<String, List<String>> e : items.entrySet()) {
                ItemLinePlan plan = ItemLinePlanner.plan(e.getValue(), usePb);
                plans.put(e.getKey(), plan);
                ItemLinePlanner.collectMissing(plan, provider, menu, missing);
            }
            PROGRESS.setLinesTotal(missing.size());
            if (!missing.isEmpty()) {
                ItemLinePlanner.translateMissing(missing, provider, 25, PROGRESS::addLinesDone, menu);
            }
            int done = applyPagePlans(plans, provider, menu);
            ModLog.API.info("整页翻译完成（菜单：{}，成功物品：{}/{}，新增 AI 句数：{}，耗时 {} ms）",
                    menuLabel, done, items.size(), missing.size(), System.currentTimeMillis() - t0);
            if (manual || !missing.isEmpty()) {
                PROGRESS.finishBanner(
                        "整页翻译完成 · " + done + " 个物品" + (missing.isEmpty() ? "（全部来自本地词库）" : ""),
                        0xFF55FF55, 3000);
            }
        } catch (Throwable t) {
            clearFailedPageItems(items);
            ModLog.API.warn("整页翻译失败（菜单：{}）：{}",
                    menuLabel, ProviderErrorParser.shorten(String.valueOf(t.getMessage()), 160));
            GlobalExceptionHandler.notifyChat(t);
            PROGRESS.finishBanner(
                    "整页翻译失败：" + ProviderErrorParser.shorten(String.valueOf(t.getMessage()), 60),
                    0xFFFF5555, 6000);
        } finally {
            for (String key : items.keySet()) ItemTooltipStateStore.unmarkPending(key);
            PROGRESS.stop();
        }
    }

    private static int applyPagePlans(Map<String, ItemLinePlan> plans, TranslationProvider provider, String menu) {
        int done = 0;
        for (Map.Entry<String, ItemLinePlan> e : plans.entrySet()) {
            String key = e.getKey();
            ItemTooltipResult r = ItemLinePlanner.assemble(e.getValue(), provider, null, menu);
            if (r.changed() && !r.tooltip().isEmpty()) {
                ItemTooltipStateStore.putLineMap(key, r.lineMap());
                ItemTooltipStateStore.putCachedTooltip(key, r.tooltip());
                ItemTooltipKeys.rememberItem(e.getValue().lines.get(0), provider);
                done++;
            } else {
                ItemTooltipStateStore.clearAfterPageEmpty(key);
                if (PAGE_EMPTY.size() > 5000) PAGE_EMPTY.clear();
                PAGE_EMPTY.add(key);
            }
        }
        return done;
    }

    private static void clearFailedPageItems(Map<String, List<String>> items) {
        for (String key : items.keySet()) {
            if (!ItemTooltipStateStore.containsCachedTooltip(key)) {
                ItemTooltipStateStore.clearAfterPageEmpty(key);
            }
        }
    }

    private static void pageMessage(Minecraft client, String text, ChatFormatting color) {
        if (client.player == null) return;
        Component c = Component.literal(text).withStyle(color);
        try {
            client.player.sendOverlayMessage(c);
        } catch (Throwable t) {
            client.player.sendSystemMessage(c);
        }
    }
}

package com.npctranslator.trigger;

import com.npctranslator.client.ClientAccess;
import com.npctranslator.config.ModConfig;
import com.npctranslator.config.TranslationPolicy;
import com.npctranslator.engine.TranslationEngine;
import com.npctranslator.exception.GlobalExceptionHandler;
import com.npctranslator.gui.HubScreen;
import com.npctranslator.gui.WelcomeScreen;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.item.ItemTooltipStateStore;
import com.npctranslator.service.lexicon.Glossary;
import com.npctranslator.service.lexicon.PhraseBook;
import com.npctranslator.service.surface.HudSurfaceService;
import com.npctranslator.service.telemetry.CoverageService;
import com.npctranslator.service.telemetry.UpdateCheckService;
import com.npctranslator.service.translation.AiTranslationGateway;
import com.npctranslator.service.translation.DictionaryService;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;

/**
 * 模组生命周期触发器：响应游戏进服、退服与客户端关闭事件，协调配置热重载与全局缓存清理。
 */
public final class LifecycleTrigger {
    private LifecycleTrigger() {}

    /** 注册进退服与客户端关闭生命周期监听器。 */
    public static void register() {
        ClientLifecycleEvents.CLIENT_STOPPING.register(client ->
                GlobalExceptionHandler.runSafe("lifecycleStopping", () -> {
                    ModLog.CLIENT.info("客户端正在停止，关闭 HUD 定时任务与翻译引擎");
                    HudScheduleTrigger.stop();
                    TranslationEngine.INSTANCE.close();
                }));

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) ->
                GlobalExceptionHandler.runSafe("lifecycleJoin", () -> {
                    ModLog.CLIENT.info("玩家已加入服务器");
                    UpdateCheckService.onJoin(client);
                    ModConfig cfg = ModConfig.INSTANCE;
                    if (cfg != null && !cfg.general.hasSeenWelcomeScreen) {
                        client.execute(() -> ClientAccess.setScreen(client, new WelcomeScreen()));
                    }
                }));

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) ->
                GlobalExceptionHandler.runSafe("lifecycleDisconnect", () -> {
                    ModLog.CLIENT.info("玩家已断开服务器连接，取消待处理翻译任务并清理会话状态");
                    TranslationEngine.INSTANCE.cancelAll();
                    ModConfig cfg = ModConfig.INSTANCE;
                    if (cfg != null && cfg.api.clearDictOnDisconnect) {
                        DictionaryService.clear();
                    }
                    ItemTooltipStateStore.clearOnDisconnect();
                }));
        ModLog.CLIENT.info("生命周期触发器注册完成");
    }

    /** 应用并校验当前配置，同步刷新统一调度器参数。 */
    public static void reloadConfig() {
        GlobalExceptionHandler.runSafe("reloadConfig", () -> {
            ModConfig cfg = ModConfig.INSTANCE;
            if (cfg == null) return;
            cfg.validate();
            TranslationEngine.INSTANCE.configure(new TranslationEngine.Settings(
                    cfg.api.concurrencyMode,
                    cfg.api.concurrency,
                    cfg.api.timeoutBackoffMode,
                    cfg.api.timeoutRetries,
                    cfg.api.timeoutBackoffMillis));
            ModLog.CONFIG.info("已应用配置并刷新调度器参数（并发模式：{}，并发上限：{}，退避模式：{}，重试次数：{}）",
                    cfg.api.concurrencyMode, cfg.api.concurrency, cfg.api.timeoutBackoffMode, cfg.api.timeoutRetries);
        });
    }

    /** 切换译文来源后重载内置/用户词库、覆盖率统计与运行时缓存。 */
    public static void reloadData() {
        GlobalExceptionHandler.runSafe("reloadData", () -> {
            TranslationPolicy.markDataSourceLoaded();
            Glossary.invalidate();
            PhraseBook.loadAsync();
            clearAllRuntimeCachesInternal();
            CoverageService.reset();
            ModLog.CLIENT.info("已按当前译文来源（{}）重载词库与运行时缓存",
                    ModConfig.INSTANCE != null ? ModConfig.INSTANCE.general.translationSource : null);
        });
    }

    /** 清理全部运行时内存缓存（物品、HUD 与 Google 内存缓存）。 */
    public static void clearAllRuntimeCaches() {
        GlobalExceptionHandler.runSafe("clearAllRuntimeCaches", LifecycleTrigger::clearAllRuntimeCachesInternal);
    }

    /** 在主线程打开模组控制中心界面。 */
    public static void openSettings() {
        GlobalExceptionHandler.runSafe("openSettings", () -> {
            Minecraft client = Minecraft.getInstance();
            if (client != null) {
                client.execute(() -> ClientAccess.setScreen(client, new HubScreen()));
            }
        });
    }

    /** 实际清理物品、HUD 与 Google 内存缓存，供内部流程与带边界守卫的公开入口复用。 */
    private static void clearAllRuntimeCachesInternal() {
        HudSurfaceService.clearCache();
        ItemTooltipStateStore.clearRuntimeCaches();
        AiTranslationGateway.clearMemoryCache();
        ModLog.CLIENT.debug("已清理全部运行时内存缓存");
    }
}

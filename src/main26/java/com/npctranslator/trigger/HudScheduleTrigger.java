package com.npctranslator.trigger;

import com.npctranslator.exception.GlobalExceptionHandler;
import com.npctranslator.log.ModLog;
import com.npctranslator.service.surface.HudSurfaceService;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * HUD 后台定时触发器（类似 Spring {@code @Scheduled}）：每 2 秒触发一次 HUD 与世界标签队列批译。
 */
public final class HudScheduleTrigger {
    private static ScheduledExecutorService executor;

    private HudScheduleTrigger() {}

    /** 启动 HUD 后台定时调度器（幂等）。 */
    public static synchronized void start() {
        if (executor != null) return;
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "NPCTranslator-HUD");
            t.setDaemon(true);
            return t;
        });
        executor.scheduleWithFixedDelay(
                () -> GlobalExceptionHandler.runSafe("hudSchedule", HudSurfaceService::flushPendingBatch),
                3, 2, TimeUnit.SECONDS);
        ModLog.HUD.info("HUD 后台批量翻译调度器已启动（间隔 2 秒）");
    }

    /** 停止定时调度器（客户端退出时调用）。 */
    public static synchronized void stop() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
            ModLog.HUD.info("HUD 后台批量翻译调度器已停止");
        }
    }
}

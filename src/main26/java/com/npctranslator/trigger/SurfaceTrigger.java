package com.npctranslator.trigger;

import com.npctranslator.exception.GlobalExceptionHandler;
import com.npctranslator.service.surface.BookTranslationService;
import com.npctranslator.service.surface.HoverTranslationService;
import com.npctranslator.service.surface.HudSurfaceService;
import com.npctranslator.service.telemetry.CollectorService;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Team;

/**
 * HUD、世界标签、Tab、Boss 血条与阅读表面触发器：统一承接对应 11 个 Mixin 的渲染与采集委派，
 * 并通过 {@link GlobalExceptionHandler} 收口边界异常与限频告警。
 */
public final class SurfaceTrigger {
    private SurfaceTrigger() {}

    public static MutableComponent onSidebarRow(Team team, Component name) {
        return GlobalExceptionHandler.callSafeLazy("sidebarRow",
                () -> HudSurfaceService.sidebarRow(team, name),
                () -> PlayerTeam.formatNameForTeam(team, name));
    }

    public static Component onSidebarTitle(Objective objective) {
        return GlobalExceptionHandler.callSafeLazy("sidebarTitle",
                () -> HudSurfaceService.sidebarTitle(objective),
                () -> objective != null ? objective.getDisplayName() : Component.empty());
    }

    public static void onSelectedItemName(GuiGraphicsExtractor graphics, Font font, Component text,
                                          int x, int y, int width, int color) {
        GlobalExceptionHandler.runSafe("selectedItemName",
                () -> HudSurfaceService.selectedItemName(graphics, font, text, x, y, width, color),
                () -> graphics.textWithBackdrop(font, text, x, y, width, color));
    }

    public static void onCollectTitle(Component title) {
        GlobalExceptionHandler.runSafe("collectTitle",
                () -> CollectorService.record(CollectorService.TITLE, "", title));
    }

    public static void onCollectSubtitle(Component subtitle) {
        GlobalExceptionHandler.runSafe("collectSubtitle",
                () -> CollectorService.record(CollectorService.SUBTITLE, "", subtitle));
    }

    public static Component onDisplayScreenTitle(Component titleOrSubtitle) {
        return GlobalExceptionHandler.callSafe("displayScreenTitle",
                HudSurfaceService::screenTitle, titleOrSubtitle, titleOrSubtitle);
    }

    public static void onCollectActionBar(Component message) {
        GlobalExceptionHandler.runSafe("collectActionBar",
                () -> CollectorService.record(CollectorService.ACTION_BAR, "", message));
    }

    public static Component onDisplayActionBar(Component message) {
        return GlobalExceptionHandler.callSafe("displayActionBar",
                HudSurfaceService::overlayText, message, message);
    }

    public static Component onTabText(Component original) {
        return GlobalExceptionHandler.callSafe("tabText",
                HudSurfaceService::tabText, original, original);
    }

    public static void onCollectTab(String subWhere, Component text) {
        GlobalExceptionHandler.runSafe("collectTab",
                () -> CollectorService.record(CollectorService.TAB, subWhere, text));
    }

    public static void onCollectBossBar(Component name) {
        GlobalExceptionHandler.runSafe("collectBossBar",
                () -> CollectorService.record(CollectorService.BOSS_BAR, "", name));
    }

    public static Component onDisplayBossBar(Component name) {
        return GlobalExceptionHandler.callSafe("displayBossBar",
                HudSurfaceService::bossBar, name, name);
    }

    public static Component onContainerTitle(Component title) {
        return GlobalExceptionHandler.callSafe("containerTitle",
                HudSurfaceService::containerTitle, title, title);
    }

    public static Component onWorldText(Component original) {
        return GlobalExceptionHandler.callSafe("worldText",
                HudSurfaceService::worldText, original, null);
    }

    public static boolean hasWorldText(Component original) {
        return Boolean.TRUE.equals(GlobalExceptionHandler.callSafe("hasWorldText",
                HudSurfaceService::hasWorldText, original, Boolean.FALSE));
    }

    public static Component onBookPage(Component page) {
        return GlobalExceptionHandler.callSafe("bookPage",
                BookTranslationService::translatePage, page, page);
    }

    public static FormattedText onHoverText(FormattedText text) {
        return GlobalExceptionHandler.callSafe("hoverText",
                HoverTranslationService::translateHover, text, text);
    }
}

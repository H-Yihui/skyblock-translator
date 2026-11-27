package com.npctranslator.mixin;

import com.npctranslator.HudTranslator;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Team;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import com.npctranslator.TextCollector;

/**
 * 26.2 及以上版本将 HUD 从 Gui 拆分到 Hud。
 * 钩子位置（记分板侧边栏标题、侧边栏行、快捷栏上方物品名称）
 * 参照了其他 SkyBlock 文本模组在 26.2–26.3 中使用的注入点。
 * 全部 require = 0：若 Mojang 重命名了某方法，该段文字保持英文即可。
 */
@Mixin(Hud.class)
public abstract class HudMixin {
    @Shadow private Component title;
    @Shadow private Component subtitle;
    @Shadow private Component overlayMessageString;

    private static final String TEXT_WITH_BACKDROP =
            "Lnet/minecraft/client/gui/GuiGraphicsExtractor;textWithBackdrop(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIII)V";

    @Redirect(
            method = "displayScoreboardSidebar",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/scores/Objective;getDisplayName()Lnet/minecraft/network/chat/Component;"),
            require = 0)
    private Component npctranslator$sidebarTitle(Objective objective) {
        return HudTranslator.sidebarTitle(objective);
    }

    @Redirect(
            method = "lambda$displayScoreboardSidebar$1",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/scores/PlayerTeam;formatNameForTeam(Lnet/minecraft/world/scores/Team;Lnet/minecraft/network/chat/Component;)Lnet/minecraft/network/chat/MutableComponent;"),
            require = 0)
    private MutableComponent npctranslator$sidebarRow(Team team, Component name) {
        return HudTranslator.sidebarRow(team, name);
    }

    @Redirect(method = "extractSelectedItemName", at = @At(value = "INVOKE", target = TEXT_WITH_BACKDROP), require = 0)
    private void npctranslator$selectedItemName(GuiGraphicsExtractor graphics, Font font, Component text, int x, int y, int width, int color) {
        HudTranslator.selectedItemName(graphics, font, text, x, y, width, color);
    }

    // ---- 文本采集：标题、副标题、动作栏 ----

    @Inject(method = "setTitle", at = @At("HEAD"), require = 1)
    private void npctranslator$title(Component title, CallbackInfo ci) {
        TextCollector.record(TextCollector.TITLE, "", title);
    }

    @Inject(method = "setSubtitle", at = @At("HEAD"), require = 1)
    private void npctranslator$subtitle(Component subtitle, CallbackInfo ci) {
        TextCollector.record(TextCollector.SUBTITLE, "", subtitle);
    }

    @Redirect(method = "extractTitle", at = @At(value = "FIELD", target = "Lnet/minecraft/client/gui/Hud;title:Lnet/minecraft/network/chat/Component;", opcode = 180), require = 1)
    private Component npctranslator$displayTitle(Hud hud) {
        return HudTranslator.screenTitle(title);
    }

    @Redirect(method = "extractTitle", at = @At(value = "FIELD", target = "Lnet/minecraft/client/gui/Hud;subtitle:Lnet/minecraft/network/chat/Component;", opcode = 180), require = 1)
    private Component npctranslator$displaySubtitle(Hud hud) {
        return HudTranslator.screenTitle(subtitle);
    }

    @Inject(method = "setOverlayMessage", at = @At("HEAD"), require = 1)
    private void npctranslator$actionBar(Component message, boolean animateColor, CallbackInfo ci) {
        TextCollector.record(TextCollector.ACTION_BAR, "", message);
    }

    @Redirect(method = "extractOverlayMessage", at = @At(value = "FIELD", target = "Lnet/minecraft/client/gui/Hud;overlayMessageString:Lnet/minecraft/network/chat/Component;", opcode = 180), require = 1)
    private Component npctranslator$displayActionBar(Hud hud) {
        return HudTranslator.overlayText(overlayMessageString);
    }
}

package com.npctranslator.mixin;

import com.npctranslator.trigger.SurfaceTrigger;
import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.client.gui.components.LerpingBossEvent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** 将 Boss 血条文字（任务目标、采矿事件等）显示为译文；服务端数据不受影响。 */
@Mixin(BossHealthOverlay.class)
public abstract class BossHealthOverlayMixin {
    @Redirect(method = "extractRenderState",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/LerpingBossEvent;getName()Lnet/minecraft/network/chat/Component;"),
            require = 0)
    private Component npctranslator$bossName(LerpingBossEvent event) {
        return SurfaceTrigger.onDisplayBossBar(event.getName());
    }
}

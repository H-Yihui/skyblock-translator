package com.npctranslator.mixin;

import com.npctranslator.trigger.SurfaceTrigger;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 实体头顶名称标签。在 Hypixel 中，NPC 名称、副标题（如 "CLICK"、职业头衔）以及全息悬浮文字
 * 本质上都是带自定义名称的盔甲架，因此翻译提取出的 nameTag 即可覆盖这些文本。
 * 真实玩家实体会被跳过，以确保玩家名称永远不会被修改。
 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererMixin {

    @Inject(
            method = "extractNameTags(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/entity/state/EntityRenderState;FDD)V",
            at = @At("TAIL"),
            require = 0)
    private void npctranslator$translateNameTag(Entity entity, EntityRenderState state, float partialTick,
                                                double a, double b, CallbackInfo ci) {
        if (state.nameTag == null || entity instanceof Player) return;
        Component translated = SurfaceTrigger.onWorldText(state.nameTag);
        if (translated != null) state.nameTag = translated;
    }
}

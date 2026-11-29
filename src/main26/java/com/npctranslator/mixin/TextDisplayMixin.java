package com.npctranslator.mixin;

import com.npctranslator.trigger.SurfaceTrigger;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 文字展示实体（较新的悬浮文本）。原版在此处缓存分行结果，
 * 因此在缓存构建时替换文本；若之前未命中的译文已就位，则清空缓存使其重新构建。
 */
@Mixin(Display.TextDisplay.class)
public abstract class TextDisplayMixin {

    @Shadow private Display.TextDisplay.CachedInfo clientDisplayCache;
    @Shadow private Display.TextDisplay.TextRenderState textRenderState;

    @Unique private boolean npctranslator$cachedTranslated;
    @Unique private int npctranslator$checkCounter;

    @Inject(method = "cacheDisplay", at = @At("HEAD"), require = 0)
    private void npctranslator$refreshWhenTranslated(Display.TextDisplay.LineSplitter splitter,
                                                     CallbackInfoReturnable<Display.TextDisplay.CachedInfo> cir) {
        if (clientDisplayCache == null || npctranslator$cachedTranslated || textRenderState == null) return;
        if (++npctranslator$checkCounter < 40) return;
        npctranslator$checkCounter = 0;
        if (SurfaceTrigger.hasWorldText(textRenderState.text())) {
            clientDisplayCache = null;
        }
    }

    @Redirect(
            method = "cacheDisplay",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Display$TextDisplay$TextRenderState;text()Lnet/minecraft/network/chat/Component;"),
            require = 0)
    private Component npctranslator$translateText(Display.TextDisplay.TextRenderState state) {
        Component original = state.text();
        Component translated = SurfaceTrigger.onWorldText(original);
        npctranslator$cachedTranslated = translated != null;
        return translated != null ? translated : original;
    }
}

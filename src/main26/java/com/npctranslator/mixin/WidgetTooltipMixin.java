package com.npctranslator.mixin;

import com.npctranslator.trigger.ItemTooltipTrigger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * 按钮或组件（例如 Skyblocker 快捷导航）的悬停提示框。由于拆分后的行文本会被缓存，
 * 因此在构建缓存时替换译文；当原本缺失的译文后续就绪时，清除旧缓存以触发重新构建。
 */
@Mixin(Tooltip.class)
public abstract class WidgetTooltipMixin {

    @Shadow @Final private Component message;
    @Shadow private List<FormattedCharSequence> cachedTooltip;

    @Unique private boolean npctranslator$translated;
    @Unique private int npctranslator$checkCounter;

    @Inject(method = "toCharSequence", at = @At("HEAD"), require = 0)
    private void npctranslator$refresh(Minecraft minecraft, CallbackInfoReturnable<List<FormattedCharSequence>> cir) {
        if (cachedTooltip == null || npctranslator$translated) return;
        if (++npctranslator$checkCounter < 40) return;
        npctranslator$checkCounter = 0;
        if (ItemTooltipTrigger.onModTooltipText(message) != null) cachedTooltip = null;
    }

    @Redirect(method = "toCharSequence",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/Tooltip;splitTooltip(Lnet/minecraft/client/Minecraft;Lnet/minecraft/network/chat/Component;)Ljava/util/List;"),
            require = 0)
    private List<FormattedCharSequence> npctranslator$split(Minecraft minecraft, Component text) {
        Component t = ItemTooltipTrigger.onModTooltipText(text);
        npctranslator$translated = t != null;
        return Tooltip.splitTooltip(minecraft, t != null ? t : text);
    }
}

package com.npctranslator.mixin;

import com.npctranslator.trigger.SurfaceTrigger;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 书页内容（任务日志故事）：采集原文，术语表有对应译文时显示中文。 */
@Mixin(BookViewScreen.BookAccess.class)
public abstract class BookAccessMixin {
    @Inject(method = "getPage", at = @At("RETURN"), cancellable = true, require = 0)
    private void npctranslator$page(int index, CallbackInfoReturnable<Component> cir) {
        Component page = cir.getReturnValue();
        Component shown = SurfaceTrigger.onBookPage(page);
        if (shown != page) cir.setReturnValue(shown);
    }
}

package com.npctranslator.mixin;

import com.npctranslator.trigger.SurfaceTrigger;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** 仅替换显示层标题，原始菜单标题对其他模组仍可正常读取。 */
@Mixin(AbstractContainerScreen.class)
public abstract class ContainerTitleMixin {
    @Redirect(method = "extractLabels",
            at = @At(value = "FIELD", target = "Lnet/minecraft/client/gui/screens/inventory/AbstractContainerScreen;title:Lnet/minecraft/network/chat/Component;", opcode = 180),
            require = 1)
    private Component npctranslator$displayTitle(AbstractContainerScreen<?> screen) {
        return SurfaceTrigger.onContainerTitle(screen.getTitle());
    }
}

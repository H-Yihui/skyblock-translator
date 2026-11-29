package com.npctranslator.mixin;

import com.npctranslator.trigger.CommandTrigger;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public class CommandInterceptMixin {

    @Inject(method = "sendCommand", at = @At("HEAD"), cancellable = true)
    private void interceptTranslateCommand(String command, CallbackInfo ci) {
        if (CommandTrigger.onSendCommand(command)) {
            ci.cancel();
        }
    }

    @Inject(method = "sendUnattendedCommand", at = @At("HEAD"), cancellable = true)
    private void interceptClickTranslateCommand(String command, Screen screen, CallbackInfo ci) {
        if (CommandTrigger.onUnattendedCommand(command)) {
            ci.cancel();
        }
    }
}

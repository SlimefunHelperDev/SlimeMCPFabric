package me.matl114.controllermcp.mixin;

import me.matl114.controllermcp.control.MineController;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftClient.class)
public abstract class MinecraftClientMixin {
    /**
     * While {@code mine auto} drives the vanilla breaking progress, vanilla's own per-tick handling would see
     * the attack key released and abort it. Skip vanilla's handling for that tick.
     */
    @Inject(method = "handleBlockBreaking", at = @At("HEAD"), cancellable = true)
    private void controllermcp$yieldToAutoMine(boolean breaking, CallbackInfo ci) {
        if (MineController.get().isAutoActive()) {
            ci.cancel();
        }
    }
}

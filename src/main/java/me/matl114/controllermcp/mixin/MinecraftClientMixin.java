package me.matl114.controllermcp.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import me.matl114.controllermcp.ControllerMcpClient;
import me.matl114.controllermcp.McpConfig;
import me.matl114.controllermcp.control.MineController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.Mouse;
import net.minecraft.client.gui.screen.Screen;
import me.matl114.controllermcp.control.WindowFocus;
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

    /**
     * Closing a screen (setScreen(null)) calls mouse.lockCursor(), which only checks vanilla's windowFocused flag;
     * that flag starts as true, so the cursor is grabbed even when the window never had focus. Decide by
     * {@link McpConfig#lockCursorOnScreenClose}. Only this call is affected: click-to-grab in the window is not.
     */
    @WrapWithCondition(method = "setScreen", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Mouse;lockCursor()V"))
    private boolean controllermcp$lockCursorOnScreenClose(Mouse mouse, Screen screen) {
        return switch (ControllerMcpClient.config().lockCursorOnScreenClose) {
            case McpConfig.CURSOR_LOCK_ALWAYS -> true;
            case McpConfig.CURSOR_LOCK_NEVER -> false;
            default -> WindowFocus.isAttended((MinecraftClient) (Object) this);
        };
    }
}

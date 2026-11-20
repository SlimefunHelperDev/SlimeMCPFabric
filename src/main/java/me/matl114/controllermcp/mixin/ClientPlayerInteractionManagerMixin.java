package me.matl114.controllermcp.mixin;

import me.matl114.controllermcp.packet.PacketDebugger;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.screen.slot.SlotActionType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** packetdebug: records slot clicks ("click" type) before vanilla builds the container_click packet. */
@Mixin(ClientPlayerInteractionManager.class)
public abstract class ClientPlayerInteractionManagerMixin {
    @Inject(method = "clickSlot", at = @At("HEAD"))
    private void controllermcp$recordClick(
            int syncId, int slotId, int button, SlotActionType actionType, PlayerEntity player, CallbackInfo ci) {
        try {
            PacketDebugger.onClickSlot(syncId, slotId, button, actionType);
        } catch (Throwable ignored) {
            // debugging must never break inventory interaction
        }
    }
}

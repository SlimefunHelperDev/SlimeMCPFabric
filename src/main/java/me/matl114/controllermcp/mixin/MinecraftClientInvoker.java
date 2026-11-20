package me.matl114.controllermcp.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(MinecraftClient.class)
public interface MinecraftClientInvoker {
    @Invoker("doAttack")
    boolean controllermcp$doAttack();

    @Invoker("doItemUse")
    void controllermcp$doItemUse();
}

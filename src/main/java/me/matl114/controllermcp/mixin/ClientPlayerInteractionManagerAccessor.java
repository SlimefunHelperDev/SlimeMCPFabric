package me.matl114.controllermcp.mixin;

import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.client.network.SequencedPacketCreator;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ClientPlayerInteractionManager.class)
public interface ClientPlayerInteractionManagerAccessor {
    @Accessor("currentBreakingProgress")
    float controllermcp$getProgress();

    @Accessor("currentBreakingProgress")
    void controllermcp$setProgress(float progress);

    @Accessor("currentBreakingPos")
    BlockPos controllermcp$getBreakingPos();

    @Accessor("breakingBlock")
    void controllermcp$setBreakingBlock(boolean breaking);

    @Invoker("sendSequencedPacket")
    void controllermcp$sendSequencedPacket(ClientWorld world, SequencedPacketCreator creator);

    @Invoker("syncSelectedSlot")
    void controllermcp$syncSelectedSlot();
}

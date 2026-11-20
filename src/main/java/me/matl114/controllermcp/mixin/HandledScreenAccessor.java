package me.matl114.controllermcp.mixin;

import net.minecraft.client.gui.screen.ingame.HandledScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(HandledScreen.class)
public interface HandledScreenAccessor {
    @Accessor("x")
    int controllermcp$getX();

    @Accessor("y")
    int controllermcp$getY();

    @Accessor("backgroundWidth")
    int controllermcp$getBackgroundWidth();

    @Accessor("backgroundHeight")
    int controllermcp$getBackgroundHeight();
}

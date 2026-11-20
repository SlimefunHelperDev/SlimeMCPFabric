package me.matl114.controllermcp.mixin;

import java.util.List;
import net.minecraft.client.gui.hud.ChatHud;
import net.minecraft.client.gui.hud.ChatHudLine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ChatHud.class)
public interface ChatHudAccessor {
    /** Received/displayed messages, newest first (bounded by vanilla to 100 entries). */
    @Accessor("messages")
    List<ChatHudLine> controllermcp$getMessages();
}
